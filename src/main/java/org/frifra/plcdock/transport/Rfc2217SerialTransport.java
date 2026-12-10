package org.frifra.plcdock.transport;

import java.io.ByteArrayOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.Objects;

/** Telnet COM Port Option client for an adapter explicitly configured for RFC 2217. */
public final class Rfc2217SerialTransport implements SerialTransport {
    private static final int IAC = 255;
    private static final int WILL = 251;
    private static final int WONT = 252;
    private static final int DO = 253;
    private static final int DONT = 254;
    private static final int SB = 250;
    private static final int SE = 240;
    private static final int BINARY = 0;
    private static final int COM_PORT = 44;
    private static final int SIGNATURE_REPLY = 100;
    private static final int MAX_CONTROL_BYTES = 512;

    private final SerialTransport wire;
    private final byte[] octet = new byte[1];
    private final ArrayDeque<Byte> earlyData = new ArrayDeque<>();
    private boolean binaryReceive;
    private boolean binarySend;
    private boolean comPortSend;
    private boolean comPortReceive;
    private int expectedReply;
    private byte[] reply;
    private volatile String peerSignature = "";
    private final boolean askSignature;

    public Rfc2217SerialTransport(SerialTransport wire, int baudRate) throws IOException {
        this(wire, baudRate, false);
    }

    /**
     * Like the plain constructor, and asks for the server signature (RFC 2217 SIGNATURE without data, a read-only query)
     * when {@code askSignature} is set. The request is not awaited: servers that do not know it answer nothing.
     */
    public Rfc2217SerialTransport(SerialTransport wire, int baudRate, boolean askSignature) throws IOException {
        this.askSignature = askSignature;
        this.wire = Objects.requireNonNull(wire, "wire");
        if (baudRate <= 0) {
            throw new IllegalArgumentException("RFC 2217 requires a positive baud rate");
        }

        send(IAC, WILL, BINARY, IAC, DO, BINARY, IAC, WILL, COM_PORT);
        for (int i = 0; !comPortSend || !binaryReceive || !binarySend; i++) {
            if (i == MAX_CONTROL_BYTES) {
                throw new IOException("RFC 2217 negotiation exceeded its byte limit");
            }
            retainData(readToken());
        }
        setOption(1, ByteBuffer.allocate(Integer.BYTES).putInt(baudRate).array());
        setOption(2, new byte[] {8});
        setOption(3, new byte[] {1});
        setOption(4, new byte[] {1});
        setOption(5, new byte[] {1});  // No flow control.
        setOption(5, new byte[] {11}); // RTS on.
        setOption(5, new byte[] {9});  // DTR off.
        if (askSignature) {
            byte[] request = {(byte) IAC, (byte) SB, COM_PORT, 0, (byte) IAC, (byte) SE};
            wire.write(request, 0, request.length);
        }
    }

    /** What the server answered to the signature query (a PlcDock gives its chain), or an empty text. */
    public String peerSignature() {
        return peerSignature;
    }

    private void setOption(int command, byte[] value) throws IOException {
        expectedReply = 100 + command;
        reply = null;
        var frame = new ByteArrayOutputStream();
        frame.writeBytes(new byte[] {(byte) IAC, (byte) SB, COM_PORT, (byte) command});
        appendEscaped(frame, value, 0, value.length);
        frame.writeBytes(new byte[] {(byte) IAC, (byte) SE});
        byte[] request = frame.toByteArray();
        wire.write(request, 0, request.length);

        for (int i = 0; reply == null; i++) {
            if (i == MAX_CONTROL_BYTES) {
                throw new IOException("RFC 2217 did not acknowledge option " + command);
            }
            retainData(readToken());
        }
        expectedReply = 0;
        if (!Arrays.equals(reply, value)) {
            throw new IOException("RFC 2217 option " + command + " returned "
                    + HexFormat.of().formatHex(reply) + ", expected " + HexFormat.of().formatHex(value));
        }
    }

    private void retainData(int value) throws IOException {
        if (value >= 0) {
            if (earlyData.size() == MAX_CONTROL_BYTES) {
                throw new IOException("Too much serial data before RFC 2217 initialization completed");
            }
            earlyData.add((byte) value);
        }
    }

    @Override
    public int read(byte[] buffer, int offset, int length) throws IOException {
        Objects.checkFromIndexSize(offset, length, buffer.length);
        if (length == 0) {
            return 0;
        }
        if (!earlyData.isEmpty()) {
            int count = Math.min(length, earlyData.size());
            for (int i = 0; i < count; i++) {
                buffer[offset + i] = earlyData.removeFirst();
            }
            return count;
        }

        for (int i = 0; i < MAX_CONTROL_BYTES; i++) {
            int value = readToken();
            if (value >= 0) {
                buffer[offset] = (byte) value;
                return 1;
            }
        }
        throw new IOException("RFC 2217 peer sent too many control messages without serial data");
    }

    private int readToken() throws IOException {
        int value = readOctet();
        if (value != IAC) {
            return value;
        }
        int command = readOctet();
        switch (command) {
            case IAC -> { return IAC; }
            case WILL, WONT, DO, DONT -> negotiate(command, readOctet());
            case SB -> readSubnegotiation(readOctet());
            default -> { } // Other single-byte Telnet commands do not carry serial data.
        }
        return -1;
    }

    private void negotiate(int command, int option) throws IOException {
        if (option == BINARY) {
            switch (command) {
                case WILL -> binaryReceive = true;
                case DO -> binarySend = true;
                default -> throw new IOException("Telnet peer refused binary transfer");
            }
        } else if (option == COM_PORT) {
            switch (command) {
                case WILL -> {
                    if (!comPortReceive) {
                        send(IAC, DO, COM_PORT);
                        comPortReceive = true;
                    }
                }
                case DO -> comPortSend = true;
                case DONT -> throw new IOException("Telnet peer refused RFC 2217 COM Port Option");
                case WONT -> comPortReceive = false;
                default -> { }
            }
        } else if (command == WILL) {
            send(IAC, DONT, option);
        } else if (command == DO) {
            send(IAC, WONT, option);
        }
    }

    private void readSubnegotiation(int option) throws IOException {
        var payload = new ByteArrayOutputStream();
        while (payload.size() < MAX_CONTROL_BYTES) {
            int value = readOctet();
            if (value == IAC) {
                int next = readOctet();
                if (next == SE) {
                    byte[] data = payload.toByteArray();
                    if (option == COM_PORT && data.length > 0 && Byte.toUnsignedInt(data[0]) == expectedReply
                            && expectedReply != 0) {
                        reply = Arrays.copyOfRange(data, 1, data.length);
                    } else if (option == COM_PORT && data.length > 1 && Byte.toUnsignedInt(data[0]) == SIGNATURE_REPLY) {
                        String text = new String(data, 1, data.length - 1, java.nio.charset.StandardCharsets.US_ASCII).strip();
                        peerSignature = text;
                    }
                    return;
                }
                if (next != IAC) {
                    throw new IOException("Invalid RFC 2217 subnegotiation");
                }
            }
            payload.write(value);
        }
        throw new IOException("RFC 2217 subnegotiation exceeded its byte limit");
    }

    private int readOctet() throws IOException {
        int received = wire.read(octet, 0, 1);
        if (received < 0) {
            throw new EOFException("RFC 2217 peer closed the connection");
        }
        if (received == 0) {
            throw new IOException("RFC 2217 read made no progress");
        }
        return Byte.toUnsignedInt(octet[0]);
    }

    /** Reads and drops the serial data that is waiting; control messages (the signature reply, notifications) are still handled. */
    @Override
    public int available() throws IOException {
        return earlyData.size() + wire.available();
    }

    @Override
    public int discardPending() throws IOException {
        int discarded = earlyData.size();
        earlyData.clear();
        try {
            while (wire.available() > 0) {
                if (readToken() >= 0) {
                    discarded++;
                }
            }
        } catch (java.net.SocketTimeoutException partialMessage) {
            // the rest of a control message has not arrived yet: it is handled by the next read
        }
        return discarded;
    }

    @Override
    public void write(byte[] buffer, int offset, int length) throws IOException {
        Objects.checkFromIndexSize(offset, length, buffer.length);
        var escaped = new ByteArrayOutputStream(length);
        appendEscaped(escaped, buffer, offset, length);
        byte[] bytes = escaped.toByteArray();
        wire.write(bytes, 0, bytes.length);
    }

    private static void appendEscaped(ByteArrayOutputStream out, byte[] bytes, int offset, int length) {
        for (int i = offset; i < offset + length; i++) {
            int value = Byte.toUnsignedInt(bytes[i]);
            out.write(value);
            if (value == IAC) {
                out.write(IAC);
            }
        }
    }

    private void send(int... values) throws IOException {
        byte[] data = new byte[values.length];
        for (int i = 0; i < values.length; i++) {
            data[i] = (byte) values[i];
        }
        wire.write(data, 0, data.length);
    }

    @Override
    public void close() throws IOException {
        wire.close();
    }
}
