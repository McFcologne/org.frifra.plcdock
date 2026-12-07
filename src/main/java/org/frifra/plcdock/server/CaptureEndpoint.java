package org.frifra.plcdock.server;

import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.io.BufferedWriter;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

/**
 * Capture endpoint: behaves like the serial adapter for an external client (for example a virtual COM port driver)
 * and passes every byte unchanged to the real adapter of one PLC, while logging both directions. It is off unless
 * switched on in the developer mode of the setup page (or by {@code plcdock.capture-port}). PlcDock keeps using the adapter meanwhile (both take turns on the one connection, except in
 * mock mode); one client at a time. Other computers are checked against the IP whitelist of the capture endpoint. Logs go to {@code <config-dir>/capture/} and can
 * hold passwords and project data.
 */
@Component
final class CaptureEndpoint {
    private static final System.Logger LOG = System.getLogger(CaptureEndpoint.class.getName());
    private static final int WIDTH = 16;

    static final int DEFAULT_BASE_PORT = 100;

    /**
     * One listener: a PLC of PlcDock that is forwarded ({@code mode} "forward") or simulated ("mock"), or a virtual
     * board without a PLC ({@code virtual}, always a mock). With mock on, nothing is forwarded: a simulated
     * controller of the given {@link MockPlc.Device} answers.
     */
    record Entry(String name, boolean enabled, int port, String mode, String device, boolean virtual) {
        boolean mocked() {
            return virtual || "mock".equals(mode);
        }
    }

    /**
     * Developer mode settings. {@code network} also allows other computers. {@code port}, {@code plc}, {@code mock}
     * and {@code device} are the single listener of earlier versions; they apply as long as {@code entries} is empty.
     * Otherwise {@code entries} lists the listeners, and a PLC without an entry gets the next free port from
     * {@code basePort} on. {@code allowedIps} is the IP whitelist of the capture ports (empty: every address).
     * {@code parallel} lets several clients use a PLC's capture port at the same time; their requests take turns on the
     * serial line (without it a second client is refused while one is connected).
     */
    record Config(boolean enabled, int port, String plc, boolean network, boolean mock, String device, int basePort,
                  List<Entry> entries, List<String> allowedIps, boolean parallel) {
        Config {
            entries = entries == null ? List.of() : List.copyOf(entries);
            allowedIps = allowedIps == null ? List.of() : List.copyOf(allowedIps);
        }

        Config(boolean enabled, int port, String plc, boolean network, boolean mock, String device, int basePort,
               List<Entry> entries, List<String> allowedIps) {
            this(enabled, port, plc, network, mock, device, basePort, entries, allowedIps, false);
        }

        Config(boolean enabled, int port, String plc, boolean network, boolean mock, String device, int basePort,
               List<Entry> entries) {
            this(enabled, port, plc, network, mock, device, basePort, entries, List.of());
        }

        Config(boolean enabled, int port, String plc, boolean network, boolean mock, String device) {
            this(enabled, port, plc, network, mock, device, DEFAULT_BASE_PORT, List.of());
        }

        Config(boolean enabled, int port, String plc, boolean network) {
            this(enabled, port, plc, network, false, MockPlc.Device.CLASSIC_16.name());
        }
    }

    /** The socket of one entry and the number of clients connected to it (one, or several when {@link Config#parallel()} is on). */
    private static final class Listener {
        final Entry entry;
        ServerSocket socket;
        final java.util.concurrent.atomic.AtomicInteger clients = new java.util.concurrent.atomic.AtomicInteger();
        volatile Socket current;
        volatile String error = "";

        Listener(Entry entry) {
            this.entry = entry;
        }

        boolean listening() {
            return socket != null && !socket.isClosed();
        }
    }

    private final Config initial;
    private final Path directory;
    private final Path probeDirectory;
    private final String probeDllUrl;
    private final SettingsStore store;
    private final AdapterRegistry registry;
    private final AccessControl access;
    private final ActivityLog activity;
    private final Map<String, Listener> listeners = new LinkedHashMap<>();
    private volatile java.util.Set<String> appliedPlcs = java.util.Set.of();
    private static final int LIVE_LINES = 2000;
    /** Recordings older than this many days are deleted; 0 keeps them without an age limit. */
    @Value("${plcdock.capture-keep-days:30}")
    private int keepDays = 30;
    /** At most this many recordings are kept, the newest ones; 0 keeps them without a count limit. */
    @Value("${plcdock.capture-keep-files:200}")
    private int keepFiles = 200;
    private final java.util.ArrayDeque<String> live = new java.util.ArrayDeque<>();
    private long liveBase;
    private volatile Config config;
    private volatile String error = "";

    CaptureEndpoint(@Value("${plcdock.capture-port:0}") int port,
                    @Value("${plcdock.capture-address:127.0.0.1}") String bindAddress,
                    @Value("${plcdock.capture-plc:default}") String plcName,
                    @Value("${plcdock.config-dir:.}") String configDir,
                    @Value("${plcdock.probe-dll-url:}") String probeDllUrl,
                    SettingsStore store, AdapterRegistry registry, AccessControl access, ActivityLog activity) {
        this.initial = new Config(port != 0, port, plcName, !"127.0.0.1".equals(bindAddress) && !"localhost".equals(bindAddress));
        this.config = initial;
        this.directory = Path.of(configDir, "capture");
        this.probeDirectory = Path.of(configDir, "probe");
        this.probeDllUrl = probeDllUrl == null ? "" : probeDllUrl.trim();
        this.store = store;
        this.registry = registry;
        this.access = access;
        this.activity = activity;
    }

    @PostConstruct
    void start() {
        prune();
        reload();
    }

    /** Takes the developer section of the settings; without one the properties apply. */
    synchronized void reload() {
        Config loaded = initial;
        try {
            var section = store.section("developer");
            if (section != null) {
                loaded = new Config(section.path("enabled").asBoolean(false), section.path("port").asInt(0),
                        section.path("plc").asText(AdapterRegistry.DEFAULT), section.path("network").asBoolean(false),
                        section.path("mock").asBoolean(false), section.path("device").asText(MockPlc.Device.CLASSIC_16.name()),
                        section.path("basePort").asInt(DEFAULT_BASE_PORT), entriesOf(section.path("entries")),
                        textsOf(section.path("allowedIps")), section.path("parallel").asBoolean(false));
            }
        } catch (RuntimeException failure) {
            LOG.log(System.Logger.Level.WARNING, "Cannot read the developer settings", failure);
        }
        apply(loaded);
    }

    /** A list of texts of a settings section or request body (the IP whitelist). */
    static List<String> textsOf(tools.jackson.databind.JsonNode node) {
        List<String> found = new java.util.ArrayList<>();
        if (node != null && node.isArray()) {
            node.forEach(item -> found.add(item.asText("")));
        } else if (node != null && node.isTextual()) {
            for (String line : node.asText().split("\\R")) {
                found.add(line);
            }
        }
        return found;
    }

    /** The entries of a settings section or request body. */
    static List<Entry> entriesOf(tools.jackson.databind.JsonNode node) {
        List<Entry> found = new java.util.ArrayList<>();
        if (node != null && node.isArray()) {
            for (var item : node) {
                found.add(new Entry(item.path("name").asText(""), item.path("enabled").asBoolean(true),
                        item.path("port").asInt(0), item.path("mode").asText("forward"),
                        item.path("device").asText(MockPlc.Device.CLASSIC_16.name()), item.path("virtual").asBoolean(false)));
            }
        }
        return found;
    }

    synchronized void save(Config submitted) throws IOException {
        Config value = new Config(submitted.enabled(), submitted.port(), submitted.plc(), submitted.network(),
                submitted.mock(), submitted.device(), submitted.basePort(), submitted.entries(),
                AccessControl.clean(submitted.allowedIps()), submitted.parallel());
        if (value.entries().isEmpty()) {
            if (value.enabled() && (value.port() < 1 || value.port() > 65535)) {
                throw new IllegalArgumentException("Enter a port between 1 and 65535");
            }
            if (value.plc() == null || value.plc().isBlank()) {
                throw new IllegalArgumentException("Select a PLC");
            }
        }
        if (value.mock()) {
            deviceOf(value.device());
        }
        if (value.basePort() < 1 || value.basePort() > 65535) {
            throw new IllegalArgumentException("Enter a start port between 1 and 65535");
        }
        java.util.Set<String> plcNames = new java.util.HashSet<>();
        registry.listConfigured().forEach(info -> plcNames.add(info.name()));
        java.util.Set<String> names = new java.util.HashSet<>();
        java.util.Set<Integer> ports = new java.util.HashSet<>();
        for (Entry entry : value.entries()) {
            if (!entry.name().matches("[A-Za-z0-9_-]{1,40}")) {
                throw new IllegalArgumentException("Use letters, digits, - and _ for the name of a board");
            }
            if (!names.add(entry.name())) {
                throw new IllegalArgumentException("The name " + entry.name() + " is used twice");
            }
            if (entry.virtual() && plcNames.contains(entry.name())) {
                throw new IllegalArgumentException("A PLC is already named " + entry.name());
            }
            if (!"forward".equals(entry.mode()) && !"mock".equals(entry.mode())) {
                throw new IllegalArgumentException("Choose forward or mock for " + entry.name());
            }
            if (entry.mocked()) {
                deviceOf(entry.device());
            }
            if (value.enabled() && entry.enabled()) {
                if (entry.port() < 1 || entry.port() > 65535) {
                    throw new IllegalArgumentException("Enter a port between 1 and 65535 for " + entry.name());
                }
                if (!ports.add(entry.port())) {
                    throw new IllegalArgumentException("Port " + entry.port() + " is used twice");
                }
            }
        }
        store.put("developer", value);
        apply(value);
        if (!error.isEmpty()) {
            throw new IOException(error);
        }
    }

    private BufferedWriter ownLog;
    private long ownStarted;

    private final java.io.ByteArrayOutputStream ownPending = new java.io.ByteArrayOutputStream();
    private char ownDirection;
    private long ownPendingAt;
    private boolean ownFlushScheduled;

    /**
     * Own traffic of PlcDock to the adapters, recorded in the same format while the developer mode is on. The client
     * reads a response byte by byte, so chunks in the same direction are joined until the direction changes or 40 ms pass.
     */
    synchronized void recordOwn(String plc, char direction, byte[] data) {
        if (!config.enabled()) {
            return;
        }
        if (ownPending.size() > 0 && ownDirection != direction) {
            flushOwn(plc);
        }
        if (ownPending.size() == 0) {
            ownPendingAt = System.nanoTime();
        }
        ownDirection = direction;
        ownPending.writeBytes(data);
        if (!ownFlushScheduled) {
            ownFlushScheduled = true;
            Thread.ofVirtual().start(() -> {
                try {
                    Thread.sleep(40);
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                }
                synchronized (this) {
                    flushOwn(plc);
                    ownFlushScheduled = false;
                }
            });
        }
    }

    private synchronized void flushOwn(String plc) {
        if (ownPending.size() == 0) {
            return;
        }
        byte[] data = ownPending.toByteArray();
        ownPending.reset();
        try {
            if (ownLog == null) {
                Files.createDirectories(directory);
                prune();
                ownStarted = ownPendingAt;
                ownLog = Files.newBufferedWriter(directory.resolve("plcdock-client-"
                        + Instant.now().toString().replace(':', '-').replace('.', '-') + ".log"), StandardCharsets.UTF_8);
                note(plc, ownLog, "PlcDock's own commands to the adapter of PLC " + plc);
            }
            record(plc, ownLog, 'p', (ownPendingAt - ownStarted) / 1_000_000, ownDirection, data, data.length);
        } catch (IOException failure) {
            LOG.log(System.Logger.Level.DEBUG, "Own traffic log failed", failure);
        }
    }

    private synchronized void apply(Config value) {
        java.util.Map<String, Listener> before = new java.util.HashMap<>(listeners);
        stop();
        if (ownLog != null) {
            close(ownLog);
            ownLog = null;
        }
        AdapterSession.wireTap = value.enabled() ? this::recordOwn : null;
        config = value;
        error = "";
        appliedPlcs = plcNames();
        if (!value.enabled()) {
            return;
        }
        String bind = value.network() ? "0.0.0.0" : "127.0.0.1";
        Map<String, Integer> mockPorts = new LinkedHashMap<>();
        List<String> errors = new java.util.ArrayList<>();
        for (Entry entry : effectiveEntries(value)) {
            if (!entry.enabled() || entry.port() < 1) {
                continue;
            }
            Listener listener = new Listener(entry);
            listeners.put(entry.name(), listener);
            Listener previous = before.get(entry.name());
            if (previous != null && previous.entry.mocked() && previous.current != null
                    && !java.util.Objects.equals(previous.entry.device(), entry.device())) {
                close(previous.current); // another simulated device: the client has to reconnect to see it
            }
            try {
                ServerSocket opened = bindWithRetry(entry.port(), InetAddress.getByName(bind));
                listener.socket = opened;
                Thread.ofVirtual().name("plcdock-capture-" + entry.name()).start(() -> accept(listener, opened));
                if (entry.mocked()) {
                    mockPorts.put(mockFolder(entry.name()), openMockView(entry));
                }
                liveNote(entry.name(), "listening on " + bind + ":" + entry.port() + (entry.mocked()
                        ? ", simulating " + entry.device() : ", forwarding to PLC " + entry.name()));
                LOG.log(System.Logger.Level.INFO, "Capture endpoint on {0}:{1} for {2}", bind, entry.port(), entry.name());
            } catch (IOException failure) {
                listener.error = "Cannot listen on port " + entry.port() + ": " + failure.getMessage();
                errors.add(listener.error);
                liveNote(entry.name(), listener.error);
                LOG.log(System.Logger.Level.WARNING, listener.error);
            }
        }
        registry.setMocks(mockPorts);
        error = String.join("; ", errors);
    }

    private final java.util.List<ServerSocket> viewPorts = new java.util.ArrayList<>();

    /** The folder under which a simulated controller shows in the console's PLC selection. */
    private static String mockFolder(String name) {
        String folder = "mock-" + name.toLowerCase().replaceAll("[^a-z0-9_-]", "-");
        return folder.length() > 32 ? folder.substring(0, 32) : folder;
    }

    /**
     * A loopback port at which the console reads the simulated controller of an entry. It is the same controller the
     * client of the entry talks to, but another connection: the console never takes the client's connection over.
     */
    private int openMockView(Entry entry) throws IOException {
        ServerSocket server = new ServerSocket(0, 8, InetAddress.getLoopbackAddress());
        viewPorts.add(server);
        Thread.ofVirtual().name("plcdock-mock-view-" + entry.name()).start(() -> {
            while (!server.isClosed()) {
                try {
                    Socket viewer = server.accept();
                    viewer.setTcpNoDelay(true);
                    Thread.ofVirtual().name("plcdock-mock-view-session").start(() -> {
                        try (viewer) {
                            mockController(entry.name(), deviceOf(entry.device()), entry.device()).serve(viewer);
                        } catch (IOException ignored) {
                            // the console went away
                        }
                    });
                } catch (IOException closed) {
                    return;
                }
            }
        });
        return server.getLocalPort();
    }

    private java.util.Set<String> plcNames() {
        java.util.Set<String> names = new java.util.LinkedHashSet<>();
        registry.listConfigured().forEach(info -> names.add(info.name()));
        return names;
    }

    /**
     * The listeners that apply: the entries of the settings (PLCs that no longer exist are left out), or the single
     * listener of earlier settings, and a forwarding entry on the next free port for every PLC that has none yet.
     */
    private List<Entry> effectiveEntries(Config value) {
        java.util.Set<String> plcs = plcNames();
        List<Entry> out = new java.util.ArrayList<>();
        if (value.entries().isEmpty()) {
            if (value.port() > 0) {
                out.add(new Entry(value.plc(), true, value.port(), value.mock() ? "mock" : "forward", value.device(), false));
            }
        } else {
            for (Entry entry : value.entries()) {
                if (entry.virtual() || plcs.contains(entry.name()) || AdapterRegistry.DEFAULT.equals(entry.name())) {
                    out.add(entry);
                }
            }
        }
        java.util.Set<Integer> used = new java.util.HashSet<>();
        out.forEach(entry -> used.add(entry.port()));
        for (String plc : plcs) {
            if (out.stream().noneMatch(entry -> entry.name().equals(plc))) {
                int port = Math.max(1, value.basePort());
                while (used.contains(port) && port < 65535) {
                    port++;
                }
                used.add(port);
                out.add(new Entry(plc, true, port, "forward", MockPlc.Device.CLASSIC_16.name(), false));
            }
        }
        return out;
    }

    /** The port of a listener that was just closed can stay busy for a moment; a settings change keeps the same port. */
    private static ServerSocket bindWithRetry(int port, InetAddress address) throws IOException {
        for (int attempt = 1;; attempt++) {
            ServerSocket socket = new ServerSocket();
            try {
                socket.setReuseAddress(true);
                socket.bind(new InetSocketAddress(address, port), 4);
                return socket;
            } catch (IOException failure) {
                close(socket);
                if (attempt >= 20) {
                    throw failure;
                }
                try {
                    Thread.sleep(100);
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    throw failure;
                }
            }
        }
    }

    /** The state of every listener: its settings, whether it listens and whether a client is connected. */
    private List<Map<String, Object>> entryRows() {
        List<Map<String, Object>> rows = new java.util.ArrayList<>();
        for (Entry entry : effectiveEntries(config)) {
            Listener listener = listeners.get(entry.name());
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("name", entry.name());
            row.put("enabled", entry.enabled());
            row.put("port", entry.port());
            row.put("mode", entry.mocked() ? "mock" : "forward");
            row.put("device", entry.device());
            row.put("virtual", entry.virtual());
            row.put("listening", listener != null && listener.listening());
            row.put("clientConnected", listener != null && listener.clients.get() > 0);
            row.put("error", listener == null ? "" : listener.error);
            rows.add(row);
        }
        return rows;
    }

    /** Only what the LEDs of the capture tab need, cheap enough to poll every second. */
    synchronized Map<String, Object> status() {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("enabled", config.enabled());
        body.put("directory", directory.toAbsolutePath().toString());
        body.put("entries", entryRows());
        List<Map<String, Object>> plcs = new java.util.ArrayList<>();
        for (AdapterSession.Info info : registry.listConfigured()) {
            plcs.add(Map.of("name", info.name(), "connected", info.connected()));
        }
        body.put("plcs", plcs);
        return body;
    }

    synchronized Map<String, Object> state() {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("enabled", config.enabled());
        body.put("port", config.port());
        body.put("plc", config.plc());
        body.put("network", config.network());
        body.put("allowedIps", config.allowedIps());
        body.put("parallel", config.parallel());
        body.put("mock", config.mock());
        body.put("device", config.device());
        List<Map<String, String>> devices = new java.util.ArrayList<>();
        for (MockPlc.Device device : MockPlc.Device.values()) {
            devices.add(Map.of("name", device.name(), "label", device.label));
        }
        // the devices of the table of the vendor software, with their official model name and code
        for (Map<String, Object> table : DeviceTable.all()) {
            devices.add(Map.of("name", String.valueOf(table.get("code")), "label", table.get("model") + " (" + table.get("code") + ")"));
        }
        body.put("devices", devices);
        List<Map<String, String>> screens = new java.util.ArrayList<>();
        screens.add(Map.of("name", "", "label", "Status display"));
        for (int page = 0; page < 4; page++) {
            screens.add(Map.of("name", "codes-" + page + "-00", "label", "Test pattern: character codes " + page * 64 + " to " + (page * 64 + 63)));
        }
        screens.add(Map.of("name", "warning", "label", "Warning triangle (characters)"));
        screens.add(Map.of("name", "bars", "label", "Bar graph (characters)"));
        screens.add(Map.of("name", "fill-97", "label", "Calibration: every cell code 0x97"));
        screens.add(Map.of("name", "check-97", "label", "Calibration: checkerboard of code 0x97"));
        for (String attribute : new String[] {"01", "02", "04", "08", "10", "20", "40", "80"}) {
            screens.add(Map.of("name", "codes-1-" + attribute, "label", "Test pattern: 64-127, attribute 0x" + attribute));
        }
        body.put("screens", screens);
        if (config.enabled() && !appliedPlcs.equals(plcNames())) {
            apply(config);
        }
        body.put("basePort", config.basePort());
        body.put("listening", listeners.values().stream().anyMatch(Listener::listening));
        body.put("clientConnected", listeners.values().stream().anyMatch(l -> l.clients.get() > 0));
        body.put("error", error);
        List<Map<String, Object>> rows = entryRows();
        body.put("entries", rows);
        body.put("directory", directory.toAbsolutePath().toString());
        body.put("logs", logs());
        AdapterSession session = registry.find(AdapterRegistry.DEFAULT.equals(config.plc()) ? null : config.plc());
        body.put("dll", dllInfo());
        List<Map<String, Object>> plcs = new java.util.ArrayList<>();
        for (AdapterSession.Info info : registry.listConfigured()) {
            Map<String, Object> plc = new LinkedHashMap<>();
            plc.put("name", info.name());
            plc.put("com", info.com());
            plc.put("host", info.host());
            plc.put("folder", info.folder());
            plc.put("port", info.port());
            plc.put("connected", info.connected());
            plcs.add(plc);
        }
        body.put("plcs", plcs);
        body.put("addresses", localAddresses(session == null ? "" : session.info().host()));
        return body;
    }

    /**
     * IPv4 addresses of this computer, for the address that the probe on another machine connects to. Addresses in the
     * same /24 network as the adapter come first, then private addresses, then the rest.
     */
    static List<String> localAddresses(String adapterHost) {
        List<String> found = new java.util.ArrayList<>();
        try {
            for (var nic : java.util.Collections.list(java.net.NetworkInterface.getNetworkInterfaces())) {
                if (!nic.isUp() || nic.isLoopback()) {
                    continue;
                }
                for (var address : java.util.Collections.list(nic.getInetAddresses())) {
                    if (address instanceof java.net.Inet4Address && !address.isLinkLocalAddress()) {
                        found.add(address.getHostAddress());
                    }
                }
            }
        } catch (java.net.SocketException ignored) {
            // no address list is only a convenience
        }
        String network = adapterHost != null && adapterHost.matches("\\d+\\.\\d+\\.\\d+\\.\\d+")
                ? adapterHost.substring(0, adapterHost.lastIndexOf('.') + 1) : null;
        found.sort(Comparator.comparingInt((String a) -> network != null && a.startsWith(network) ? 0
                : a.startsWith("192.168.") || a.startsWith("10.") ? 1 : 2));
        return found;
    }

    private static String resource(String name) throws IOException {
        try (InputStream in = CaptureEndpoint.class.getResourceAsStream("/probe/" + name)) {
            if (in == null) {
                throw new IOException("Missing resource probe/" + name);
            }
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    private static final String DLL_NAME = "EASY_COM.dll";
    private static final int DLL_MAX_BYTES = 8 * 1024 * 1024;

    Path dllFile() {
        return probeDirectory.resolve(DLL_NAME);
    }

    synchronized Map<String, Object> dllInfo() {
        Map<String, Object> info = new LinkedHashMap<>();
        Path file = dllFile();
        info.put("present", Files.isRegularFile(file));
        try {
            info.put("size", Files.isRegularFile(file) ? Files.size(file) : 0);
        } catch (IOException failure) {
            info.put("size", 0);
        }
        info.put("path", file.toAbsolutePath().toString());
        info.put("canFetch", !probeDllUrl.isEmpty());
        return info;
    }

    /** True for a 32-bit Windows DLL: MZ header, PE signature, machine i386, DLL flag. */
    static boolean isWin32Dll(byte[] data) {
        if (data.length < 0x40 || data[0] != 'M' || data[1] != 'Z') {
            return false;
        }
        int pe = (data[0x3c] & 0xff) | (data[0x3d] & 0xff) << 8 | (data[0x3e] & 0xff) << 16;
        if (pe < 0 || pe + 24 > data.length || data[pe] != 'P' || data[pe + 1] != 'E') {
            return false;
        }
        int machine = (data[pe + 4] & 0xff) | (data[pe + 5] & 0xff) << 8;
        int characteristics = (data[pe + 22] & 0xff) | (data[pe + 23] & 0xff) << 8;
        return machine == 0x14c && (characteristics & 0x2000) != 0;
    }

    /** Stores a DLL given by the user; only a 32-bit Windows DLL is accepted. */
    synchronized void storeDll(byte[] data) throws IOException {
        if (data.length > DLL_MAX_BYTES || !isWin32Dll(data)) {
            throw new IllegalArgumentException("That is not a 32-bit Windows DLL");
        }
        Files.createDirectories(probeDirectory);
        Files.write(dllFile(), data);
        activity.add(config.plc(), "capture", "probe DLL stored (" + data.length + " bytes)");
    }

    /** Downloads the DLL from the configured address (a DLL or a ZIP that contains it) and stores it. */
    synchronized void fetchDll() throws IOException, InterruptedException {
        if (probeDllUrl.isEmpty()) {
            throw new IllegalArgumentException("No download address is set (plcdock.probe-dll-url); upload the DLL instead");
        }
        java.net.http.HttpClient client = java.net.http.HttpClient.newBuilder()
                .followRedirects(java.net.http.HttpClient.Redirect.NORMAL).connectTimeout(java.time.Duration.ofSeconds(15)).build();
        java.net.http.HttpResponse<byte[]> response = client.send(java.net.http.HttpRequest.newBuilder(java.net.URI.create(probeDllUrl))
                .timeout(java.time.Duration.ofSeconds(60)).GET().build(), java.net.http.HttpResponse.BodyHandlers.ofByteArray());
        if (response.statusCode() != 200) {
            throw new IOException("Download failed: HTTP " + response.statusCode());
        }
        byte[] body = response.body();
        if (body.length >= 2 && body[0] == 'P' && body[1] == 'K') {
            try (java.util.zip.ZipInputStream zip = new java.util.zip.ZipInputStream(new java.io.ByteArrayInputStream(body))) {
                for (var entry = zip.getNextEntry(); entry != null; entry = zip.getNextEntry()) {
                    String name = entry.getName().substring(entry.getName().lastIndexOf('/') + 1);
                    if (!entry.isDirectory() && name.equalsIgnoreCase(DLL_NAME)) {
                        storeDll(zip.readNBytes(DLL_MAX_BYTES + 1));
                        return;
                    }
                }
            }
            throw new IOException("The downloaded archive does not contain " + DLL_NAME);
        }
        storeDll(body);
    }

    /**
     * ZIP for a Windows machine: the probe script, its configuration prepared from the settings of this server
     * (address, capture port, baud rate) and a readme. The vendor DLL is not included.
     */
    byte[] probePackage(String host, boolean writes) throws IOException {
        return probePackage(host, writes, 0);
    }

    /** With a COM number (1 to 255) the probe opens that COM port, otherwise it connects over TCP. */
    byte[] probePackage(String host, boolean writes, int com) throws IOException {
        return probePackage(host, writes, com, false);
    }

    /**
     * {@code writes}: the full write list, only with the mock. {@code safeWrites}: the clock written back with its own
     * value, allowed for a real device too (ignored when the full list is chosen).
     */
    byte[] probePackage(String host, boolean writes, int com, boolean safeWrites) throws IOException {
        return probePackage(host, writes, com, safeWrites, "");
    }

    /** The package for one listener: its port, its baud rate and whether it simulates (only then writes are allowed). */
    byte[] probePackage(String host, boolean writes, int com, boolean safeWrites, String entryName) throws IOException {
        if (com < 0 || com > 255) {
            throw new IllegalArgumentException("The COM port must be between 1 and 255");
        }
        Config current = config;
        List<Entry> entries = effectiveEntries(current);
        Entry entry = entries.stream().filter(e -> e.name().equals(entryName)).findFirst()
                .orElse(entries.stream().filter(Entry::enabled).findFirst().orElse(entries.isEmpty() ? null : entries.get(0)));
        if (!Files.isRegularFile(dllFile())) {
            throw new IllegalArgumentException("The DLL is missing: fetch it from the vendor server or upload it first");
        }
        if (writes && (entry == null || !entry.mocked())) {
            throw new IllegalArgumentException("Write commands are only allowed when the capture endpoint runs as a mock");
        }
        if (entry == null || entry.port() < 1 || host == null || !host.matches("[0-9A-Za-z.-]{1,253}")) {
            throw new IllegalArgumentException("Switch on the capture endpoint and enter the address of this server");
        }
        AdapterSession session = entry.virtual() ? null
                : registry.find(AdapterRegistry.DEFAULT.equals(entry.name()) ? null : entry.name());
        int baud = session == null || session.baudRate() <= 0 ? 9600 : session.baudRate();
        Map<String, String> values = Map.of("{{time}}", Instant.now().toString(), "{{ip}}", host,
                "{{port}}", String.valueOf(entry.port()), "{{baud}}", String.valueOf(baud), "{{net}}", "1",
                "{{connection}}", com > 0 ? "com" : "ethernet", "{{com}}", String.valueOf(com > 0 ? com : 1),
                "{{writes}}", writes ? resource("commands-write.cfg") : safeWrites ? resource("commands-write-safe.cfg") : "");
        java.io.ByteArrayOutputStream bytes = new java.io.ByteArrayOutputStream();
        try (java.util.zip.ZipOutputStream zip = new java.util.zip.ZipOutputStream(bytes)) {
            zip.putNextEntry(new java.util.zip.ZipEntry(DLL_NAME));
            zip.write(Files.readAllBytes(dllFile()));
            zip.closeEntry();
            put(zip, "probe.ps1", resource("probe.ps1"));
            put(zip, "run.cmd", resource("run.cmd").replace("\r\n", "\n").replace("\n", "\r\n"));
            put(zip, "probe.cfg", fill(resource("probe.cfg.template"), values));
            put(zip, "README.txt", fill(resource("README.txt.template"), values));
        }
        return bytes.toByteArray();
    }

    private static String fill(String template, Map<String, String> values) {
        String out = template;
        for (var entry : values.entrySet()) {
            out = out.replace(entry.getKey(), entry.getValue());
        }
        return out;
    }

    private static void put(java.util.zip.ZipOutputStream zip, String name, String text) throws IOException {
        zip.putNextEntry(new java.util.zip.ZipEntry(name));
        zip.write(text.getBytes(StandardCharsets.UTF_8));
        zip.closeEntry();
    }

    /** The version of this server from the build information, or development when run from the IDE. */
    static String version() {
        try (var in = CaptureEndpoint.class.getResourceAsStream("/META-INF/build-info.properties")) {
            if (in != null) {
                var properties = new java.util.Properties();
                properties.load(in);
                String value = properties.getProperty("build.version", "").trim();
                if (!value.isEmpty()) {
                    return value;
                }
            }
        } catch (IOException ignored) {
            // fall through
        }
        return "development";
    }

    /** Deletes recordings beyond the age or count limit. Files in use are the newest and stay. */
    synchronized void prune() {
        if (!Files.isDirectory(directory) || (keepDays <= 0 && keepFiles <= 0)) {
            return;
        }
        try (Stream<Path> files = Files.list(directory)) {
            List<Path> logs = files.filter(f -> f.getFileName().toString().endsWith(".log"))
                    .sorted(Comparator.comparing((Path f) -> f.toFile().lastModified()).reversed()).toList();
            long limit = keepDays > 0 ? System.currentTimeMillis() - keepDays * 86_400_000L : Long.MIN_VALUE;
            for (int i = 0; i < logs.size(); i++) {
                boolean tooMany = keepFiles > 0 && i >= keepFiles;
                if (tooMany || logs.get(i).toFile().lastModified() < limit) {
                    Files.deleteIfExists(logs.get(i));
                }
            }
        } catch (IOException failure) {
            LOG.log(System.Logger.Level.DEBUG, "Pruning the recordings failed", failure);
        }
    }

    List<String> logs() {
        if (!Files.isDirectory(directory)) {
            return List.of();
        }
        try (Stream<Path> files = Files.list(directory)) {
            return files.map(f -> f.getFileName().toString()).filter(n -> n.endsWith(".log")).sorted(Comparator.reverseOrder()).toList();
        } catch (IOException failure) {
            return List.of();
        }
    }

    /** A log file by name, or null; the name must be a plain file name inside the capture folder. */
    Path logFile(String name) {
        if (!name.matches("[0-9A-Za-z._-]+\\.log")) {
            return null;
        }
        Path file = directory.resolve(name).toAbsolutePath().normalize();
        if (!file.startsWith(directory.toAbsolutePath().normalize())) {
            return null;
        }
        return Files.isRegularFile(file) ? file : null;
    }

    /** True if the capture whitelist is empty or lists the address. */
    private boolean captureAllowed(java.net.InetAddress address) {
        List<String> allowed = config.allowedIps();
        return allowed.isEmpty() || AccessControl.matches(allowed, address);
    }

    private void accept(Listener listener, ServerSocket socket) {
        String name = listener.entry.name();
        while (!socket.isClosed()) {
            try {
                Socket client = socket.accept();
                client.setTcpNoDelay(true);
                liveNote(name, "connection from " + client.getInetAddress().getHostAddress());
                LOG.log(System.Logger.Level.INFO, "Capture connection from {0}", client.getInetAddress().getHostAddress());
                if (!captureAllowed(client.getInetAddress())) {
                    liveNote(name, "refused: " + client.getInetAddress().getHostAddress() + " is not on the IP whitelist");
                    LOG.log(System.Logger.Level.WARNING, "Capture refused for {0}: not on the IP whitelist", client.getInetAddress().getHostAddress());
                    activity.add(name, "err", "capture refused for " + client.getInetAddress().getHostAddress()
                            + " (IP whitelist)");
                    client.close();
                } else if (!admit(listener)) {
                    liveNote(name, "refused: another client is still connected (only one at a time)");
                    LOG.log(System.Logger.Level.WARNING, "Capture refused for {0}: another client is still connected", client.getInetAddress().getHostAddress());
                    client.close();
                } else {
                    listener.current = client;
                    Thread.ofVirtual().name("plcdock-capture-session").start(() -> serve(listener, client));
                }
            } catch (IOException failure) {
                if (!socket.isClosed()) {
                    LOG.log(System.Logger.Level.WARNING, "Capture endpoint stopped", failure);
                    close(socket);
                }
            }
        }
    }

    /**
     * A mock accepts a new client by closing the old one: the COM driver of the vendor software opens its new connection
     * before the old one is gone. Returns true when the listener was taken over.
     */
    /**
     * Counts a new client in. Several clients at once only with the parallel setting and only for a real PLC: their
     * requests take turns on the serial line. A simulated controller keeps one client, and a new one takes it over.
     */
    private boolean admit(Listener listener) {
        if (config.parallel() && !listener.entry.mocked()) {
            listener.clients.incrementAndGet();
            return true;
        }
        return listener.clients.compareAndSet(0, 1) || takeOver(listener);
    }

    private void release(Listener listener) {
        listener.clients.updateAndGet(count -> Math.max(0, count - 1));
    }

    private boolean takeOver(Listener listener) {
        if (!listener.entry.mocked()) {
            return false;
        }
        Socket old = listener.current;
        if (old != null) {
            close(old);
        }
        for (int i = 0; i < 40; i++) {
            if (listener.clients.compareAndSet(0, 1)) {
                return true;
            }
            try {
                Thread.sleep(50);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                return false;
            }
        }
        return false;
    }

    /** A device of the table of the vendor software as "code" or "code:screen" (the screen is a MockPlc screen name). */
    private static final java.util.regex.Pattern TABLE_DEVICE = java.util.regex.Pattern.compile("(\\d+)(?::([A-Za-z0-9-]*))?");

    private static MockPlc.Device deviceOf(String name) {
        java.util.regex.Matcher table = name == null ? null : TABLE_DEVICE.matcher(name);
        if (table != null && table.matches()) {
            String family = DeviceTable.family(Integer.parseInt(table.group(1)));
            if (family == null) {
                throw new IllegalArgumentException("Unknown device code for the mock: " + table.group(1));
            }
            return "easy800".equals(family) || "mfd-titan".equals(family) ? MockPlc.Device.CLASSIC_16 : MockPlc.Device.FAMILY_3000;
        }
        try {
            return MockPlc.Device.valueOf(name);
        } catch (IllegalArgumentException | NullPointerException unknown) {
            throw new IllegalArgumentException("Unknown device type for the mock: " + name);
        }
    }

    private final Map<String, MockPlc> mocks = new java.util.HashMap<>();
    private final Map<String, String> mockSpecs = new java.util.HashMap<>();

    /** One controller per entry and device type, so what a client wrote is still there after it reconnects. */
    private synchronized MockPlc mockController(String name, MockPlc.Device device, String spec) {
        if (mocks.get(name) == null || !spec.equals(mockSpecs.get(name))) {
            MockPlc created = new MockPlc(MockPlc.Mode.RFC2217);
            java.util.regex.Matcher table = TABLE_DEVICE.matcher(spec);
            if (table.matches()) {
                int code = Integer.parseInt(table.group(1));
                created.tableDevice(code, DeviceTable.family(code), table.group(2));
            } else {
                created.device(device);
            }
            created.lenient(true);
            mocks.put(name, created);
            mockSpecs.put(name, spec);
        }
        return mocks.get(name);
    }

    /** Mock mode: a simulated controller answers every telegram; nothing reaches an adapter. */
    private void serveMock(Listener listener, Socket client, String who, MockPlc.Device device, String spec) {
        String name = listener.entry.name();
        // The mock connection reports the external client like a real one ("Shared with an external client")
        AdapterSession view = registry.find(mockFolder(name));
        if (view != null) {
            view.beginShared(who);
        }
        try (client) {
            Files.createDirectories(directory);
            prune();
            Path file = directory.resolve(Instant.now().toString().replace(':', '-').replace('.', '-') + "-"
                    + name + "-" + who.replaceAll("[^0-9A-Za-z.-]", "_") + "-mock.log");
            activity.add(name, "capture", "mock started for " + who + ", log " + file.getFileName());
            try (BufferedWriter log = Files.newBufferedWriter(file, StandardCharsets.UTF_8)) {
                long started = System.nanoTime();
                note(name, log, "client " + who + " -> MOCK, simulated controller: " + device.label);
                note(name, log, "SIMULATED: the answers below come from PlcDock, not from a real device; only the requests are of interest");
                MockPlc plc = mockController(name, device, spec);
                plc.tap((direction, data, length) -> record(name, log, direction == '>' ? 'c' : 'm',
                        (System.nanoTime() - started) / 1_000_000, direction, data, length));
                plc.serve(client);
                note(name, log, "closed");
            }
        } catch (IOException failure) {
            liveNote(name, "mock ended: " + failure.getMessage());
        } finally {
            activity.add(name, "capture", "mock ended for " + who);
            if (view != null) {
                view.endShared(who);
            }
            release(listener);
        }
    }

    /**
     * Shared mode: PlcDock keeps the adapter connection. The client talks to PlcDock as to an adapter (Telnet / COM port
     * negotiation or raw, like the PLC's own mode; automatic mode means COM port), each complete request frame is
     * relayed through the same connection and queue as PlcDock's own requests, so both take turns. Every request is one frame
     * with one answer, so reads and writes of both sides can follow each other. Everything is recorded in the log like a normal capture.
     */
    private void serveShared(Listener listener, Socket client, AdapterSession session, String who) {
        String plcName = listener.entry.name();
        session.beginShared(who);
        try (client) {
            Files.createDirectories(directory);
            prune();
            Path file = directory.resolve(Instant.now().toString().replace(':', '-').replace('.', '-') + "-"
                    + plcName + "-" + who.replaceAll("[^0-9A-Za-z.-]", "_") + "-shared.log");
            activity.add(plcName, "capture", "shared session started for " + who + ", log " + file.getFileName());
            liveNote(plcName, "shared session: " + who + " and PlcDock take turns on PLC " + plcName + "");
            try (BufferedWriter log = Files.newBufferedWriter(file, StandardCharsets.UTF_8)) {
                long started = System.nanoTime();
                note(plcName, log, "client " + who + " <-> PlcDock <-> PLC " + plcName + " (shared)");
                MockPlc.Mode mode = "raw".equals(session.info().mode()) ? MockPlc.Mode.RAW : MockPlc.Mode.RFC2217;
                MockPlc relay = new MockPlc(mode);
                relay.signature(() -> "PlcDock " + version()
                        + (session.peerSignature().isEmpty() ? "" : " via " + session.peerSignature()));
                relay.tap((direction, data, length) -> record(plcName, log, 'c',
                        (System.nanoTime() - started) / 1_000_000, direction, data, length));
                relay.relay(frame -> {
                    try {
                        byte[] answer = session.relay(frame, who);
                        return answer;
                    } catch (IOException failure) {
                        liveNote(plcName, "shared: " + failure.getMessage());
                        return null;
                    }
                });
                relay.serve(client);
                note(plcName, log, "closed");
            }
        } catch (IOException failure) {
            liveNote(plcName, "shared session ended: " + failure.getMessage());
        } finally {
            session.endShared(who);
            activity.add(plcName, "capture", "shared session ended for " + who);
        }
    }

    private void serve(Listener listener, Socket client) {
        Entry entry = listener.entry;
        if (entry.mocked()) {
            serveMock(listener, client, client.getInetAddress().getHostAddress(), deviceOf(entry.device()), entry.device());
            return;
        }
        String plcName = entry.name();
        AdapterSession session = registry.find(AdapterRegistry.DEFAULT.equals(plcName) ? null : plcName);
        String who = client.getInetAddress().getHostAddress();
        try (client) {
            if (session == null) {
                throw new IOException("No PLC named " + plcName);
            }
            if (session.info().host().isEmpty()) {
                throw new IOException("The adapter of PLC " + plcName + " is not configured");
            }
            serveShared(listener, client, session, who);
        } catch (IOException failure) {
            liveNote(plcName, "capture ended: " + failure.getMessage());
            LOG.log(System.Logger.Level.WARNING, "Capture ended for {0}: {1}", who, failure.getMessage());
            activity.add(plcName, "err", "capture ended: " + failure.getMessage());
        } finally {
            release(listener);
        }
    }

    /** A note for the live view only: events that happen before or without a log file (refusals, failed connects). */
    private void liveNote(String name, String text) {
        addLive('n', name, "# " + Instant.now() + " " + text);
    }

    private synchronized void note(String name, BufferedWriter log, String text) {
        try {
            String line = "# " + Instant.now() + " " + text;
            addLive('n', name, line);
            log.write(line + "\n");
            log.flush();
        } catch (IOException failure) {
            LOG.log(System.Logger.Level.DEBUG, "Capture log failed", failure);
        }
    }

    /** One hex and text dump per read, same layout as tools/wire-proxy.cjs. */
    private synchronized void record(String name, BufferedWriter log, char source, long elapsed, char direction, byte[] data, int length) {
        try {
            for (int at = 0; at < length; at += WIDTH) {
                int count = Math.min(WIDTH, length - at);
                StringBuilder hex = new StringBuilder();
                StringBuilder text = new StringBuilder();
                for (int i = 0; i < count; i++) {
                    int value = data[at + i] & 0xff;
                    hex.append(i == 0 ? "" : " ").append(String.format("%02x", value));
                    text.append(value >= 0x20 && value < 0x7f ? (char) value : '.');
                }
                String head = at == 0 ? String.format("%9d %c %5d", elapsed, direction, length) : " ".repeat(17);
                String line = head + "  " + String.format("%-" + (WIDTH * 3 - 1) + "s", hex) + " | " + text;
                addLive(source, name, line);
                log.write(line + "\n");
            }
            String meaning = describe(data, length);
            if (meaning != null) {
                addLive(source, name, "                 = " + meaning);
            }
            log.flush();
        } catch (IOException failure) {
            LOG.log(System.Logger.Level.DEBUG, "Capture log failed", failure);
        }
    }

    /**
     * Lines of the live view are {@code source|name|text}. Source: c = client at the endpoint (vendor software),
     * p = PlcDock's own commands, n = note. Name: the PLC or board that the line belongs to.
     */
    private void addLive(char source, String name, String line) {
        synchronized (live) {
            live.addLast(source + "|" + name + "|" + line);
            while (live.size() > LIVE_LINES) {
                live.removeFirst();
                liveBase++;
            }
        }
    }

    /** Lines recorded since position {@code since}; the second entry of the result is the position to ask for next. */
    Map<String, Object> liveSince(long since) {
        synchronized (live) {
            long start = Math.max(since, liveBase);
            List<String> lines = live.stream().skip(start - liveBase).toList();
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("lines", lines);
            body.put("next", liveBase + live.size());
            return body;
        }
    }

    /** One-line meaning of a chunk that is exactly one EASY telegram, otherwise null. */
    static String describe(byte[] data, int length) {
        if (length < 6 || (data[0] != 0x45 && data[0] != 0x65) || (data[1] & 0xff) + 2 != length) {
            return null;
        }
        int size = data[1] & 0xff;
        int check = 0;
        for (int i = 1; i < size; i++) {
            check ^= data[i] & 0xff;
            for (int bit = 0; bit < 8; bit++) {
                check = (check >>> 1) ^ ((check & 1) == 0 ? 0 : 0xa001);
            }
        }
        boolean valid = check == ((data[size] & 0xff) | (data[size + 1] & 0xff) << 8);
        StringBuilder text = new StringBuilder();
        if (data[0] == 0x45) {
            int mode = (data[2] & 0xff) >> 5;
            text.append("request ").append(new String[] {"read", "write", "command", "?", "?", "?", "?", "?"}[mode])
                    .append(" net ").append(data[2] & 0x0f).append(" cmd 0x").append(String.format("%02x", data[4] & 0xff));
            if (mode != 2 && size >= 7) {
                text.append(" arg 0x").append(String.format("%04x", (data[5] & 0xff) | (data[6] & 0xff) << 8));
                if (size > 7) {
                    text.append(" data");
                    for (int i = 7; i < size; i++) {
                        text.append(String.format(" %02x", data[i] & 0xff));
                    }
                }
            }
        } else {
            text.append("response ").append(data[2] == 0 ? "ok" : "error");
            for (int i = 4; i < size; i++) {
                text.append(i == 4 ? " data " : " ").append(String.format("%02x", data[i] & 0xff));
            }
        }
        return text.append(valid ? "" : " (CRC wrong)").toString();
    }

    @PreDestroy
    synchronized void stop() {
        registry.setMocks(Map.of());
        viewPorts.forEach(CaptureEndpoint::close);
        viewPorts.clear();
        listeners.values().forEach(listener -> {
            if (listener.socket != null) {
                close(listener.socket);
            }
        });
        listeners.clear();
    }

    private static void close(AutoCloseable connection) {
        try {
            connection.close();
        } catch (Exception failure) {
            LOG.log(System.Logger.Level.DEBUG, "Failed to close capture connection", failure);
        }
    }
}
