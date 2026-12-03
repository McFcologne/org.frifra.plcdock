package org.frifra.plcdock.server;

import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.HashMap;
import java.util.Map;

/**
 * Mock mode ({@code plcdock.mock=true}, for example {@code --plcdock.mock=true} in a run configuration): every PLC
 * connects to a simulated controller in this process instead of its adapter, so nothing leaves the machine and no
 * hardware is needed. The simulation runs the circuit model that the console derived from the PLC's stored project
 * (see {@link MockModel}); without a model it answers with static images. The behaviour is an assumption built from
 * the protocol notes and captures, not evidence of how a real device acts.
 */
@Component
@ConditionalOnProperty(name = "plcdock.mock", havingValue = "true")
final class MockBackend {
    private static final Logger LOG = LoggerFactory.getLogger(MockBackend.class);

    private record Endpoint(ServerSocket server, MockPlc plc) {}

    private final AdapterRegistry registry;
    private final ProjectArchive projects;
    private final com.fasterxml.jackson.databind.ObjectMapper mapper;
    private final Map<String, Endpoint> endpoints = new HashMap<>();

    private final Map<String, Integer> deviceCodes = new HashMap<>();
    private final Map<String, String> screens = new HashMap<>();
    /** Fixed ports of simulated PLCs, for a client outside PlcDock (for example a COM port driver in front of the vendor software). */
    private final Map<String, Integer> listenPorts = new HashMap<>();
    private final String listenAddress;

    MockBackend(AdapterRegistry registry, ProjectArchive projects, com.fasterxml.jackson.databind.ObjectMapper mapper,
                org.springframework.core.env.Environment environment) {
        // plcdock.mock.devices=<folder>=<device code>,... lets a simulated PLC report another device (code of e60/devices.json)
        for (String entry : environment.getProperty("plcdock.mock.devices", "").split(",")) {
            String[] parts = entry.trim().split("=");
            if (parts.length == 2) {
                try {
                    deviceCodes.put(parts[0].trim(), Integer.parseInt(parts[1].trim()));
                } catch (NumberFormatException ignored) {
                    LOG.warn("Mock device code not usable: {}", entry);
                }
            }
        }
        // plcdock.mock.screens=<folder>=<counter|temperature|fault|pump|codes-PAGE-ATTR (test pattern of character codes, ATTR hex)>,... shows a typical program text on the display
        for (String entry : environment.getProperty("plcdock.mock.screens", "").split(",")) {
            String[] parts = entry.trim().split("=");
            if (parts.length == 2) {
                screens.put(parts[0].trim(), parts[1].trim());
            }
        }
        // plcdock.mock.listen=<folder>=<port>,... opens the simulated PLC on a fixed port at plcdock.mock.address (default 127.0.0.1)
        // right at the start; use 0.0.0.0 to reach it from another computer
        for (String entry : environment.getProperty("plcdock.mock.listen", "").split(",")) {
            String[] parts = entry.trim().split("=");
            if (parts.length == 2) {
                try {
                    listenPorts.put(parts[0].trim(), Integer.parseInt(parts[1].trim()));
                } catch (NumberFormatException ignored) {
                    LOG.warn("Mock listen port not usable: {}", entry);
                }
            }
        }
        this.listenAddress = environment.getProperty("plcdock.mock.address", "127.0.0.1");
        this.registry = registry;
        this.projects = projects;
        this.mapper = mapper;
    }

    @PostConstruct
    void start() {
        AdapterSession.mockBackend = this;
        AdapterSession fallback = registry.find(null);
        if (fallback != null) {
            fallback.useMockHost();
        }
        LOG.warn("MOCK MODE: PLC connections are simulated in this process, no real communication takes place");
        for (String folder : listenPorts.keySet()) {
            try {
                synchronized (this) {
                    endpointFor(folder);
                }
            } catch (IOException failure) {
                LOG.warn("Mock PLC for '{}' could not open its port: {}", folder, failure.getMessage());
            }
        }
    }

    @PreDestroy
    synchronized void stop() {
        AdapterSession.mockBackend = null;
        for (Endpoint endpoint : endpoints.values()) {
            try {
                endpoint.server().close();
            } catch (IOException ignored) {
                // closing anyway
            }
        }
        endpoints.clear();
    }

    /** The loopback port of the simulated controller of an adapter; started on first use. */
    synchronized int portFor(AdapterSession session) throws IOException {
        return endpointFor(session.folderName()).server().getLocalPort();
    }

    private Endpoint endpointFor(String folder) throws IOException {
        Endpoint endpoint = endpoints.get(folder);
        if (endpoint == null) {
            Integer fixed = listenPorts.get(folder);
            ServerSocket server = fixed == null ? new ServerSocket(0, 8, InetAddress.getLoopbackAddress())
                    : new ServerSocket(fixed, 8, InetAddress.getByName(listenAddress));
            MockPlc plc = new MockPlc(MockPlc.Mode.RAW);
            endpoint = new Endpoint(server, plc);
            endpoints.put(folder, endpoint);
            Integer code = deviceCodes.get(folder);
            if (code != null) {
                plc.setDeviceCode(code);
                // text size per the manuals shipped with easySoft: 4 lines of 12 characters on easy400-700, 16 on easy800 and (normal font) on the MFD
                plc.displaySize("easy800".equals(DeviceTable.family(code)) || "mfd-titan".equals(DeviceTable.family(code)) ? 16 : 12, 4);
            }
            plc.screen(screens.get(folder));
            loadModel(folder, plc);
            Thread acceptor = new Thread(() -> accept(server, plc, folder.isEmpty() ? "/" : folder), "plcdock-mock-" + (folder.isEmpty() ? "default" : folder));
            acceptor.setDaemon(true);
            acceptor.start();
            LOG.info("Mock PLC for '{}' on {}:{}", folder.isEmpty() ? "/" : folder, server.getInetAddress().getHostAddress(),
                    server.getLocalPort());
        }
        return endpoint;
    }

    /** A new mirror model replaces the running simulation (its state starts over). */
    synchronized void modelChanged(AdapterSession session) {
        Endpoint endpoint = endpoints.get(session.folderName());
        if (endpoint != null) {
            loadModel(session.folderName(), endpoint.plc());
        }
    }

    private void loadModel(String folder, MockPlc plc) {
        try {
            var stored = projects.mirror(folder, mapper);
            if (stored.isPresent()) {
                plc.simulation(MockModel.parse(stored.get().path("model")).simulation());
                LOG.info("Mock PLC for '{}' runs the circuit model of the stored project", folder.isEmpty() ? "/" : folder);
            } else {
                plc.simulation(null);
                LOG.info("Mock PLC for '{}' has no circuit model yet: open the project in the console to create one",
                        folder.isEmpty() ? "/" : folder);
            }
        } catch (IOException | RuntimeException failure) {
            LOG.warn("Mock circuit model not usable: {}", failure.getMessage());
            plc.simulation(null);
        }
    }

    private static void accept(ServerSocket server, MockPlc plc, String name) {
        while (!server.isClosed()) {
            try {
                Socket client = server.accept();
                Thread worker = new Thread(() -> {
                    // a client from outside PlcDock (for example a COM port driver) is visible in the log, the live view does not show the mock port
                    LOG.info("Mock PLC '{}': connection from {}:{}", name, client.getInetAddress().getHostAddress(), client.getPort());
                    try (client) {
                        plc.serve(client);
                    } catch (IOException ignored) {
                        // the client went away
                    }
                    LOG.info("Mock PLC '{}': connection closed ({}:{})", name, client.getInetAddress().getHostAddress(), client.getPort());
                }, "plcdock-mock-connection");
                worker.setDaemon(true);
                worker.start();
            } catch (IOException closed) {
                return;
            }
        }
    }
}
