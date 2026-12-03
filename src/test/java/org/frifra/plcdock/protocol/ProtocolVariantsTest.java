package org.frifra.plcdock.protocol;

import static org.junit.jupiter.api.Assertions.*;

import java.util.stream.Stream;
import org.frifra.plcdock.testsupport.FakeAdapter;
import org.frifra.plcdock.transport.TcpSerialTransport;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * Runs the same operations against every protocol variant that PlcDock tells apart. The answers come from a simulated
 * adapter, so this tests PlcDock's code paths and not the behaviour of real devices. The device codes of the E60 file
 * format are not the identification codes of the serial protocol, so the variants are named by behaviour.
 */
class ProtocolVariantsTest {
    record Variant(String name, int code, boolean family3000, int markerSize, boolean oldNode, int net) {
        @Override public String toString() { return name; }
    }

    static Stream<Arguments> variants() {
        return Stream.of(
                new Variant("classic, own address, 16 marker bytes", 0x4000, false, 16, false, 0),
                new Variant("classic, own address, 12 marker bytes", 0x4000, false, 12, false, 0),
                new Variant("classic node on the easyNet", 0x4000, false, 16, false, 1),
                new Variant("old node on the easyNet (identification error 6)", 0x4000, false, 12, true, 1),
                new Variant("0x3000 family", 0x3000, true, 16, false, 0)).map(Arguments::of);
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("variants")
    void readsAndSwitchesLikeTheVariantExpects(Variant variant) throws Exception {
        try (FakeAdapter adapter = new FakeAdapter(FakeAdapter.Mode.RAW);
             TcpSerialTransport wire = new TcpSerialTransport("127.0.0.1", adapter.port(), 2000, 1000)) {
            adapter.setDeviceCode(variant.code());
            adapter.family3000(variant.family3000());
            adapter.markerSize(variant.markerSize());
            adapter.oldNode(variant.oldNode());
            EasyProtocol protocol = new EasyProtocol(wire);

            assertEquals(variant.code(), protocol.identify());
            assertEquals(new EasyProtocol.Clock(26, 11, 29, 13, 45), protocol.readClock(variant.net()));

            int expectedMarkerBytes = variant.family3000() ? 2 : variant.markerSize();
            assertEquals(expectedMarkerBytes, protocol.readMarkerBits(variant.net()).length);
            assertEquals(expectedMarkerBytes * 8, protocol.scanObject(variant.net(), 4).size());

            protocol.writeObjectValue(variant.net(), 4, 1, new byte[] {1});
            protocol.writeObjectValue(variant.net(), 4, 1, new byte[] {0});
            protocol.lockDevice(variant.net());
            protocol.startProgram(variant.net());
            protocol.stopProgram(variant.net());

            // every telegram PlcDock sent was well-formed: the simulated device ignores damaged ones, so no answer would come
            assertTrue(adapter.receivedFrames().size() >= 8);
        }
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("variants")
    void aNetIdOutsideTheRangeIsRejectedBeforeAnythingIsSent(Variant variant) throws Exception {
        try (FakeAdapter adapter = new FakeAdapter(FakeAdapter.Mode.RAW);
             TcpSerialTransport wire = new TcpSerialTransport("127.0.0.1", adapter.port(), 2000, 1000)) {
            EasyProtocol protocol = new EasyProtocol(wire);
            assertThrows(IllegalArgumentException.class, () -> protocol.readClock(9));
            assertTrue(adapter.receivedFrames().isEmpty());
        }
    }

    @org.junit.jupiter.api.Test
    void the3000FamilyOnlyAnswersNetIdZero() throws Exception {
        try (FakeAdapter adapter = new FakeAdapter(FakeAdapter.Mode.RAW);
             TcpSerialTransport wire = new TcpSerialTransport("127.0.0.1", adapter.port(), 2000, 1000)) {
            adapter.setDeviceCode(0x3000);
            adapter.family3000(true);
            EasyProtocol protocol = new EasyProtocol(wire);
            assertThrows(IllegalArgumentException.class, () -> protocol.readClock(1));
        }
    }
}
