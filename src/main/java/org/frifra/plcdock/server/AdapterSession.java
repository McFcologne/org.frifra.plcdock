package org.frifra.plcdock.server;

import org.frifra.plcdock.protocol.EasyProtocol;
import org.frifra.plcdock.transport.Rfc2217SerialTransport;
import org.frifra.plcdock.transport.TcpSerialTransport;
import java.io.IOException;
import java.time.Instant;
import java.util.List;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.concurrent.TimeUnit;

/** One serial adapter (one COM port) that is reachable below its own virtual folder. */
final class AdapterSession {
    private volatile String name;
    private volatile int comPort;
    private volatile String host;
    private volatile int port;
    private volatile String transportMode;
    private volatile int baudRate;
    private final int connectTimeout;
    private final boolean tracing;
    private final Deque<String> wireLog = new ArrayDeque<>();
    private volatile int readTimeout;
    private volatile int idleTimeoutSeconds;
    private volatile long lastActivityNanos;
    private volatile TcpSerialTransport transport;
    private EasyProtocol protocol;
    private boolean initialized;
    private static final long INIT_RETRY_PAUSE_MS = 700;
    /** Number of external clients that share the adapter through the capture endpoint; . */
    private volatile int sharedClients;
    private final List<String> sharedWho = new java.util.concurrent.CopyOnWriteArrayList<>();
    /** Set in mock mode: connections go to a simulated controller in this process and never leave it. */
    static volatile MockBackend mockBackend;
    /** Mode "auto": prefer the last transport that received an EASY identification reply. */
    private boolean preferRaw;
    private volatile String lastError = "0";
    /** Optional extra folder of the default adapter; other adapters use their name. */
    private volatile String folder = "";
    /** Kind of PLC connection (see AdapterRegistry.TYPE_EASY_SERIAL). */
    private volatile String type = AdapterRegistry.TYPE_EASY_SERIAL;
    /** A runtime entry for a simulated controller of the capture endpoint: never saved, shown as "Mock". */
    private volatile boolean mock;

    /*
     * The read methods below (info, status, summary, name, endpoint, folderName, sharedWith) take no lock: relay and the
     * other exchanges hold the session lock for the whole conversation with the PLC, and the instance listing of the
     * setup page must not wait for it. The fields they read are volatile.
     */
    /** Snapshot of an adapter for the setup page and the instance listing. */
    record Info(String name, int com, String host, int port, String mode, int baudRate,
                int idleTimeoutSeconds, int waitingTimeMs, boolean connected, String status, String folder, String lastError, String type,
                boolean mock) {}

    AdapterSession(String name, int comPort, String host, int port, String transportMode, int baudRate,
                   int connectTimeout, int readTimeout, int idleTimeoutSeconds, boolean tracing) {
        this.name = name;
        this.host = host.trim();
        if (comPort < 0 || port < 1 || port > 65535 || baudRate < 0 || connectTimeout <= 0
                || readTimeout <= 0 || idleTimeoutSeconds < 0) {
            throw new IllegalArgumentException("Invalid PlcDock adapter settings");
        }
        this.comPort = comPort;
        this.port = port;
        this.transportMode = validateMode(transportMode);
        this.baudRate = baudRate;
        this.connectTimeout = connectTimeout;
        this.readTimeout = readTimeout;
        this.idleTimeoutSeconds = idleTimeoutSeconds;
        this.tracing = tracing;
    }

    synchronized void configure(String address, int socketPort, String mode) throws IOException {
        String selectedMode = mode == null ? transportMode : validateMode(mode);
        if (!address.matches("[0-9]{1,3}(\\.[0-9]{1,3}){3}") || socketPort < 1 || socketPort > 65535) {
            throw new IllegalArgumentException("Enter an IPv4 address and a port between 1 and 65535");
        }
        for (String octet : address.split("\\.")) {
            if (Integer.parseInt(octet) > 255) {
                throw new IllegalArgumentException("Enter a valid IPv4 address");
            }
        }
        if (!host.equals(address) || port != socketPort || !transportMode.equals(selectedMode)) {
            close();
            preferRaw = false;
            host = address;
            port = socketPort;
            transportMode = selectedMode;
            lastError = "0";
            trace("Adapter configured: " + endpoint() + " (" + transportMode + ")");
        }
    }

    /** Applies all setup fields at once; the connection is dropped when something relevant changed. */
    synchronized void update(int com, String address, int socketPort, String mode, int baud,
                             int idleSeconds, int waitingMillis) throws IOException {
        if (com < 0 || baud < 0 || idleSeconds < 0 || waitingMillis <= 0) {
            throw new IllegalArgumentException("COM port, baud rate, idle timeout and waiting time must not be negative");
        }
        configure(address, socketPort, mode);
        if (baud != baudRate) {
            close();
            baudRate = baud;
        }
        comPort = com;
        setWaitingTime(waitingMillis);
        setIdleTimeoutSeconds(idleSeconds);
    }

    /** Connects if needed and lets the PLC identify itself again; changes nothing on the PLC. */
    synchronized void healthCheck() throws IOException {
        exchange(session -> session.identify());
    }

    synchronized void setType(String value) {
        type = value;
    }

    synchronized void setMock(boolean value) {
        mock = value;
    }

    String folderName() {
        return name.equals(AdapterRegistry.DEFAULT) ? folder : name;
    }

    synchronized void setFolder(String value) {
        folder = value;
    }

    /** What the adapter reported to the signature query (a PlcDock gives its chain), the last known one, or an empty text. */
    String peerSignature() {
        Rfc2217SerialTransport serial = rfcTransport;
        String live = serial == null ? "" : serial.peerSignature();
        if (!live.isEmpty()) {
            peerSignature = live;
        }
        return peerSignature;
    }

    /** Negotiates with the adapter (RFC 2217 only) so that it can report its signature; failures are not errors here. */
    synchronized String detectCascade() {
        if (transportMode.equals("raw") || mock || mockBackend != null) {
            return "";
        }
        try {
            if (!initialized) {
                exchange(EasyProtocol::identify);
            }
        } catch (IOException | RuntimeException ignored) {
            // The connection test itself succeeded; the signature may still have arrived.
        }
        return peerSignature();
    }

    Info info() {
        return new Info(name, comPort, host, port, transportMode, baudRate, idleTimeoutSeconds, readTimeout,
                transport != null, status(), folderName(), lastError, type, mock);
    }

    /** The external clients that share this adapter right now (their addresses). */
    List<String> sharedWith() {
        return List.copyOf(sharedWho);
    }

    /** One line for {@code show connections}, for example "/keller/ COM1 Connected 10.0.0.5:100". */
    String summary() {
        String folder = folderName().isEmpty() ? "/" : "/" + folderName() + "/";
        return folder + (comPort > 0 ? " COM" + comPort : "") + " " + status();
    }

    String name() {
        return name;
    }

    synchronized void rename(String newName) {
        name = newName;
    }

    private static String validateMode(String mode) {
        if (!mode.equals("auto") && !mode.equals("raw") && !mode.equals("rfc2217")) {
            throw new IllegalArgumentException("Select auto, raw or rfc2217");
        }
        return mode;
    }

    String status() {
        if (host.isEmpty()) {
            return "Adapter not configured";
        }
        if (sharedClients > 0) {
            return "Shared with an external client " + String.join(", ", sharedWho) + " " + endpoint();
        }
        if (transport == null) {
            return "Disconnected " + endpoint();
        }
        String peer = peerSignature();
        return "Connected " + endpoint() + (peer.isEmpty() ? "" : " (" + peer + ")");
    }

    /** A shared session: PlcDock keeps the adapter, an external client is relayed through {@link #relay} in turn with PlcDock's own requests. */
    synchronized void beginShared() {
        beginShared("");
    }

    synchronized void beginShared(String who) {
        sharedClients++;
        sharedWho.add(who);
        trace("Shared capture session started");
    }

    synchronized void endShared() {
        endShared("");
    }

    synchronized void endShared(String who) {
        sharedClients = Math.max(0, sharedClients - 1);
        sharedWho.remove(who);
        trace("Shared capture session ended");
    }

    /** Forwards the request frame of the external client {@code who} in turn with PlcDock's own requests (null: no answer). */
    synchronized byte[] relay(byte[] frame, String who) throws IOException {
        byte[] answer = exchange(session -> session.relay(frame, who));
        observeForeignDisplay(frame, answer);
        return answer;
    }

    /** Display state of the external client per NET-ID: when it last used the display, the frames of the current read, the last image. */
    private static final long FOREIGN_DISPLAY_MILLIS = 5000;
    private final long[] foreignDisplayAt = new long[9];
    private final byte[][] foreignDisplayFirst = new byte[9][];
    private final java.util.List<byte[]>[] foreignDisplayMore = newFrameLists();
    private final EasyProtocol.DisplayImage[] foreignDisplayImage = new EasyProtocol.DisplayImage[9];

    @SuppressWarnings("unchecked")
    private static java.util.List<byte[]>[] newFrameLists() {
        return new java.util.List[9];
    }

    /**
     * The vendor software opens a display once and then reads it over and over. The display session belongs to the NET-ID:
     * a close by PlcDock ends the session of the vendor software on that NET-ID (capture of 2026-12-01: it answers the next
     * read with status 1 and reconnects). So the frames of the external client are watched: while it uses a display, PlcDock
     * shows the image the external client read instead of opening the display itself.
     */
    private void observeForeignDisplay(byte[] request, byte[] answer) {
        if (request.length < 7 || answer == null || answer.length < 6) {
            return;
        }
        int net = displaySlot(request[2] & 0x0f);
        int mode = (request[2] & 0xff) >> 5;
        int command = request[4] & 0xff;
        if (net > 8 || (command != 0x0e && command != 0x0f)) {
            return;
        }
        if (command == 0x0f) {
            foreignDisplayAt[net] = 0;
            foreignDisplayFirst[net] = null;
            return;
        }
        foreignDisplayAt[net] = System.currentTimeMillis();
        if (answer[2] != 0) {
            foreignDisplayFirst[net] = null;
            return;
        }
        try {
            if (mode == 0) {
                foreignDisplayFirst[net] = answer;
                foreignDisplayMore[net] = new java.util.ArrayList<>();
            } else if (mode == 4 && foreignDisplayFirst[net] != null) {
                foreignDisplayMore[net].add(answer);
            } else {
                return;
            }
            if (answer[3] == 0 && foreignDisplayFirst[net] != null) {
                foreignDisplayImage[net] = EasyProtocol.parseDisplay(foreignDisplayFirst[net], foreignDisplayMore[net]);
                foreignDisplayFirst[net] = null;
            }
        } catch (IOException | RuntimeException unusable) {
            foreignDisplayFirst[net] = null;
        }
    }

    /**
     * The external client addresses the directly attached controller as NET-ID 0 while PlcDock uses its real NET-ID 1: both
     * are the same display session, so NET-ID 0 is handled as NET-ID 1 (the controller on the adapter is NET-ID 1, as in
     * the capture of 2026-12-01).
     */
    private static int displaySlot(int netId) {
        return netId == 0 ? 1 : netId;
    }

    private boolean foreignDisplayInUse(int netId) {
        return netId >= 0 && netId <= 8
                && System.currentTimeMillis() - foreignDisplayAt[displaySlot(netId)] < FOREIGN_DISPLAY_MILLIS;
    }

    /** Mock mode: an adapter without an address shows as "mock" instead of not set up. */
    synchronized void useMockHost() {
        if (host.isEmpty()) {
            host = "mock";
        }
    }

    String endpoint() {
        return host + ":" + port;
    }

    synchronized int baudRate() {
        if (baudRate == 0) {
            throw new IllegalArgumentException("Configure the baud rate set on the adapter");
        }
        return baudRate;
    }

    synchronized int waitingTime() {
        return readTimeout;
    }

    synchronized int setWaitingTime(int millis) throws IOException {
        if (millis <= 0) {
            throw new IllegalArgumentException("Waiting time must be positive");
        }
        if (transport != null) {
            transport.setReadTimeout(millis);
        }
        readTimeout = millis;
        return millis;
    }

    synchronized int idleTimeoutSeconds() {
        return idleTimeoutSeconds;
    }

    synchronized void setIdleTimeoutSeconds(int seconds) {
        if (seconds < 0) {
            throw new IllegalArgumentException("Idle timeout must be zero or a positive number of seconds");
        }
        idleTimeoutSeconds = seconds;
        closeIfIdle();
    }

    /** Closes the connection after the idle time. The check takes no lock: a running exchange holds it, and that session is not idle. */
    void closeIfIdle() {
        if (transport != null && idleTimeoutSeconds > 0
                && System.nanoTime() - lastActivityNanos >= TimeUnit.SECONDS.toNanos(idleTimeoutSeconds)) {
            closeIfIdleLocked();
        }
    }

    private synchronized void closeIfIdleLocked() {
        if (transport != null && idleTimeoutSeconds > 0
                && System.nanoTime() - lastActivityNanos >= TimeUnit.SECONDS.toNanos(idleTimeoutSeconds)) {
            trace("TCP idle timeout after " + idleTimeoutSeconds + " seconds");
            try {
                close();
            } catch (IOException failure) {
                trace("TCP close failed: " + failure.getMessage());
            }
        }
    }

    synchronized String wireLog() {
        if (!tracing) {
            return "Wire trace is disabled";
        }
        return wireLog.isEmpty() ? "No TCP activity recorded" : String.join("\n", wireLog);
    }

    /** Receives the wire bytes of PlcDock's own traffic: PLC name, direction ('>' to the adapter, '<' from it) and data. */
    interface WireTap {
        void accept(String plc, char direction, byte[] data);
    }

    /** Set by the developer mode; null when it is off. */
    static volatile WireTap wireTap;

    /** Called by the transport for every TX or RX chunk, as hex text. */
    private void wire(String message) {
        WireTap tap = wireTap;
        if (tap != null && message.length() > 3 && (message.startsWith("TX ") || message.startsWith("RX "))) {
            try {
                tap.accept(name, message.charAt(0) == 'T' ? '>' : '<', java.util.HexFormat.ofDelimiter(" ").parseHex(message.substring(3)));
            } catch (RuntimeException ignored) {
                // a tap must never disturb the connection
            }
        }
        if (tracing) {
            trace(message);
        }
    }

    private volatile String peerSignature = "";
    private volatile Rfc2217SerialTransport rfcTransport;

    private void trace(String message) {
        if (!tracing) {
            return;
        }
        if (wireLog.size() == 512) {
            wireLog.removeFirst();
        }
        String entry = Instant.now() + " " + message;
        wireLog.addLast(entry);
        System.getLogger("org.frifra.plcdock.wire").log(System.Logger.Level.INFO, entry);
    }

    synchronized String lastError() {
        return lastError;
    }

    synchronized void open(String requestedHost, int requestedPort, int requestedBaud) throws IOException {
        if (host.isEmpty()) {
            throw new IllegalArgumentException("Set plcdock.adapter-host and plcdock.adapter-port");
        }
        if (!host.equalsIgnoreCase(requestedHost) || port != requestedPort) {
            throw new IllegalArgumentException("Endpoint must match the configured adapter");
        }
        open(requestedBaud);
    }

    synchronized void open(int alias, int requestedBaud) throws IOException {
        if (comPort != 0 && alias != comPort) {
            throw new IllegalArgumentException("This folder is configured for COM" + comPort);
        }
        open(requestedBaud);
    }

    synchronized void open(int requestedBaud) throws IOException {
        if (requestedBaud < 0 || (requestedBaud != 0 && baudRate != 0 && requestedBaud != baudRate)) {
            throw new IllegalArgumentException("Baud rate must match the adapter configuration");
        }
        ensureConnected();
        lastActivityNanos = System.nanoTime();
    }

    synchronized EasyProtocol.Clock readClock(int netId) throws IOException {
        return exchange(session -> session.readClock(netId));
    }

    synchronized byte[] readMarkerBits(int netId) throws IOException {
        return exchange(session -> session.readMarkerBits(netId));
    }

    synchronized List<EasyProtocol.ObjectSample> scanObject(int netId, int object) throws IOException {
        return exchange(session -> session.scanObject(netId, object));
    }

    synchronized int readObjectValue(int netId, int object, int index) throws IOException {
        return exchange(session -> session.readObjectValue(netId, object, index));
    }

    /** Writes one byte value, padded with zeros up to the given length, and returns the value. */
    synchronized int writeObjectValue(int netId, int object, int index, int length, int value) throws IOException {
        if (length < 1 || length > 80 || value < 0 || value > 255) {
            throw new IllegalArgumentException("Length must be 1-80 and data 0-255");
        }
        byte[] data = new byte[length];
        data[0] = (byte) value;
        return exchange(session -> {
            session.writeObjectValue(netId, object, index, data);
            return value;
        });
    }

    synchronized void startProgram(int netId) throws IOException {
        exchange(session -> {
            session.startProgram(netId);
            return null;
        });
    }

    synchronized void stopProgram(int netId) throws IOException {
        exchange(session -> {
            session.stopProgram(netId);
            return null;
        });
    }

    synchronized void lockDevice(int netId) throws IOException {
        exchange(session -> {
            session.lockDevice(netId);
            return null;
        });
    }

    synchronized void unlockDevice(int netId, String password) throws IOException {
        exchange(session -> {
            session.unlockDevice(netId, password);
            return null;
        });
    }

    synchronized void pressKey(int netId, int code) throws IOException {
        exchange(session -> {
            // a display the external client keeps open is used as it is: opening and closing it would end its session
            boolean foreignDisplay = foreignDisplayInUse(netId);
            session.pressKey(netId, code, !foreignDisplay);
            return null;
        });
    }

    synchronized EasyProtocol.DeviceInfo readDeviceInfo(int netId) throws IOException {
        return exchange(session -> session.readDeviceInfo(netId));
    }

    synchronized EasyProtocol.DisplayImage readDisplay(int netId) throws IOException {
        if (foreignDisplayInUse(netId)) {
            EasyProtocol.DisplayImage seen = foreignDisplayImage[displaySlot(netId)];
            if (seen == null) {
                throw new IOException("The display of NET-ID " + netId + " is in use by the external client");
            }
            return seen;
        }
        return exchange(session -> session.readDisplay(netId));
    }

    synchronized void writeClock(int netId, int year, int month, int day, int hour, int minute) throws IOException {
        exchange(session -> {
            session.writeClock(netId, year, month, day, hour, minute);
            return null;
        });
    }

    synchronized EasyProtocol.YearSwitch readYearTimeSwitch(int netId, int index, int channel) throws IOException {
        return exchange(session -> session.readYearTimeSwitch(netId, index, channel));
    }

    synchronized void writeYearTimeSwitch(int netId, int index, int channel, EasyProtocol.YearSwitch value)
            throws IOException {
        exchange(session -> {
            session.writeYearTimeSwitch(netId, index, channel, value);
            return null;
        });
    }

    synchronized EasyProtocol.DaySwitch readDayTimeSwitch(int netId, int index, int channel) throws IOException {
        return exchange(session -> session.readDayTimeSwitch(netId, index, channel));
    }

    synchronized void writeDayTimeSwitch(int netId, int index, int channel, EasyProtocol.DaySwitch value)
            throws IOException {
        exchange(session -> {
            session.writeDayTimeSwitch(netId, index, channel, value);
            return null;
        });
    }

    synchronized int identify() throws IOException {
        return exchange(EasyProtocol::identify);
    }

    private <T> T exchange(Operation<T> operation) throws IOException {
        ensureConnected();
        try {
            if (!initialized) {
                initializeWithRetry();
            }
            T response = operation.run(protocol);
            lastError = "0";
            return response;
        } catch (EasyProtocol.EasyException rejection) {
            lastError = rejection.getMessage();
            trace("EASY rejected: " + lastError);
            if (!initialized) {
                try {
                    close();
                } catch (IOException closeFailure) {
                    rejection.addSuppressed(closeFailure);
                }
            }
            throw rejection;
        } catch (IOException failure) {
            lastError = failure.getMessage();
            trace("EASY failed: " + lastError);
            try {
                close();
            } catch (IOException closeFailure) {
                failure.addSuppressed(closeFailure);
            }
            throw new IOException("TCP connected to " + endpoint() + ", but EASY exchange failed: "
                    + failure.getMessage(), failure);
        } finally {
            lastActivityNanos = System.nanoTime();
        }
    }

    /**
     * A remote PlcDock or adapter often opens its COM port on the first request and answers that one
     * incompletely. Nothing has been sent for the caller yet, so one more attempt on a fresh socket is safe.
     */
    private void initializeWithRetry() throws IOException {
        try {
            initializeConnection();
        } catch (EasyProtocol.EasyException rejection) {
            throw rejection;
        } catch (IOException firstFailure) {
            trace("EASY initialization failed: " + firstFailure.getMessage() + " | retrying once");
            try {
                close();
                Thread.sleep(INIT_RETRY_PAUSE_MS);
                ensureConnected();
                initializeConnection();
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                firstFailure.addSuppressed(interrupted);
                throw firstFailure;
            } catch (IOException secondFailure) {
                secondFailure.addSuppressed(firstFailure);
                throw secondFailure;
            }
        }
    }

    private void initializeConnection() throws IOException {
        boolean automatic = transportMode.equals("auto");
        boolean raw = mockBackend != null || transportMode.equals("raw") || (automatic && preferRaw);
        try {
            initializeProtocol(raw);
        } catch (EasyProtocol.EasyException rejection) {
            throw rejection;
        } catch (IOException firstFailure) {
            if (!automatic) {
                throw firstFailure;
            }
            // Negotiate and identify on a clean socket before sending the caller's operation.
            String firstMode = raw ? "Raw TCP" : "RFC 2217";
            String alternateMode = raw ? "RFC 2217" : "Raw TCP";
            trace(firstMode + " failed: " + firstFailure.getMessage() + " | trying " + alternateMode);
            try {
                close();
                ensureConnected();
                initializeProtocol(!raw);
            } catch (EasyProtocol.EasyException rejection) {
                rejection.addSuppressed(firstFailure);
                throw rejection;
            } catch (IOException secondFailure) {
                secondFailure.addSuppressed(firstFailure);
                throw new IOException(firstMode + ": " + firstFailure.getMessage()
                        + " | " + alternateMode + ": " + secondFailure.getMessage(), secondFailure);
            }
        }
    }

    private void initializeProtocol(boolean raw) throws IOException {
        if (raw) {
            if (protocol == null) {
                protocol = new EasyProtocol(transport);
            }
        } else {
            trace("RFC 2217 negotiation");
            try {
                Rfc2217SerialTransport serial = new Rfc2217SerialTransport(transport, baudRate(), true);
                rfcTransport = serial;
                protocol = new EasyProtocol(serial);
                trace("RFC 2217 serial settings confirmed");
            } catch (IOException failure) {
                throw new IOException("RFC 2217 initialization failed: " + failure.getMessage(), failure);
            }
        }

        trace("EASY initialization");
        transport.setReadTimeout(Math.min(readTimeout, 500));
        try {
            protocol.identify();
        } finally {
            transport.setReadTimeout(readTimeout);
        }
        preferRaw = raw;
        initialized = true;
        trace("EASY identified over " + (raw ? "Raw TCP" : "RFC 2217"));
        if (!peerSignature().isEmpty()) {
            trace("The adapter reports itself as " + peerSignature());
        }
    }

    private void ensureConnected() throws IOException {
        MockBackend mock = mockBackend;
        if (host.isEmpty() && mock == null) {
            throw new IllegalArgumentException("Set plcdock.adapter-host and plcdock.adapter-port");
        }
        closeIfIdle();
        if (transport == null) {
            try {
                trace("TCP connecting to " + endpoint());
                transport = mock != null
                        ? new TcpSerialTransport("127.0.0.1", mock.portFor(this), connectTimeout, readTimeout, this::wire)
                        : new TcpSerialTransport(host, port, connectTimeout, readTimeout, this::wire);
                trace("TCP connected to " + endpoint());
                protocol = mock != null || transportMode.equals("raw") || (transportMode.equals("auto") && preferRaw) ? new EasyProtocol(transport) : null;
                initialized = false;
                lastActivityNanos = System.nanoTime();
                lastError = "0";
            } catch (IOException failure) {
                lastError = failure.getMessage();
                trace("TCP failed: " + lastError);
                throw new IOException("TCP connection to " + endpoint() + " failed: " + failure.getMessage(),
                        failure);
            }
        }
    }

    synchronized void close() throws IOException {
        if (transport != null) {
            TcpSerialTransport connection = transport;
            transport = null;
            protocol = null;
            connection.close();
            trace("TCP closed");
        }
    }

    @FunctionalInterface
    private interface Operation<T> {
        T run(EasyProtocol protocol) throws IOException;
    }
}
