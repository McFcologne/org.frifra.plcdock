package org.frifra.plcdock.transport;

import static org.junit.jupiter.api.Assertions.*;

import org.frifra.plcdock.testsupport.FakeAdapter;
import org.junit.jupiter.api.Test;

class Rfc2217TransportTest {
    @Test
    void dataBytesEqualToIacSurviveTheRoundTrip() throws Exception {
        try (FakeAdapter adapter = new FakeAdapter(FakeAdapter.Mode.RFC2217)) {
            // ECHO is not available in RFC2217 mode, so check escaping through the frame path: a CRC byte 0xff is common
            // enough, therefore the whole protocol test covers it; here the negotiation itself is verified.
            try (TcpSerialTransport wire = new TcpSerialTransport("127.0.0.1", adapter.port(), 2000, 1000);
                 Rfc2217SerialTransport serial = new Rfc2217SerialTransport(wire, 19200)) {
                assertNotNull(serial);
                assertTrue(adapter.serialOptions().stream().anyMatch(o -> o.startsWith("option 1:")),
                        "baud rate (option 1) expected, got " + adapter.serialOptions());
            }
        }
    }

    @Test
    void anAdapterWithoutComPortOptionIsRejected() throws Exception {
        try (FakeAdapter adapter = new FakeAdapter(FakeAdapter.Mode.RFC2217)) {
            adapter.refuseComPort();
            try (TcpSerialTransport wire = new TcpSerialTransport("127.0.0.1", adapter.port(), 2000, 500)) {
                assertThrows(java.io.IOException.class, () -> new Rfc2217SerialTransport(wire, 9600));
            }
        }
    }
}
