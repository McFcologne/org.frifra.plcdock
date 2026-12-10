package org.frifra.plcdock.server;

import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import org.apache.sshd.common.config.keys.KeyUtils;
import org.apache.sshd.common.session.Session;
import org.apache.sshd.common.session.SessionListener;
import org.apache.sshd.core.CoreModuleProperties;
import org.apache.sshd.server.SshServer;
import org.apache.sshd.server.auth.password.UserAuthPasswordFactory;
import org.apache.sshd.server.forward.RejectAllForwardingFilter;
import org.apache.sshd.server.keyprovider.SimpleGeneratorHostKeyProvider;
import org.apache.sshd.server.session.ServerSession;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Duration;
import java.util.Comparator;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The command line over SSH: the same commands as the web console, for all PLCs. It is off unless
 * {@code plcdock.ssh-port} is set, listens on {@code plcdock.ssh-address} (default: this computer only) and accepts the
 * accounts of the API access (the administrator and the separate API account) with a password, from the addresses the
 * access list allows. {@code ssh host} opens a shell; {@code ssh host keller show server} runs one command and
 * returns its result. Port forwarding, file transfer and public-key login do not exist.
 */
@Component
final class SshConsole {
    private static final Logger LOG = LoggerFactory.getLogger(SshConsole.class);
    private static final int MAX_SESSIONS = 8;
    private static final int MAX_CONNECTIONS = 16;
    private static final int MAX_FAILURES = 5;
    private static final int MAX_NETWORK_FAILURES = 50;
    private static final int MAX_TRACKED = 10_000;
    private static final long FAILURE_WINDOW_MS = Duration.ofMinutes(10).toMillis();

    /** Decides a login: the name and password, from the given address. */
    interface Login {
        boolean accepts(String user, String password, InetAddress peer);
    }

    /** The PLCs and their commands, as the shell needs them. */
    interface Console {
        /** Runs a line on the PLC of this folder name; null is the default PLC. */
        String run(String plc, String line);

        boolean exists(String plc);

        /** The name of the default PLC for the prompt. */
        String defaultName();

        /** The names that can be put in front of a command. */
        List<String> plcs();
    }

    private final int port;
    private final String address;
    private final Path hostKey;
    private final Login login;
    private final Console console;
    /** The logged-in sessions. Guarded by itself. */
    private final Set<Session> sessions = new HashSet<>();
    /** All accepted connections, including those still at login. Guarded by itself. */
    private final Set<Session> connections = new HashSet<>();
    private final Map<String, long[]> failures = new ConcurrentHashMap<>();
    /** The size of the table of failed logins; a field only so that a test can make it small. */
    int maxTracked = MAX_TRACKED;
    private SshServer server;

    @Autowired
    SshConsole(@Value("${plcdock.ssh-port:0}") int port, @Value("${plcdock.ssh-address:127.0.0.1}") String address,
               SettingsStore settings, AccessControl access, CommandProcessor commands, AdapterRegistry registry) {
        this(port, address, settings.directory().resolve("plcdock-ssh-hostkey"),
                (user, password, peer) -> access.ipAllowed(peer) && access.authenticate(user, password),
                over(commands, registry));
    }

    /** The commands of the web console, for the PLCs of the registry. A null name is the default PLC. */
    static Console over(CommandProcessor commands, AdapterRegistry registry) {
        return new Console() {
            @Override
            public String run(String plc, String line) {
                return commands.execute(registry.find(AdapterRegistry.DEFAULT.equals(plc) ? null : plc), line);
            }

            @Override
            public boolean exists(String plc) {
                return plc != null && (AdapterRegistry.DEFAULT.equals(plc) || registry.find(plc) != null);
            }

            @Override
            public String defaultName() {
                String folder = registry.find(null).folderName();
                return folder == null || folder.isEmpty() ? AdapterRegistry.DEFAULT : folder;
            }

            @Override
            public List<String> plcs() {
                return registry.list().stream()
                        .map(info -> info.name().equals(AdapterRegistry.DEFAULT) ? defaultName() : info.name())
                        .sorted().toList();
            }
        };
    }

    SshConsole(int port, String address, Path hostKey, Login login, Console console) {
        this.port = port;
        this.address = address;
        this.hostKey = hostKey;
        this.login = login;
        this.console = console;
    }

    @PostConstruct
    void start() {
        if (port == 0) {
            return;
        }
        try {
            server = build();
            server.start();
            LOG.info("SSH console on {}:{}", address, server.getPort());
        } catch (IOException | RuntimeException failure) {
            // the gateway keeps running without it
            LOG.error("SSH console not started: {}", failure.getMessage());
            server = null;
        }
    }

    /** The port in use (for a port that was chosen by the system), or 0 while the server is off. */
    int boundPort() {
        return server == null ? 0 : server.getPort();
    }

    private SshServer build() throws IOException {
        SshServer sshd = SshServer.setUpDefaultServer();
        sshd.setHost(address);
        sshd.setPort(port);
        SimpleGeneratorHostKeyProvider keys = new SimpleGeneratorHostKeyProvider(hostKey);
        keys.setAlgorithm(KeyUtils.EC_ALGORITHM);
        keys.setKeySize(256);
        sshd.setKeyPairProvider(keys);
        sshd.setUserAuthFactories(List.of(UserAuthPasswordFactory.INSTANCE));
        sshd.setPasswordAuthenticator(this::authenticate);
        sshd.setForwardingFilter(RejectAllForwardingFilter.INSTANCE);
        sshd.setShellFactory(channel -> new SshShell(console, source(channel.getSession()), null));
        sshd.setCommandFactory((channel, command) -> new SshShell(console, source(channel.getSession()), command));
        CoreModuleProperties.IDLE_TIMEOUT.set(sshd, Duration.ofMinutes(10));
        CoreModuleProperties.AUTH_TIMEOUT.set(sshd, Duration.ofSeconds(10));
        CoreModuleProperties.MAX_AUTH_REQUESTS.set(sshd, 3);
        sshd.addSessionListener(new SessionListener() {
            @Override
            public void sessionCreated(Session session) {
                if (!admit(connections, session, MAX_CONNECTIONS)) {
                    LOG.warn("SSH connection from {} closed: more than {} open connections", peerOf(session), MAX_CONNECTIONS);
                    session.close(false);
                }
            }

            @Override
            public void sessionEvent(Session session, Event event) {
                if (event == Event.Authenticated && !admit(sessions, session, MAX_SESSIONS)) {
                    LOG.warn("SSH session from {} closed: more than {} sessions", peerOf(session), MAX_SESSIONS);
                    session.close(false);
                }
            }

            @Override
            public void sessionClosed(Session session) {
                release(connections, session);
                release(sessions, session);
            }
        });
        // the key is created with the first start and must stay with this installation
        Files.createDirectories(hostKey.toAbsolutePath().getParent());
        keys.loadKeys(null);
        try {
            Files.setPosixFilePermissions(hostKey, PosixFilePermissions.fromString("rw-------"));
        } catch (IOException | UnsupportedOperationException ignored) {
            // no POSIX permissions on this file system
        }
        return sshd;
    }

    /** Who a command comes from, as shown in the log and the history: the address and the account. */
    private static String source(ServerSession session) {
        String peer = session.getClientAddress() instanceof InetSocketAddress socket && socket.getAddress() != null
                ? socket.getAddress().getHostAddress() : "unknown";
        return peer + " (ssh " + printable(session.getUsername()) + ")";
    }

    private boolean authenticate(String user, String password, ServerSession session) {
        if (!(session.getClientAddress() instanceof InetSocketAddress socket) || socket.getAddress() == null) {
            return false;
        }
        String peer = socket.getAddress().getHostAddress();
        String network = networkKey(socket.getAddress());
        String name = printable(user);
        if (blocked(peer, MAX_FAILURES) || network != null && blocked(network, MAX_NETWORK_FAILURES)) {
            LOG.warn("SSH login of '{}' from {} refused: too many failed attempts", name, peer);
            return false;
        }
        if (login.accepts(user, password, socket.getAddress())) {
            failures.remove(peer);
            LOG.info("SSH login of '{}' from {}", name, peer);
            return true;
        }
        recordFailure(peer);
        if (network != null) {
            recordFailure(network);
        }
        LOG.warn("SSH login of '{}' from {} failed", name, peer);
        return false;
    }

    /**
     * The network a failed login is also counted for: the /64 of an IPv6 address, which one client controls and can
     * change at will. The limit for the network is higher than that for one address, so one computer cannot lock
     * out the others of its network. IPv4 has no network key.
     */
    static String networkKey(InetAddress address) {
        byte[] raw = address.getAddress();
        if (address instanceof Inet6Address && raw.length == 16) {
            return HexFormat.of().formatHex(raw, 0, 8) + "::/64";
        }
        return null;
    }

    boolean blocked(String key, int limit) {
        long[] entry = failures.get(key);
        return entry != null && entry[0] >= limit && System.currentTimeMillis() - entry[1] < FAILURE_WINDOW_MS;
    }

    /**
     * Counts a failed login. When the table is full, an entry that is not yet near its limit is dropped to make room
     * (the one with the fewest failures, then the oldest), so addresses that have been blocked stay blocked and
     * counting never stops.
     */
    synchronized void recordFailure(String key) {
        long now = System.currentTimeMillis();
        if (failures.size() > 1000) {
            failures.values().removeIf(entry -> now - entry[1] >= FAILURE_WINDOW_MS);
        }
        if (failures.size() >= maxTracked && !failures.containsKey(key)) {
            failures.entrySet().stream()
                    .min(Comparator.<Map.Entry<String, long[]>>comparingLong(entry -> entry.getValue()[0])
                            .thenComparingLong(entry -> entry.getValue()[1]))
                    .ifPresent(entry -> failures.remove(entry.getKey()));
        }
        failures.compute(key, (name, entry) -> {
            if (entry == null || now - entry[1] >= FAILURE_WINDOW_MS) {
                return new long[] {1, now};
            }
            return new long[] {entry[0] + 1, now};
        });
    }

    /** Adds the session when there is room; the check and the insertion are one step. */
    static boolean admit(Set<Session> set, Session session, int limit) {
        synchronized (set) {
            if (set.size() >= limit) {
                return false;
            }
            set.add(session);
            return true;
        }
    }

    static void release(Set<Session> set, Session session) {
        synchronized (set) {
            set.remove(session);
        }
    }

    private static String peerOf(Session session) {
        return session.getIoSession().getRemoteAddress() instanceof InetSocketAddress socket && socket.getAddress() != null
                ? socket.getAddress().getHostAddress() : "unknown";
    }

    /** A name for the log: no control characters, not too long. */
    private static String printable(String text) {
        if (text == null) {
            return "";
        }
        String clean = text.replaceAll("[^\\x20-\\x7e]", "?");
        return clean.length() > 64 ? clean.substring(0, 64) : clean;
    }

    @PreDestroy
    void stop() {
        if (server != null) {
            try {
                server.stop(true);
            } catch (IOException failure) {
                LOG.debug("SSH console did not stop cleanly", failure);
            }
            server = null;
        }
    }
}
