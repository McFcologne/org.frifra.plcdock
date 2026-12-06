package org.frifra.plcdock.protocol;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.util.HexFormat;
import java.util.List;
import org.frifra.plcdock.transport.SerialTransport;
import org.junit.jupiter.api.Test;

/** The display read, replayed byte for byte with the frames of the capture of 2026-12-01 (vendor software, real PLC). */
class DisplayReadTest {
    private static final HexFormat HEX = HexFormat.of();

    /** Expects the requests in order and answers each with the frame recorded for it. */
    private static final class Replay implements SerialTransport {
        private final List<String[]> script;
        private int next;
        private byte[] pending = new byte[0];
        private int position;

        Replay(List<String[]> script) { this.script = script; }

        @Override public void write(byte[] buffer, int offset, int length) {
            byte[] sent = java.util.Arrays.copyOfRange(buffer, offset, offset + length);
            String[] step = script.get(next++);
            assertEquals(step[0], HEX.formatHex(sent), "request " + next);
            pending = HEX.parseHex(step[1]);
            position = 0;
        }

        @Override public int read(byte[] buffer, int offset, int length) throws IOException {
            if (position >= pending.length) return -1;
            int count = Math.min(length, pending.length - position);
            System.arraycopy(pending, position, buffer, offset, count);
            position += count;
            return count;
        }

        @Override public void close() { }
    }

    @Test
    void pressesAKeyLikeTheVendorSoftware() throws Exception {
        // ESC on NET-ID 8, recorded from the vendor software (code 5): sent into the display that is already open
        List<String[]> script = java.util.Collections.singletonList(new String[] {"450828000f0000054cff", "650500000000cc"});
        new EasyProtocol(new Replay(script)).pressKey(8, 5, false);
    }

    @Test
    void opensTheDisplayAroundAKeyWhenNobodyHasItOpen() throws Exception {
        // open and close are the frames of the capture; the key frame is the one PlcDock sent (code 3, NET-ID 1); the device
        // answered it with error 0x31 without an open display. The answer inside an open display is an assumption (an
        // acknowledgement like the one the vendor software got on NET-ID 8).
        List<String[]> script = List.of(
                new String[] {"450541000ed11c", "650500000000cc"},
                new String[] {"450821000f000003cc64", "650500000000cc"},
                new String[] {"450541000f10dc", "650500000000cc"});
        new EasyProtocol(new Replay(script)).pressKey(1, 3, true);
    }

    @Test
    void readsTheVersionOfTheDeviceInformation() throws Exception {
        byte[] frame = HEX.parseHex("653800003400312e3231370113dc0000533e000000000000000000000000000000000000f8d3ffffffff0000000000000000");
        assertEquals("V1.21.311", EasyProtocol.parseDeviceInfo(frame).version());
        assertEquals(52, EasyProtocol.parseDeviceInfo(frame).code()); // EASY 819-AC-RC in the device table
    }

    @Test
    void readsTheFourLinesOfTheVendorDisplay() throws Exception {
        List<String[]> script = List.of(
                new String[] {"450541000ed11c", "650500000000cc"},
                new String[] {"450701000e00005db4",
                        "655400010f0000002009030101008000490020002e002e002e002e002e002e002e002e0039002e002e002e0020002000" +
                                "20002000200020002000490020004e0054003100200041004300200050002000440049000350"},
                new String[] {"450781000e00805dca",
                        "654000002000310038003a023200300020002000200020002000200020002000510020002e00320033002e002e002e00" +
                                "2e002e0020002000520055004e002000c676"},
                new String[] {"450541000f10dc", "650500000000cc"});
        EasyProtocol.DisplayImage display = new EasyProtocol(new Replay(script)).readDisplay(1);
        assertEquals(List.of("I ........9...  ", "     I NT1 AC P ", "DI 18:20        ", "Q .23.....  RUN "), display.lines());
        assertEquals(16, display.columns());
        assertEquals(4, display.rows());
        assertEquals("0f0000002009030101008000", display.header());
        assertEquals(true, display.blink()); // byte 8 of this answer is 1: assumption, see readDisplay
        assertEquals(64 * 4, display.raw().length()); // 64 cells of 2 bytes, unchanged, as hex
        assertTrue(display.raw().contains("520055004e00")); // "RUN" with its high bytes kept
    }

    @Test
    void readsOtherSizesAndSeveralBlocksFromTheMock() throws Exception {
        for (int[] size : new int[][] {{16, 4}, {20, 4}, {40, 8}, {12, 2}}) {
            try (org.frifra.plcdock.testsupport.FakeAdapter adapter =
                         new org.frifra.plcdock.testsupport.FakeAdapter(org.frifra.plcdock.testsupport.FakeAdapter.Mode.RAW);
                 org.frifra.plcdock.transport.TcpSerialTransport wire =
                         new org.frifra.plcdock.transport.TcpSerialTransport("127.0.0.1", adapter.port(), 2000, 1000)) {
                adapter.displaySize(size[0], size[1]);
                EasyProtocol.DisplayImage display = new EasyProtocol(wire).readDisplay(1);
                assertEquals(size[0], display.columns());
                assertEquals(size[1], display.rows());
                assertEquals(size[1], display.lines().size());
                assertEquals(true, display.lines().stream().allMatch(line -> line.length() == size[0]));
                assertEquals(true, display.lines().get(0).startsWith("I "));
            }
        }
    }

    @Test
    void sendsTheCharacterCodeTestPatternWithTheGivenAttribute() throws Exception {
        try (org.frifra.plcdock.testsupport.FakeAdapter adapter =
                     new org.frifra.plcdock.testsupport.FakeAdapter(org.frifra.plcdock.testsupport.FakeAdapter.Mode.RAW);
             org.frifra.plcdock.transport.TcpSerialTransport wire =
                     new org.frifra.plcdock.transport.TcpSerialTransport("127.0.0.1", adapter.port(), 2000, 1000)) {
            adapter.screen("codes-1-40");
            EasyProtocol.DisplayImage display = new EasyProtocol(wire).readDisplay(1);
            // page 1 of 4 x 16 cells: the codes 64 to 127, each with the attribute 0x40
            assertEquals(64 * 4, display.raw().length());
            assertTrue(display.raw().startsWith("4040")); // first cell: code 0x40 with attribute 0x40
            assertTrue(display.raw().endsWith("7f40")); // last cell: code 0x7f
        }
    }

    @Test
    void simulatesADeviceOfTheTableWithTheCodeOfTheInformation() throws Exception {
        try (org.frifra.plcdock.testsupport.FakeAdapter adapter =
                     new org.frifra.plcdock.testsupport.FakeAdapter(org.frifra.plcdock.testsupport.FakeAdapter.Mode.RAW);
             org.frifra.plcdock.transport.TcpSerialTransport wire =
                     new org.frifra.plcdock.transport.TcpSerialTransport("127.0.0.1", adapter.port(), 2000, 1000)) {
            adapter.tableDevice(2706, "mfd-titan", "codes-0-00");
            EasyProtocol protocol = new EasyProtocol(wire);
            assertEquals(2706, protocol.readDeviceInfo(1).code());
            EasyProtocol.DisplayImage display = protocol.readDisplay(1);
            assertEquals(16, display.columns());
            assertTrue(display.raw().startsWith("0000" + "0100" + "0200")); // codes 0, 1, 2 with attribute 0
        }
    }

    @Test
    void aSecondReadOfTheSameDisplayBySameRequesterAsksTheDeviceAgain() throws Exception {
        try (org.frifra.plcdock.testsupport.FakeAdapter adapter =
                     new org.frifra.plcdock.testsupport.FakeAdapter(org.frifra.plcdock.testsupport.FakeAdapter.Mode.RAW);
             org.frifra.plcdock.transport.TcpSerialTransport wire =
                     new org.frifra.plcdock.transport.TcpSerialTransport("127.0.0.1", adapter.port(), 2000, 1000)) {
            adapter.displaySize(40, 8);
            EasyProtocol protocol = new EasyProtocol(wire);
            EasyProtocol.DisplayImage first = protocol.readDisplay(1);
            int frames = adapter.receivedFrames().size();
            assertTrue(frames > 2, "a display of this size is read in several blocks");
            EasyProtocol.DisplayImage second = protocol.readDisplay(1);
            assertEquals(first.lines(), second.lines());
            assertTrue(adapter.receivedFrames().size() - frames > 2,
                    "the same requester reading the display again gets fresh blocks from the device");
        }
    }

    @Test
    void aSharedClientIsServedTheBlocksOfTheLocalReadAndNetIdZeroIsNetIdOne() throws Exception {
        try (org.frifra.plcdock.testsupport.FakeAdapter adapter =
                     new org.frifra.plcdock.testsupport.FakeAdapter(org.frifra.plcdock.testsupport.FakeAdapter.Mode.RAW);
             org.frifra.plcdock.transport.TcpSerialTransport wire =
                     new org.frifra.plcdock.transport.TcpSerialTransport("127.0.0.1", adapter.port(), 2000, 1000)) {
            adapter.displaySize(40, 8);
            EasyProtocol protocol = new EasyProtocol(wire);
            protocol.readDisplay(1);
            java.util.List<byte[]> sent = new java.util.ArrayList<>(adapter.receivedFrames());
            byte[] open = sent.stream().filter(f -> f.length > 6 && (f[2] & 0xe0) == 0 && (f[4] & 0xff) == 0x0e).findFirst().orElseThrow().clone();
            byte[] more = sent.stream().filter(f -> f.length > 6 && ((f[2] & 0xe0) >> 5) == 4).findFirst().orElseThrow().clone();
            for (byte[] frame : new byte[][] {open, more}) {
                frame[2] = (byte) (frame[2] & 0xf0); // NET-ID 0 as the vendor software addresses the attached controller
                int length = frame[1] & 0xff;
                int check = EasyProtocol.checksum(frame, 1, length - 1);
                frame[length] = (byte) check;
                frame[length + 1] = (byte) (check >>> 8);
            }
            int frames = adapter.receivedFrames().size();
            int blocks = 1;
            byte[] answer = protocol.relay(open, "10.0.0.5:1");
            while (answer != null && answer[3] != 0) {
                answer = protocol.relay(more, "10.0.0.5:1");
                blocks++;
                assertTrue(blocks < 20, "the replay must end with the last block");
            }
            assertTrue(blocks > 1);
            assertEquals(frames, adapter.receivedFrames().size(), "all blocks come from the kept read");
        }
    }
}
