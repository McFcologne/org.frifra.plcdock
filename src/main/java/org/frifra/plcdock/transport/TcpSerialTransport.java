package org.frifra.plcdock.transport;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.util.HexFormat;
import java.util.Objects;
import java.util.function.Consumer;

/** A raw TCP client for an adapter that forwards bytes to and from a serial port. */
public final class TcpSerialTransport implements SerialTransport {
    private final Socket socket;
    private final InputStream input;
    private final OutputStream output;
    private final Consumer<String> trace;

    public TcpSerialTransport(String host, int port, int connectTimeoutMillis,
                              int readTimeoutMillis) throws IOException {
        this(host, port, connectTimeoutMillis, readTimeoutMillis, null);
    }

    public TcpSerialTransport(String host, int port, int connectTimeoutMillis,
                              int readTimeoutMillis, Consumer<String> trace) throws IOException {
        Objects.requireNonNull(host, "host");
        this.trace = trace;
        if (host.isBlank() || port < 1 || port > 65535) {
            throw new IllegalArgumentException("A host and a port between 1 and 65535 are required");
        }
        if (connectTimeoutMillis <= 0 || readTimeoutMillis <= 0) {
            throw new IllegalArgumentException("Connect and read timeouts must be positive");
        }

        socket = new Socket();
        try {
            socket.connect(new InetSocketAddress(host, port), connectTimeoutMillis);
            socket.setSoTimeout(readTimeoutMillis);
            socket.setTcpNoDelay(true);
            input = socket.getInputStream();
            output = socket.getOutputStream();
        } catch (IOException | RuntimeException failure) {
            try {
                socket.close();
            } catch (IOException closeFailure) {
                failure.addSuppressed(closeFailure);
            }
            throw failure;
        }
    }

    @Override
    public int read(byte[] buffer, int offset, int length) throws IOException {
        int count = input.read(buffer, offset, length);
        if (trace != null && count > 0) {
            trace.accept("RX " + HexFormat.ofDelimiter(" ").formatHex(buffer, offset, offset + count));
        }
        return count;
    }

    @Override
    public void write(byte[] buffer, int offset, int length) throws IOException {
        output.write(buffer, offset, length);
        if (trace != null && length > 0) {
            trace.accept("TX " + HexFormat.ofDelimiter(" ").formatHex(buffer, offset, offset + length));
        }
    }

    @Override
    public int available() throws IOException {
        return input.available();
    }

    @Override
    public int discardPending() throws IOException {
        int discarded = 0;
        byte[] scratch = new byte[256];
        while (input.available() > 0) {
            int count = input.read(scratch, 0, Math.min(scratch.length, input.available()));
            if (count <= 0) {
                break;
            }
            discarded += count;
        }
        if (trace != null && discarded > 0) {
            trace.accept("DISCARD " + discarded + " unexpected bytes");
        }
        return discarded;
    }

    public void setReadTimeout(int millis) throws IOException {
        if (millis <= 0) {
            throw new IllegalArgumentException("Read timeout must be positive");
        }
        socket.setSoTimeout(millis);
    }

    @Override
    public void close() throws IOException {
        socket.close();
    }
}
