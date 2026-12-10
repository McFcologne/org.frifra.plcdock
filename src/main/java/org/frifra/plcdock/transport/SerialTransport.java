package org.frifra.plcdock.transport;

import java.io.Closeable;
import java.io.IOException;

/** An open, bidirectional byte stream to a serial device. */
public interface SerialTransport extends Closeable {
    /** Reads up to length bytes, or returns -1 at end of stream. */
    int read(byte[] buffer, int offset, int length) throws IOException;

    /** Writes the requested bytes in order. */
    void write(byte[] buffer, int offset, int length) throws IOException;

    /** How many bytes can be read without waiting; 0 when the transport cannot tell. */
    default int available() throws IOException {
        return 0;
    }

    /**
     * Throws away what has already arrived and was not read, and returns how many bytes that were. The protocol is
     * strictly request and answer, so nothing may be waiting before a request is sent; a late answer to an earlier
     * request would otherwise be taken for the answer to the next one.
     */
    default int discardPending() throws IOException {
        return 0;
    }
}
