package org.frifra.plcdock.transport;

import java.io.Closeable;
import java.io.IOException;

/** An open, bidirectional byte stream to a serial device. */
public interface SerialTransport extends Closeable {
    /** Reads up to length bytes, or returns -1 at end of stream. */
    int read(byte[] buffer, int offset, int length) throws IOException;

    /** Writes the requested bytes in order. */
    void write(byte[] buffer, int offset, int length) throws IOException;
}
