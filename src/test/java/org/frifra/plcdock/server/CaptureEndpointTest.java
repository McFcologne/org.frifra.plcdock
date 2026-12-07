package org.frifra.plcdock.server;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.io.InputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.stream.Stream;
import org.frifra.plcdock.testsupport.FakeAdapter;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class CaptureEndpointTest {
    @TempDir Path dir;

    private static int freePort() throws Exception {
        try (ServerSocket s = new ServerSocket(0)) { return s.getLocalPort(); }
    }

    /**
     * First port of {@code count} consecutive free ports (listeners that start at a base port take the ports behind it).
     * The run lies below the ephemeral port range (macOS from 49152, Linux from 32768): there, any outgoing connection
     * of this or another process, even a refused one, takes a port number at any moment.
     */
    private static int freePorts(int count) throws Exception {
        for (int attempt = 0; attempt < 50; attempt++) {
            int first = 20000 + java.util.concurrent.ThreadLocalRandom.current().nextInt(10000);
            java.util.List<ServerSocket> held = new java.util.ArrayList<>();
            try {
                // on the loopback address, like the listeners: a wildcard bind succeeds on macOS beside a listener on 127.0.0.1
                for (int i = 0; i < count; i++) held.add(new ServerSocket(first + i, 1, java.net.InetAddress.getLoopbackAddress()));
                return first;
            } catch (java.io.IOException busy) {
                // one of them is taken: try another start
            } finally {
                for (ServerSocket s : held) s.close();
            }
        }
        throw new IllegalStateException("no run of " + count + " free ports");
    }

    private static byte[] readN(InputStream in, int n) throws Exception {
        byte[] out = in.readNBytes(n);
        assertEquals(n, out.length);
        return out;
    }

    private CaptureEndpoint endpoint(AdapterSession session, boolean allowed, int port) throws Exception {
        return endpoint(session, allowed, port, "");
    }

    /** Smallest byte pattern that passes the 32-bit DLL check. */
    private static byte[] fakeDll() {
        byte[] data = new byte[0x100];
        data[0] = 'M';
        data[1] = 'Z';
        data[0x3c] = (byte) 0x80;
        data[0x80] = 'P';
        data[0x81] = 'E';
        data[0x84] = 0x4c;
        data[0x85] = 0x01;
        data[0x96] = 0x00;
        data[0x97] = 0x20;
        return data;
    }

    private CaptureEndpoint endpoint(AdapterSession session, boolean allowed, int port, String dllUrl) throws Exception {
        AdapterRegistry registry = mock(AdapterRegistry.class);
        when(registry.find(null)).thenReturn(session);
        AccessControl access = mock(AccessControl.class);
        CaptureEndpoint endpoint = new CaptureEndpoint(port, "127.0.0.1", "default", dir.toString(), dllUrl,
                mock(SettingsStore.class), registry, access, mock(ActivityLog.class));
        endpoint.start();
        if (!allowed) { // a capture whitelist that does not list the test client
            endpoint.save(new CaptureEndpoint.Config(true, port, "default", false, false, "CLASSIC_16", 100,
                    java.util.List.of(), java.util.List.of("10.9.9.0/24")));
        }
        return endpoint;
    }

    /** Identify, net 0: marker 0x45, length 7, mode/net 0, flags 0, command 0x80, argument 0, CRC. */
    private static final byte[] IDENTIFY = {0x45, 0x07, 0x00, 0x00, (byte) 0x80, 0x00, 0x00, 0x00, 0x5f};

    @Test
    void relaysRequestsToThePlcAndWritesALog() throws Exception {
        try (FakeAdapter adapter = new FakeAdapter(FakeAdapter.Mode.RAW)) {
            AdapterSession session = new AdapterSession("default", 0, "127.0.0.1", adapter.port(), "raw", 9600, 2000, 1000, 0, false);
            int port = freePort();
            CaptureEndpoint endpoint = endpoint(session, true, port);
            try {
                try (Socket client = new Socket("127.0.0.1", port)) {
                    client.getOutputStream().write(IDENTIFY);
                    byte[] got = readN(client.getInputStream(), 8);
                    assertEquals(0x65, got[0] & 0xff);
                    assertEquals(0x06, got[1]);
                    Thread.sleep(100);
                }
                Thread.sleep(300);
                try (Stream<Path> logs = Files.list(dir.resolve("capture"))) {
                    String text = Files.readString(logs.findFirst().orElseThrow());
                    assertTrue(text.contains("45 07 00 00 80 00 00 00 5f"), text);
                    assertTrue(text.contains(">") && text.contains("<"), text);
                }
            } finally {
                endpoint.stop();
            }
        }
    }

    @Test
    void plcDockAndTheExternalClientTakeTurnsOnTheSameAdapter() throws Exception {
        try (FakeAdapter adapter = new FakeAdapter(FakeAdapter.Mode.RAW)) {
            AdapterSession session = new AdapterSession("default", 0, "127.0.0.1", adapter.port(), "raw", 9600, 2000, 1000, 0, false);
            int port = freePort();
            CaptureEndpoint endpoint = endpoint(session, true, port);
            try (Socket client = new Socket("127.0.0.1", port)) {
                client.getOutputStream().write(IDENTIFY);
                readN(client.getInputStream(), 8);
                // the client stays connected: PlcDock's own requests still work, reading and writing
                assertEquals(0x0204, session.identify());
                session.writeObjectValue(0, 4, 1, 1, 1);
                client.getOutputStream().write(IDENTIFY);
                assertEquals(0x65, readN(client.getInputStream(), 8)[0] & 0xff);
                assertEquals(1, adapter.connections(), "one connection to the adapter serves both");
            } finally {
                endpoint.stop();
            }
        }
    }

    @Test
    void developerModeStartsAndStopsTheListenerAtRuntime() throws Exception {
        try (FakeAdapter adapter = new FakeAdapter(FakeAdapter.Mode.RAW)) {
            AdapterSession session = new AdapterSession("default", 0, "127.0.0.1", adapter.port(), "raw", 9600, 2000, 1000, 0, false);
            CaptureEndpoint endpoint = endpoint(session, true, 0);
            int port = freePort();
            try {
                assertEquals(false, endpoint.state().get("listening"));
                endpoint.save(new CaptureEndpoint.Config(true, port, "default", false));
                assertEquals(true, endpoint.state().get("listening"));
                try (Socket client = new Socket("127.0.0.1", port)) {
                    client.getOutputStream().write(IDENTIFY);
                    assertEquals(0x65, readN(client.getInputStream(), 8)[0] & 0xff);
                }
                endpoint.save(new CaptureEndpoint.Config(false, port, "default", false));
                assertEquals(false, endpoint.state().get("listening"));
                // nobody listens any more: the connection is refused, possibly after a moment while the closed
                // listener is still shutting down
                boolean refused = false;
                for (int attempt = 0; attempt < 30 && !refused; attempt++) {
                    try (Socket stray = new Socket("127.0.0.1", port)) {
                        Thread.sleep(100);
                    } catch (java.io.IOException expected) {
                        refused = true;
                    }
                }
                assertTrue(refused, "the closed listener still accepts connections");
            } finally {
                endpoint.stop();
            }
        }
    }

    @Test
    void liveViewShowsTheTrafficWithItsMeaning() throws Exception {
        try (FakeAdapter adapter = new FakeAdapter(FakeAdapter.Mode.RAW)) {
            AdapterSession session = new AdapterSession("default", 0, "127.0.0.1", adapter.port(), "raw", 9600, 2000, 1000, 0, false);
            int port = freePort();
            CaptureEndpoint endpoint = endpoint(session, true, port);
            try (Socket client = new Socket("127.0.0.1", port)) {
                // identify, net 0: marker 0x45, length 7, mode/net 0, flags 0, command 0x80, argument 0, CRC
                byte[] request = {0x45, 0x07, 0x00, 0x00, (byte) 0x80, 0x00, 0x00, 0x00, 0x5f};
                client.getOutputStream().write(request);
                readN(client.getInputStream(), 8);
                Thread.sleep(300);
                @SuppressWarnings("unchecked")
                java.util.List<String> lines = (java.util.List<String>) endpoint.liveSince(0).get("lines");
                String all = String.join("\n", lines);
                assertTrue(all.contains("45 07 00 00 80 00 00 00 5f"), all);
                assertTrue(all.contains("request read net 0 cmd 0x80"), all);
                assertTrue(all.contains("response ok data 04 02"), all);
                long next = (Long) endpoint.liveSince(0).get("next");
                assertTrue(((java.util.List<?>) endpoint.liveSince(next).get("lines")).isEmpty());
            } finally {
                endpoint.stop();
            }
        }
    }

    @Test
    void ownTrafficIsMarkedAndKeptApartFromTheClient() throws Exception {
        CaptureEndpoint endpoint = endpoint(null, true, freePort());
        try {
            endpoint.recordOwn("default", '>', new byte[] {0x45, 0x07, 0x00, 0x00, (byte) 0x80});
            endpoint.recordOwn("default", '>', new byte[] {0x00, 0x00, 0x00, 0x5f});
            Thread.sleep(200);
            @SuppressWarnings("unchecked")
            java.util.List<String> lines = (java.util.List<String>) endpoint.liveSince(0).get("lines");
            assertTrue(lines.stream().anyMatch(l -> l.startsWith("p|") && l.contains("45 07 00 00 80")), lines.toString());
            assertTrue(lines.stream().anyMatch(l -> l.startsWith("p|") && l.contains("request read net 0")), lines.toString());
            assertTrue(endpoint.logs().stream().anyMatch(n -> n.startsWith("plcdock-client-")));
        } finally {
            endpoint.stop();
            AdapterSession.wireTap = null;
        }
    }

    @Test
    void liveViewShowsWhyAConnectionFailed() throws Exception {
        int port = freePort();
        CaptureEndpoint endpoint = endpoint(null, true, port);
        try {
            try (Socket client = new Socket("127.0.0.1", port)) {
                client.getInputStream().read();
            }
            String lines = "";
            for (int wait = 0; wait < 40 && !lines.contains("capture ended"); wait++) {
                Thread.sleep(50);
                lines = String.join("\n", (java.util.List<String>) endpoint.liveSince(0).get("lines"));
            }
            assertTrue(lines.contains("connection from 127.0.0.1"), lines);
            assertTrue(lines.contains("capture ended: No PLC named default"), lines);
            assertTrue(((java.util.List<?>) endpoint.state().get("plcs")).isEmpty());
        } finally {
            endpoint.stop();
            AdapterSession.wireTap = null;
        }
    }

    @Test
    void captureWhitelistIsValidatedAndKept() throws Exception {
        int port = freePort();
        CaptureEndpoint endpoint = endpoint(null, true, port);
        try {
            assertThrows(IllegalArgumentException.class, () -> endpoint.save(new CaptureEndpoint.Config(true, port,
                    "default", false, true, "CLASSIC_16", 100, java.util.List.of(), java.util.List.of("not-an-address"))));
            endpoint.save(new CaptureEndpoint.Config(true, port, "default", false, true, "CLASSIC_16", 100,
                    java.util.List.of(), java.util.List.of(" 10.9.9.0/24 ", "127.0.0.1")));
            assertEquals(java.util.List.of("10.9.9.0/24", "127.0.0.1"), endpoint.state().get("allowedIps"));
            try (Socket client = new Socket("127.0.0.1", port)) {
                client.setSoTimeout(3000);
                assertEquals(21, client.getInputStream().readNBytes(21).length, "a listed address is let in");
            }
        } finally {
            endpoint.stop();
        }
    }

    @Test
    void mockAnswersWithoutAnAdapterAndOnlyThenAllowsWriteCommands() throws Exception {
        int port = freePort();
        CaptureEndpoint endpoint = endpoint(null, true, port);
        try {
            endpoint.storeDll(fakeDll());
            assertThrows(IllegalArgumentException.class, () -> endpoint.probePackage("192.168.1.5", true),
                    "no write commands without the mock");
            endpoint.save(new CaptureEndpoint.Config(true, port, "default", false, true, "CLASSIC_16"));
            assertTrue(endpoint.probePackage("192.168.1.5", true).length > 0);
            assertThrows(IllegalArgumentException.class, () -> endpoint.save(
                    new CaptureEndpoint.Config(true, port, "default", false, true, "NO_SUCH_DEVICE")));
            try (Socket client = new Socket("127.0.0.1", port)) {
                client.setSoTimeout(3000);
                InputStream in = client.getInputStream();
                in.readNBytes(21); // the greeting of the adapter
                client.getOutputStream().write(new byte[] {0x45, 0x07, 0x00, 0x00, (byte) 0x80, 0x00, 0x00, 0x00, 0x5f});
                byte[] answer = in.readNBytes(8);
                assertEquals(0x65, answer[0] & 0xff);
                assertEquals(0x00, answer[2], "status ok");
                assertEquals(0x40, answer[5] & 0xff, "identification of the classic family");
                // a time switch read, as the original DLL sent it: answered with "function block does not exist" (0x40)
                client.getOutputStream().write(new byte[] {0x45, 0x07, 0x01, 0x00, 0x10, 0x01, 0x1d, (byte) 0xfc, 0x2b});
                byte[] refused = in.readNBytes(7);
                assertEquals(1, refused[2], "error status");
                assertEquals(0x40, refused[4] & 0xff);
                // the clock write of the original DLL (12:00, 1 January 2026) comes back with the next read
                client.getOutputStream().write(new byte[] {0x45, 0x0c, 0x21, 0x00, 0x1b, 0x00, 0x00, 0x0c, 0x00, 0x01, 0x01, 0x1a,
                        (byte) 0xee, (byte) 0xda});
                assertEquals(0, in.readNBytes(7)[2], "write acknowledged");
                client.getOutputStream().write(new byte[] {0x45, 0x07, 0x01, 0x00, 0x1b, 0x00, 0x00, 0x4c, 0x70});
                byte[] clock = in.readNBytes(11);
                assertEquals(java.util.List.of(12, 0, 1, 1, 26), java.util.List.of(clock[4] & 0xff, clock[5] & 0xff, clock[6] & 0xff,
                        clock[7] & 0xff, clock[8] & 0xff));
            }
            // the time switch written by the original DLL (26.1.1 to 26.1.2, channel 1) is part of the block read afterwards
            Thread.sleep(500);
            try (Socket third = new Socket("127.0.0.1", port)) {
                third.setSoTimeout(3000);
                InputStream in = third.getInputStream();
                in.readNBytes(21);
                third.getOutputStream().write(new byte[] {0x45, 0x0d, 0x21, 0x00, 0x10, 0x01, 0x1d, 0x01, 0x03, 0x21, 0x34, 0x22, 0x34,
                        (byte) 0x94, (byte) 0xb6});
                assertEquals(0, in.readNBytes(7)[2], "write acknowledged");
                third.getOutputStream().write(new byte[] {0x45, 0x07, 0x01, 0x00, 0x10, 0x01, 0x1d, (byte) 0xfc, 0x2b});
                byte[] block = in.readNBytes(0x18 + 6);
                assertEquals(0x18 + 4, block[1] & 0xff, "length of the block plus four");
                assertEquals(java.util.List.of(0x21, 0x34, 0x22, 0x34), java.util.List.of(block[4 + 12] & 0xff, block[4 + 13] & 0xff,
                        block[4 + 14] & 0xff, block[4 + 15] & 0xff), "word of channel 1 at offset 12");
            }
            Thread.sleep(500);
            // a new connection (the DLL reconnects for the MC_ functions) sees what was written before
            Thread.sleep(500);
            try (Socket again = new Socket("127.0.0.1", port)) {
                again.setSoTimeout(3000);
                InputStream in = again.getInputStream();
                in.readNBytes(21);
                again.getOutputStream().write(new byte[] {0x45, 0x07, 0x01, 0x00, 0x1b, 0x00, 0x00, 0x4c, 0x70});
                byte[] clock = in.readNBytes(11);
                assertEquals(java.util.List.of(12, 0, 1, 1, 26), java.util.List.of(clock[4] & 0xff, clock[5] & 0xff, clock[6] & 0xff,
                        clock[7] & 0xff, clock[8] & 0xff), "state survives a reconnect");
            }
            Thread.sleep(200);
            assertTrue(endpoint.logs().stream().anyMatch(n -> n.endsWith("-mock.log")), endpoint.logs().toString());
            String lines = String.join("\n", (java.util.List<String>) endpoint.liveSince(0).get("lines"));
            assertTrue(lines.contains("SIMULATED"), lines);
        } finally {
            endpoint.stop();
            AdapterSession.wireTap = null;
        }
    }

    @Test
    void onlyA32BitWindowsDllIsAccepted() throws Exception {
        CaptureEndpoint endpoint = endpoint(null, true, freePort());
        try {
            assertThrows(IllegalArgumentException.class, () -> endpoint.storeDll("not a dll".getBytes(StandardCharsets.UTF_8)));
            byte[] x64 = fakeDll();
            x64[0x84] = (byte) 0x64;
            x64[0x85] = (byte) 0x86;
            assertThrows(IllegalArgumentException.class, () -> endpoint.storeDll(x64));
            assertEquals(false, ((java.util.Map<?, ?>) endpoint.state().get("dll")).get("present"));
            endpoint.storeDll(fakeDll());
            assertEquals(true, ((java.util.Map<?, ?>) endpoint.state().get("dll")).get("present"));
        } finally {
            endpoint.stop();
        }
    }

    @Test
    void fetchesTheDllFromAZipOnTheConfiguredAddress() throws Exception {
        java.io.ByteArrayOutputStream archive = new java.io.ByteArrayOutputStream();
        try (java.util.zip.ZipOutputStream zip = new java.util.zip.ZipOutputStream(archive)) {
            zip.putNextEntry(new java.util.zip.ZipEntry("Doku/readme.txt"));
            zip.write(1);
            zip.closeEntry();
            zip.putNextEntry(new java.util.zip.ZipEntry("EASY_COM.dll"));
            zip.write(fakeDll());
            zip.closeEntry();
        }
        com.sun.net.httpserver.HttpServer server = com.sun.net.httpserver.HttpServer.create(new java.net.InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/lib.zip", exchange -> {
            exchange.sendResponseHeaders(200, archive.size());
            exchange.getResponseBody().write(archive.toByteArray());
            exchange.close();
        });
        server.start();
        CaptureEndpoint endpoint = endpoint(null, true, freePort(), "http://127.0.0.1:" + server.getAddress().getPort() + "/lib.zip");
        try {
            endpoint.fetchDll();
            assertEquals(true, ((java.util.Map<?, ?>) endpoint.state().get("dll")).get("present"));
        } finally {
            endpoint.stop();
            server.stop(0);
        }
    }

    @Test
    void probePackageCarriesTheSettingsOfTheServer() throws Exception {
        CaptureEndpoint endpoint = endpoint(null, true, freePort());
        try {
            assertThrows(IllegalArgumentException.class, () -> endpoint.probePackage("192.168.1.5", false), "no DLL, no ZIP");
            endpoint.storeDll(fakeDll());
            int port = (Integer) endpoint.state().get("port");
            java.util.Map<String, String> files = new java.util.HashMap<>();
            try (java.util.zip.ZipInputStream zip = new java.util.zip.ZipInputStream(
                    new java.io.ByteArrayInputStream(endpoint.probePackage("192.168.1.5", false)))) {
                for (var entry = zip.getNextEntry(); entry != null; entry = zip.getNextEntry()) {
                    files.put(entry.getName(), new String(zip.readAllBytes(), StandardCharsets.UTF_8));
                }
            }
            assertEquals(java.util.Set.of("EASY_COM.dll", "probe.ps1", "run.cmd", "probe.cfg", "README.txt"), files.keySet());
            assertTrue(files.get("probe.cfg").contains("ip = 192.168.1.5"));
            assertTrue(files.get("probe.cfg").contains("port = " + port));
            assertFalse(files.get("probe.cfg").contains("{{"), "all placeholders filled");
            assertFalse(files.get("probe.cfg").contains("Write_Object_Value i:${net} i:4 i:0 i:1 r:1"));
            assertTrue(files.get("run.cmd").contains("\r\n"));
            assertTrue(files.get("probe.cfg").contains("connection = ethernet"));
            java.util.zip.ZipInputStream withCom = new java.util.zip.ZipInputStream(
                    new java.io.ByteArrayInputStream(endpoint.probePackage("192.168.1.5", false, 3)));
            String cfg = "";
            for (var entry = withCom.getNextEntry(); entry != null; entry = withCom.getNextEntry()) {
                if (entry.getName().equals("probe.cfg")) {
                    cfg = new String(withCom.readAllBytes(), StandardCharsets.UTF_8);
                }
            }
            assertTrue(cfg.contains("connection = com") && cfg.contains("com = 3"), cfg);
            assertThrows(IllegalArgumentException.class, () -> endpoint.probePackage("bad host!", false));
            // without the mock only the state-neutral list is possible: the clock written back with its own value
            assertThrows(IllegalArgumentException.class, () -> endpoint.probePackage("192.168.1.5", true, 0, false));
            String safe = "";
            try (java.util.zip.ZipInputStream zip = new java.util.zip.ZipInputStream(
                    new java.io.ByteArrayInputStream(endpoint.probePackage("192.168.1.5", false, 3, true)))) {
                for (var entry = zip.getNextEntry(); entry != null; entry = zip.getNextEntry()) {
                    if (entry.getName().equals("probe.cfg")) {
                        safe = new String(zip.readAllBytes(), StandardCharsets.UTF_8);
                    }
                }
            }
            assertTrue(safe.contains("Write_Clock i:${net} r:@year"), safe);
            assertFalse(safe.contains("Stop_Program") || safe.contains("Write_Object_Value"), safe);
        } finally {
            endpoint.stop();
            AdapterSession.wireTap = null;
        }
    }

    @Test
    void addressesInTheAdapterNetworkComeFirst() {
        java.util.List<String> all = CaptureEndpoint.localAddresses("");
        for (String address : all) {
            java.util.List<String> sorted = CaptureEndpoint.localAddresses(address.substring(0, address.lastIndexOf('.')) + ".253");
            assertTrue(sorted.get(0).startsWith(address.substring(0, address.lastIndexOf('.') + 1)), sorted.toString());
            assertEquals(all.size(), sorted.size());
        }
    }

    @Test
    void logFileNamesCannotLeaveTheCaptureFolder() throws Exception {
        CaptureEndpoint endpoint = endpoint(null, true, 0);
        assertNull(endpoint.logFile("../plcdock-settings.json"));
        assertNull(endpoint.logFile("..%2Fx.log"));
    }

    @Test
    void refusesClientsOutsideTheWhitelist() throws Exception {
        try (FakeAdapter adapter = new FakeAdapter(FakeAdapter.Mode.ECHO)) {
            AdapterSession session = new AdapterSession("default", 0, "127.0.0.1", adapter.port(), "raw", 9600, 2000, 1000, 0, false);
            int port = freePort();
            CaptureEndpoint endpoint = endpoint(session, false, port);
            try (Socket client = new Socket("127.0.0.1", port)) {
                client.setSoTimeout(2000);
                assertEquals(-1, client.getInputStream().read());
                assertEquals(0, adapter.connections());
            } finally {
                endpoint.stop();
            }
        }
    }

    @Test
    void onlyOneClientAtATimeAndTheAdapterIsFreeAfterwards() throws Exception {
        try (FakeAdapter adapter = new FakeAdapter(FakeAdapter.Mode.RAW)) {
            AdapterSession session = new AdapterSession("default", 0, "127.0.0.1", adapter.port(), "raw", 9600, 2000, 1000, 0, false);
            int port = freePort();
            CaptureEndpoint endpoint = endpoint(session, true, port);
            try {
                Socket first = new Socket("127.0.0.1", port);
                Thread.sleep(300);
                try (Socket second = new Socket("127.0.0.1", port)) {
                    second.setSoTimeout(2000);
                    assertEquals(-1, second.getInputStream().read());
                }
                first.close();
                Thread.sleep(500);
                assertEquals(0x0204, session.identify());
            } finally {
                endpoint.stop();
            }
        }
    }

    @Test
    void severalClientsAtOnceWhenTheParallelSettingIsOn() throws Exception {
        try (FakeAdapter adapter = new FakeAdapter(FakeAdapter.Mode.RAW)) {
            AdapterSession session = new AdapterSession("default", 0, "127.0.0.1", adapter.port(), "raw", 9600, 2000, 1000, 0, false);
            int port = freePort();
            CaptureEndpoint endpoint = endpoint(session, true, port);
            try {
                endpoint.save(new CaptureEndpoint.Config(true, port, "default", false, false, "CLASSIC_16", 100,
                        java.util.List.of(), java.util.List.of(), true));
                try (Socket first = new Socket("127.0.0.1", port)) {
                    assertEquals(0x65, ask(first)[0] & 0xff);
                    // the first client stays connected; the second one is not refused
                    try (Socket second = new Socket("127.0.0.1", port)) {
                        assertEquals(0x65, ask(second)[0] & 0xff, "the second client is served");
                        assertEquals(0x65, ask(first)[0] & 0xff, "and so is the first one afterwards");
                    }
                }
                Thread.sleep(500);
                assertEquals(0x0204, session.identify(), "the adapter is free after both clients left");
            } finally {
                endpoint.stop();
            }
        }
    }

    /** Sends the identification request through a capture connection and returns the first 8 bytes of the answer. */
    private static byte[] ask(Socket client) throws Exception {
        client.setSoTimeout(3000);
        client.getOutputStream().write(IDENTIFY);
        client.getOutputStream().flush();
        return client.getInputStream().readNBytes(8);
    }

    private static AdapterSession.Info info(String name) {
        return new AdapterSession.Info(name, 0, "127.0.0.1", 1, "raw", 9600, 0, 0, false, "", "", "", "", false);
    }

    private CaptureEndpoint endpointWithPlcs(String... names) throws Exception {
        AdapterRegistry registry = mock(AdapterRegistry.class);
        when(registry.listConfigured()).thenReturn(java.util.Arrays.stream(names).map(CaptureEndpointTest::info).toList());
        AccessControl access = mock(AccessControl.class);
        when(access.ipAllowed(any(InetAddress.class))).thenReturn(true);
        CaptureEndpoint endpoint = new CaptureEndpoint(0, "127.0.0.1", "default", dir.toString(), "",
                mock(SettingsStore.class), registry, access, mock(ActivityLog.class));
        endpoint.start();
        return endpoint;
    }

    @Test
    void everyPlcAndEveryVirtualBoardGetsItsOwnListener() throws Exception {
        CaptureEndpoint endpoint = endpointWithPlcs("default", "dach");
        int base = freePorts(4);  // the two PLCs take base and base + 1, the virtual board base + 3
        int board = base + 3;
        try {
            endpoint.save(new CaptureEndpoint.Config(true, 0, "default", false, false, "CLASSIC_16", base,
                    java.util.List.of(new CaptureEndpoint.Entry("lab", true, board, "mock", "CLASSIC_16", true))));
            @SuppressWarnings("unchecked")
            java.util.List<java.util.Map<String, Object>> rows =
                    (java.util.List<java.util.Map<String, Object>>) endpoint.state().get("entries");
            assertEquals(java.util.List.of("lab", "default", "dach"), rows.stream().map(r -> r.get("name")).toList());
            assertTrue(rows.stream().allMatch(r -> Boolean.TRUE.equals(r.get("listening"))), rows.toString());
            assertEquals(3, rows.stream().map(r -> r.get("port")).distinct().count(), "every listener has its own port");
            try (Socket client = new Socket("127.0.0.1", board)) {
                client.setSoTimeout(3000);
                InputStream in = client.getInputStream();
                in.readNBytes(21);
                client.getOutputStream().write(IDENTIFY);
                assertEquals(0x65, readN(in, 8)[0] & 0xff, "the virtual board answers without a PLC");
            }
        } finally {
            endpoint.stop();
            AdapterSession.wireTap = null;
        }
    }

    @Test
    void entriesWithTheSamePortOrANameOfAPlcAreRefused() throws Exception {
        CaptureEndpoint endpoint = endpointWithPlcs("default", "dach");
        try {
            var twice = java.util.List.of(new CaptureEndpoint.Entry("a", true, 5000, "mock", "CLASSIC_16", true),
                    new CaptureEndpoint.Entry("b", true, 5000, "mock", "CLASSIC_16", true));
            assertThrows(IllegalArgumentException.class, () -> endpoint.save(
                    new CaptureEndpoint.Config(true, 0, "default", false, false, "CLASSIC_16", 100, twice)));
            var clash = java.util.List.of(new CaptureEndpoint.Entry("dach", true, 5001, "mock", "CLASSIC_16", true));
            assertThrows(IllegalArgumentException.class, () -> endpoint.save(
                    new CaptureEndpoint.Config(true, 0, "default", false, false, "CLASSIC_16", 100, clash)));
        } finally {
            endpoint.stop();
            AdapterSession.wireTap = null;
        }
    }

    @Test
    void prunesOldAndSurplusRecordings() throws Exception {
        java.nio.file.Path capture = dir.resolve("capture");
        java.nio.file.Files.createDirectories(capture);
        long now = System.currentTimeMillis();
        for (int n = 0; n < 5; n++) { // 0 is the newest
            java.nio.file.Path file = capture.resolve("r" + n + ".log");
            java.nio.file.Files.writeString(file, "x");
            file.toFile().setLastModified(now - n * 3_600_000L);
        }
        java.nio.file.Path old = capture.resolve("old.log");
        java.nio.file.Files.writeString(old, "x");
        old.toFile().setLastModified(now - 40L * 86_400_000L);
        CaptureEndpoint endpoint = endpoint(mock(AdapterSession.class), true, freePort(), "");
        try {
            org.springframework.test.util.ReflectionTestUtils.setField(endpoint, "keepFiles", 3);
            endpoint.prune();
            org.junit.jupiter.api.Assertions.assertEquals(java.util.List.of("r2.log", "r1.log", "r0.log"), endpoint.logs());
        } finally {
            endpoint.stop();
        }
    }

    @Test
    void anotherPlcDockRecognisesTheEndpointAsACascade() throws Exception {
        try (FakeAdapter adapter = new FakeAdapter(FakeAdapter.Mode.RFC2217)) {
            AdapterSession first = new AdapterSession("default", 0, "127.0.0.1", adapter.port(), "auto", 9600, 2000, 1000, 0, false);
            int port = freePort();
            CaptureEndpoint endpoint = endpoint(first, true, port);
            AdapterSession second = new AdapterSession("cascade", 0, "127.0.0.1", port, "auto", 9600, 2000, 1000, 0, false);
            try {
                assertEquals(0x0204, second.identify());
                assertTrue(second.peerSignature().startsWith("PlcDock "), second.peerSignature());
            } finally {
                second.close();
                endpoint.stop();
                first.close();
            }
        }
    }
}
