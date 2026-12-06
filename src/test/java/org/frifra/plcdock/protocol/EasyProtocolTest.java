package org.frifra.plcdock.protocol;

import static org.junit.jupiter.api.Assertions.*;

import java.io.IOException;
import org.frifra.plcdock.testsupport.FakeAdapter;
import org.frifra.plcdock.transport.Rfc2217SerialTransport;
import org.frifra.plcdock.transport.TcpSerialTransport;
import org.junit.jupiter.api.Test;

class EasyProtocolTest {
    @Test
    void checksumMatchesTheKnownCrc16() {
        byte[] data = "123456789".getBytes();
        assertEquals(0xbb3d, EasyProtocol.checksum(data, 0, data.length)); // CRC-16/ARC check value (poly 0xA001, init 0)
    }

    @Test
    void identifiesAndReadsTheClockOverRawTcp() throws Exception {
        try (FakeAdapter adapter = new FakeAdapter(FakeAdapter.Mode.RAW);
             TcpSerialTransport wire = new TcpSerialTransport("127.0.0.1", adapter.port(), 2000, 1000)) {
            EasyProtocol protocol = new EasyProtocol(wire);
            assertEquals(0x0204, protocol.identify());
            assertEquals(new EasyProtocol.Clock(26, 11, 29, 13, 45), protocol.readClock(0));
            assertFalse(adapter.receivedFrames().isEmpty());
            assertEquals(0x45, adapter.receivedFrames().get(0)[0] & 0xff);
        }
    }

    @Test
    void identifiesOverRfc2217AndConfiguresTheSerialPort() throws Exception {
        try (FakeAdapter adapter = new FakeAdapter(FakeAdapter.Mode.RFC2217);
             TcpSerialTransport wire = new TcpSerialTransport("127.0.0.1", adapter.port(), 2000, 1000);
             Rfc2217SerialTransport serial = new Rfc2217SerialTransport(wire, 9600)) {
            assertEquals(0x0204, new EasyProtocol(serial).identify());
            assertFalse(adapter.serialOptions().isEmpty(), "the baud rate must be announced to the adapter");
        }
    }

    @Test
    void garbageBeforeTheResponseIsSkipped() throws Exception {
        try (FakeAdapter adapter = new FakeAdapter(FakeAdapter.Mode.RAW);
             TcpSerialTransport wire = new TcpSerialTransport("127.0.0.1", adapter.port(), 2000, 1000)) {
            adapter.garbageBeforeResponse((byte) 0x00, (byte) 0x13);
            assertEquals(0x0204, new EasyProtocol(wire).identify());
        }
    }

    @Test
    void aDamagedResponseIsNotAccepted() throws Exception {
        try (FakeAdapter adapter = new FakeAdapter(FakeAdapter.Mode.RAW);
             TcpSerialTransport wire = new TcpSerialTransport("127.0.0.1", adapter.port(), 2000, 1000)) {
            EasyProtocol protocol = new EasyProtocol(wire);
            assertEquals(0x0204, protocol.identify());
            adapter.corruptNextResponse();
            try {
                EasyProtocol.Clock clock = protocol.readClock(0);
                assertEquals(26, clock.year(), "a retry may succeed, but never with wrong data");
            } catch (IOException expected) {
                // rejecting the telegram is fine as well
            }
        }
    }

    @Test
    void aKeptAnswerServesAnotherRequesterButNeverTheOneWhoAskedBefore() throws Exception {
        try (FakeAdapter adapter = new FakeAdapter(FakeAdapter.Mode.RAW);
             TcpSerialTransport wire = new TcpSerialTransport("127.0.0.1", adapter.port(), 2000, 1000)) {
            EasyProtocol protocol = new EasyProtocol(wire);
            protocol.identify();
            EasyProtocol.Clock first = protocol.readClock(0);
            int afterFirst = adapter.receivedFrames().size();
            assertEquals(first, protocol.readClock(0));
            assertTrue(adapter.receivedFrames().size() > afterFirst, "the same requester asking again is asked fresh");

            byte[] request = adapter.receivedFrames().get(adapter.receivedFrames().size() - 1).clone();
            int frames = adapter.receivedFrames().size();
            assertNotNull(protocol.relay(request, "10.0.0.5:1"));
            assertEquals(frames, adapter.receivedFrames().size(), "another requester gets the kept answer");
            assertNotNull(protocol.relay(request, "10.0.0.5:1"));
            assertTrue(adapter.receivedFrames().size() > frames, "the client asking the same again is asked fresh");
            frames = adapter.receivedFrames().size();
            assertNotNull(protocol.relay(request, "10.0.0.6:2"));
            assertEquals(frames, adapter.receivedFrames().size(), "a second client gets the answer the first one caused");
        }
    }

    @Test
    void aWriteDropsTheKeptAnswers() throws Exception {
        try (FakeAdapter adapter = new FakeAdapter(FakeAdapter.Mode.RAW);
             TcpSerialTransport wire = new TcpSerialTransport("127.0.0.1", adapter.port(), 2000, 1000)) {
            EasyProtocol protocol = new EasyProtocol(wire);
            protocol.identify();
            protocol.readClock(0);
            try {
                protocol.writeClock(0, 26, 11, 29, 13, 46);
            } catch (EasyProtocol.DeviceException refused) {
                // the simulated controller may refuse the write; it was sent either way
            }
            int afterWrite = adapter.receivedFrames().size();
            protocol.readClock(0);
            assertTrue(adapter.receivedFrames().size() > afterWrite, "a read after a write asks the PLC again");
        }
    }

    @Test
    void aSharedClientGetsTheAnswerOfTheLocalRead() throws Exception {
        try (FakeAdapter adapter = new FakeAdapter(FakeAdapter.Mode.RAW);
             TcpSerialTransport wire = new TcpSerialTransport("127.0.0.1", adapter.port(), 2000, 1000)) {
            EasyProtocol protocol = new EasyProtocol(wire);
            protocol.identify();
            protocol.readClock(0);
            byte[] request = adapter.receivedFrames().get(adapter.receivedFrames().size() - 1).clone();
            int frames = adapter.receivedFrames().size();
            byte[] answer = protocol.relay(request, "10.0.0.5:1");
            assertNotNull(answer);
            assertEquals(frames, adapter.receivedFrames().size(), "the relayed read of another client is answered from the kept answer");
        }
    }
}
