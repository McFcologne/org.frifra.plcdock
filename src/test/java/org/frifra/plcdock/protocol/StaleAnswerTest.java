package org.frifra.plcdock.protocol;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.io.IOException;
import java.net.SocketTimeoutException;
import java.util.ArrayDeque;
import java.util.HexFormat;
import org.frifra.plcdock.transport.SerialTransport;
import org.junit.jupiter.api.Test;

/** An answer that arrives late must not be taken for the answer to the next request. */
class StaleAnswerTest {
    private static final byte[] IDENTIFY = HexFormat.of().parseHex("65060000004089f0");
    private static final byte[] OUTPUTS_ON = HexFormat.of().parseHex("65060000170087f0");

    /** Answers the identification and the output image like the PLC does; a late answer can be placed in front. */
    private static final class Plc implements SerialTransport {
        final ArrayDeque<Byte> incoming = new ArrayDeque<>();

        @Override
        public int read(byte[] buffer, int offset, int length) throws IOException {
            if (incoming.isEmpty()) {
                throw new SocketTimeoutException("no answer");
            }
            buffer[offset] = incoming.removeFirst();
            return 1;
        }

        @Override
        public void write(byte[] buffer, int offset, int length) {
            byte[] answer = (buffer[4] & 0xff) == 0x80 ? IDENTIFY : OUTPUTS_ON;
            for (byte value : answer) {
                incoming.addLast(value);
            }
        }

        @Override
        public int discardPending() {
            int count = incoming.size();
            incoming.clear();
            return count;
        }

        @Override
        public void close() {
        }
    }

    @Test
    void aLateAnswerIsDiscardedBeforeTheNextRequest() throws IOException {
        Plc plc = new Plc();
        for (byte value : OUTPUTS_ON) {
            plc.incoming.addLast(value); // left over from an earlier request
        }
        EasyProtocol protocol = new EasyProtocol(plc);
        assertEquals(23, protocol.readObjectValue(1, 1, 5));
    }
}
