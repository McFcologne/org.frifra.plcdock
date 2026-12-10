package org.frifra.plcdock.server;

import org.apache.sshd.client.SshClient;
import org.apache.sshd.client.keyverifier.AcceptAllServerKeyVerifier;
import org.apache.sshd.client.session.ClientSession;
import org.apache.sshd.common.SshException;
import org.apache.sshd.common.util.net.SshdSocketAddress;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayOutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.PublicKey;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;

/** The SSH server with a real client on the loopback address. */
class SshConsoleTest {
    private static final Duration WAIT = Duration.ofSeconds(10);

    @TempDir
    Path directory;

    private SshClient client;
    private SshConsole server;
    private final List<String> logins = new ArrayList<>();
    private boolean addressAllowed = true;

    private final SshConsole.Console plcs = new SshConsole.Console() {
        @Override
        public String run(String plc, String line) {
            return (plc == null ? "default" : plc) + " did " + line;
        }

        @Override
        public boolean exists(String plc) {
            return plc.equals("keller");
        }

        @Override
        public String defaultName() {
            return "default";
        }

        @Override
        public List<String> plcs() {
            return List.of("default", "keller");
        }
    };

    @BeforeEach
    void startClient() {
        client = SshClient.setUpDefaultClient();
        client.setServerKeyVerifier(AcceptAllServerKeyVerifier.INSTANCE);
        client.start();
    }

    @AfterEach
    void stop() {
        client.stop();
        if (server != null) {
            server.stop();
        }
    }

    private static int freePort() throws Exception {
        try (ServerSocket socket = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            return socket.getLocalPort();
        }
    }

    private SshConsole start() throws Exception {
        return start(plcs);
    }

    private SshConsole start(SshConsole.Console console) throws Exception {
        server = new SshConsole(freePort(), "127.0.0.1", directory.resolve("hostkey"), (user, password, peer) -> {
            logins.add(user);
            return addressAllowed && user.equals("api") && password.equals("right-password");
        }, console);
        server.start();
        assertTrue(server.boundPort() > 0, "the server did not start");
        return server;
    }

    private ClientSession session(String user, String password) throws Exception {
        ClientSession session = client.connect(user, "127.0.0.1", server.boundPort()).verify(WAIT).getSession();
        session.addPasswordIdentity(password);
        return session;
    }

    private static boolean authenticates(ClientSession session) throws Exception {
        try {
            session.auth().verify(WAIT);
            return true;
        } catch (SshException refused) {
            return false;
        }
    }

    private String exec(ClientSession session, String command) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        session.executeRemoteCommand(command, out, new ByteArrayOutputStream(), StandardCharsets.UTF_8);
        return out.toString(StandardCharsets.UTF_8);
    }

    @Test
    void aCorrectLoginRunsACommandOnThePlcOfThePrefix() throws Exception {
        start();
        try (ClientSession session = session("api", "right-password")) {
            session.auth().verify(WAIT);
            assertEquals("keller did show server\r\n", exec(session, "keller show server"));
            assertEquals("default did show server\r\n", exec(session, "show server"));
        }
    }

    @Test
    void theRealCommandsAnswerOnTheDefaultPlc() throws Exception {
        var mapper = tools.jackson.databind.json.JsonMapper.builder().build();
        var store = new SettingsStore(mapper, directory.toString());
        var registry = new AdapterRegistry(mapper, store, "", 100, "auto", 9600, 1000, 1000, 0, false);
        var commands = new CommandProcessor(registry, new ActivityLog(),
                new HealthMonitor(registry, store, mapper, new MarkerInventory(store)), new MacroStore(store, mapper));
        SshConsole.Console real = SshConsole.over(commands, registry);
        assertEquals("default", real.defaultName());
        assertEquals(List.of("default"), real.plcs());
        assertFalse(real.exists("keller"));
        assertFalse(real.exists(null));
        assertTrue(real.exists("default"));
        start(real);
        try (ClientSession session = session("api", "right-password")) {
            session.auth().verify(WAIT);
            String help = exec(session, "help");
            assertTrue(help.contains("show") && help.contains("help"), help);
            assertEquals(help, exec(session, "default help"));
        }
    }

    @Test
    void aWrongPasswordIsRefused() throws Exception {
        start();
        try (ClientSession session = session("api", "wrong")) {
            assertFalse(authenticates(session));
        }
    }

    @Test
    void anAddressOutsideTheAccessListIsRefusedEvenWithTheRightPassword() throws Exception {
        start();
        addressAllowed = false;
        try (ClientSession session = session("api", "right-password")) {
            assertFalse(authenticates(session));
        }
    }

    @Test
    void afterTooManyFailuresEvenTheRightPasswordWaits() throws Exception {
        start();
        for (int attempt = 0; attempt < 6; attempt++) {
            try (ClientSession session = session("api", "wrong")) {
                assertFalse(authenticates(session));
            }
        }
        // the sixth attempt was already turned away without asking the accounts
        assertEquals(5, logins.size());
        try (ClientSession session = session("api", "right-password")) {
            assertFalse(authenticates(session));
        }
        assertEquals(5, logins.size());
    }

    @Test
    void theHostKeyIsCreatedOnceAndKept() throws Exception {
        start();
        PublicKey first;
        try (ClientSession session = session("api", "right-password")) {
            session.auth().verify(WAIT);
            first = session.getServerKey();
        }
        assertTrue(Files.size(directory.resolve("hostkey")) > 0);
        server.stop();
        start();
        try (ClientSession session = session("api", "right-password")) {
            session.auth().verify(WAIT);
            assertEquals(first, session.getServerKey());
        }
    }

    @Test
    void portForwardingIsRefused() throws Exception {
        start();
        try (ClientSession session = session("api", "right-password")) {
            session.auth().verify(WAIT);
            try (var tunnel = session.createLocalPortForwardingTracker(new SshdSocketAddress("127.0.0.1", 0),
                    new SshdSocketAddress("127.0.0.1", 9))) {
                int port = tunnel.getBoundAddress().getPort();
                assertNotEquals(-1, port);
                try (var socket = new java.net.Socket(InetAddress.getLoopbackAddress(), port)) {
                    socket.setSoTimeout(3000);
                    assertEquals(-1, socket.getInputStream().read());
                }
            } catch (java.io.IOException refused) {
                // the channel was refused: fine as well
            }
        }
    }

    @Test
    void aNinthLoggedInSessionIsClosed() throws Exception {
        start();
        List<ClientSession> open = new ArrayList<>();
        try {
            for (int count = 0; count < 8; count++) {
                ClientSession session = session("api", "right-password");
                session.auth().verify(WAIT);
                open.add(session);
            }
            for (ClientSession session : open) {
                assertFalse(session.isClosed());
            }
            ClientSession ninth = session("api", "right-password");
            open.add(ninth);
            try {
                ninth.auth().verify(WAIT);
            } catch (SshException closed) {
                // closed while it logged in: that is the limit working
            }
            long end = System.currentTimeMillis() + 5000;
            while (!ninth.isClosed() && System.currentTimeMillis() < end) {
                Thread.sleep(50);
            }
            assertTrue(ninth.isClosed(), "the ninth session stayed open");
            assertFalse(open.get(0).isClosed());
        } finally {
            for (ClientSession session : open) {
                session.close();
            }
        }
    }

    @Test
    void aConnectionLimitAlsoIncludesConnectionsBeforeLogin() {
        var connections = new java.util.HashSet<org.apache.sshd.common.session.Session>();
        var first = mock(org.apache.sshd.common.session.Session.class);
        var second = mock(org.apache.sshd.common.session.Session.class);
        assertTrue(SshConsole.admit(connections, first, 1));
        assertFalse(SshConsole.admit(connections, second, 1));
        SshConsole.release(connections, first);
        assertTrue(SshConsole.admit(connections, second, 1));
    }

    @Test
    void ipv6AddressesOfOneNetworkShareAKeyAndIpv4HasNone() throws Exception {
        String first = SshConsole.networkKey(InetAddress.getByName("2001:db8:1:2:aaaa::1"));
        String second = SshConsole.networkKey(InetAddress.getByName("2001:db8:1:2:bbbb::2"));
        String other = SshConsole.networkKey(InetAddress.getByName("2001:db8:1:3::1"));
        assertEquals(first, second);
        assertFalse(first.equals(other));
        assertEquals(null, SshConsole.networkKey(InetAddress.getByName("192.0.2.7")));
        assertEquals(null, SshConsole.networkKey(InetAddress.getByName("::ffff:192.0.2.7")));
    }

    @Test
    void aFullTableDropsAnEntryWithFewFailuresAndKeepsTheBlockedOnes() {
        server = new SshConsole(0, "127.0.0.1", directory.resolve("hostkey"), (user, password, peer) -> true, plcs);
        server.maxTracked = 2;
        for (int count = 0; count < 5; count++) {
            server.recordFailure("a");
        }
        server.recordFailure("b");
        server.recordFailure("c");
        assertTrue(server.blocked("a", 5), "a blocked address was forgotten");
        assertFalse(server.blocked("b", 1), "the entry with one failure should have made room");
        assertTrue(server.blocked("c", 1), "counting went on for the new address");
        // a flood of new addresses cannot push the blocked one out either
        for (int count = 0; count < 20; count++) {
            server.recordFailure("flood-" + count);
        }
        assertTrue(server.blocked("a", 5));
    }

    @Test
    void aClosedSessionFreesItsPlaceForTheNextLogin() throws Exception {
        start();
        List<ClientSession> open = new ArrayList<>();
        try {
            for (int count = 0; count < 8; count++) {
                ClientSession session = session("api", "right-password");
                session.auth().verify(WAIT);
                open.add(session);
            }
            open.get(0).close();
            // the server notices the closed connection a moment later
            ClientSession next = null;
            long end = System.currentTimeMillis() + 5000;
            while (System.currentTimeMillis() < end) {
                next = session("api", "right-password");
                open.add(next);
                if (authenticates(next)) {
                    Thread.sleep(300);
                    if (!next.isClosed()) {
                        break;
                    }
                }
                Thread.sleep(100);
            }
            assertTrue(next != null && !next.isClosed(), "the freed place was not given to the next login");
        } finally {
            for (ClientSession session : open) {
                session.close();
            }
        }
    }

    @Test
    void aPortThatIsInUseLeavesTheServerOffInsteadOfFailing() throws Exception {
        try (ServerSocket taken = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            server = new SshConsole(taken.getLocalPort(), "127.0.0.1", directory.resolve("hostkey"),
                    (user, password, peer) -> true, plcs);
            server.start();
            assertEquals(0, server.boundPort());
        }
    }

    @Test
    void aServerWithoutAPortIsOff() {
        server = new SshConsole(0, "127.0.0.1", directory.resolve("hostkey"), (user, password, peer) -> true, plcs);
        server.start();
        assertEquals(0, server.boundPort());
        assertFalse(Files.exists(directory.resolve("hostkey")));
    }
}
