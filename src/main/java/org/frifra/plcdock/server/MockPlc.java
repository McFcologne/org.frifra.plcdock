package org.frifra.plcdock.server;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.Socket;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;

/**
 * A simulated EASY controller behind a serial-to-Ethernet adapter, for tests and for the mock mode of the capture
 * endpoint. RAW answers frames directly; RFC2217 additionally speaks the Telnet COM Port option; ECHO answers every
 * chunk with "ADAPTER:" plus the received bytes (for tests of transparent forwarding). Nothing here is evidence of
 * how a real device answers; the answers follow the captures and documents that the project cites.
 */
public final class MockPlc {
    public enum Mode { RAW, RFC2217, ECHO }

    /** The device variants that can be simulated: identification code, family and marker image size. */
    public enum Device {
        CLASSIC_16("classic family, 16 marker bytes", 0x4000, false, 16, false),
        CLASSIC_12("classic family, 12 marker bytes", 0x4000, false, 12, false),
        OLD_NODE("old classic node (identification error 6 on the easyNet)", 0x4000, false, 12, true),
        FAMILY_3000("0x3000 family", 0x3000, true, 16, false);

        public final String label;
        final int code;
        final boolean family3000;
        final int markerSize;
        final boolean oldNode;

        Device(String label, int code, boolean family3000, int markerSize, boolean oldNode) {
            this.label = label;
            this.code = code;
            this.family3000 = family3000;
            this.markerSize = markerSize;
            this.oldNode = oldNode;
        }
    }

    /** Receives the raw bytes of a connection: '>' what the client sent, '<' what the simulator answered. */
    public interface Tap {
        void accept(char direction, byte[] data, int length);
    }

    private static final int IAC = 255, WILL = 251, WONT = 252, DO = 253, DONT = 254, SB = 250, SE = 240;
    private static final int BINARY = 0, COM_PORT = 44;
    /** What the real adapter sends on connect (capture of 2026-11-29): SGA, BINARY and COM-PORT, and option 39. */
    private static final byte[] ADAPTER_GREETING = {(byte) 255, (byte) 253, 3, (byte) 255, (byte) 251, 3, (byte) 255, (byte) 253, 0,
            (byte) 255, (byte) 251, 0, (byte) 255, (byte) 253, 44, (byte) 255, (byte) 251, 44, (byte) 255, (byte) 251, 39};

    private final Mode mode;
    private final List<String> serialOptions = Collections.synchronizedList(new ArrayList<>());
    private final List<byte[]> receivedFrames = Collections.synchronizedList(new ArrayList<>());
    private final byte[] markerImage = new byte[16];
    private volatile boolean corruptNextResponse;
    private volatile boolean refuseComPort;
    private volatile boolean adapterGreeting;
    private volatile boolean lenient;
    /** Answers the RFC 2217 signature query (option 0); an empty text announces nothing. */
    private volatile java.util.function.Supplier<String> signature = () -> "";
    private volatile Tap tap;
    /** When set, complete request frames are passed on (shared capture session) instead of answered by the simulation. */
    private volatile java.util.function.Function<byte[], byte[]> relay;
    private volatile byte[] garbageBeforeResponse = new byte[0];
    private volatile int deviceCode = 0x0204;
    private volatile boolean family3000;
    private volatile int markerSize = 16;
    private volatile boolean oldNode;
    /** When set, the process images of the stations in its model are simulated and follow the project's circuit. */
    private volatile MockModel.Simulation simulation;
    private static final int SWITCH_BLOCK = 0x18;
    /** Time switch blocks by command argument (layout see {@link #handle}). */
    private final java.util.Map<Integer, byte[]> switches = new java.util.concurrent.ConcurrentHashMap<>();
    private volatile int[] clock = {13, 45, 29, 11, 26}; // hour, minute, day, month, year

    public MockPlc(Mode mode) {
        this.mode = mode;
    }

    public void device(Device device) {
        deviceCode = device.code;
        family3000 = device.family3000;
        markerSize = device.markerSize;
        oldNode = device.oldNode;
    }

    /** Greets like the real adapter and acknowledges every request that it does not know, so a client can be recorded completely. */
    public void lenient(boolean value) { lenient = value; adapterGreeting = value; }
    public void tap(Tap value) { tap = value; }
    void simulation(MockModel.Simulation value) { simulation = value; }
    MockModel.Simulation simulation() { return simulation; }
    public void relay(java.util.function.Function<byte[], byte[]> value) { relay = value; }

    public List<String> serialOptions() { synchronized (serialOptions) { return List.copyOf(serialOptions); } }
    public List<byte[]> receivedFrames() { synchronized (receivedFrames) { return List.copyOf(receivedFrames); } }
    public byte[] markerImage() { return markerImage.clone(); }
    public void corruptNextResponse() { corruptNextResponse = true; }
    public void refuseComPort() { refuseComPort = true; }
    public void garbageBeforeResponse(byte... garbage) { garbageBeforeResponse = garbage; }
    public void setClock(int hour, int minute, int day, int month, int year) { clock = new int[] {hour, minute, day, month, year}; }
    /** The device code of e60/devices.json: it leads the device information and is also the answer to the identification. */
    public void setDeviceCode(int code) { deviceCode = code; infoCode = code; deviceCodeSet = true; }
    private volatile int infoCode;

    /**
     * A device of the device table of the vendor software (code, official model name there) with an optional test screen.
     * The information reports the code. The answer to the identification is the family answer of the capture (0x0204,
     * EASY 819) for the easy800 family, 0x3000 for the older devices and 0x8020 for the MFD: the MFD class of the vendor
     * software accepts the answers 0x8020, 0x7000 and 0x6000 (reading of its code); which one a real Titan sends is not known.
     * The display of the easy800 family and of the MFD is 4 x 16 characters, the older ones 4 x 12.
     */
    public void tableDevice(int code, String family, String screenName) {
        boolean old = !"easy800".equals(family) && !"mfd-titan".equals(family);
        device(old ? Device.FAMILY_3000 : Device.CLASSIC_16);
        setDeviceCode(code);
        deviceCode = old ? 0x3000 : "mfd-titan".equals(family) ? 0x8020 : 0x0204;
        displaySize(old ? 12 : 16, 4);
        screen(screenName == null || screenName.isEmpty() ? null : screenName);
    }
    private volatile boolean deviceCodeSet;
    /** The 0x3000 family: NET_ID 0 only, 7-byte clock (0x95), two marker bytes (0x86). */
    public void family3000(boolean value) { family3000 = value; }
    /** 16 (answers the marker size probe) or 12 bytes of marker image on the classic family. */
    public void markerSize(int bytes) { markerSize = bytes; }
    /** The signature to answer to the query, for example PlcDock 0.5.1; empty announces nothing. */
    public void signature(java.util.function.Supplier<String> value) { signature = value == null ? () -> "" : value; }
    /** A node behind the easyNet that answers the identification with error 6, like the oldest nodes. */
    public void oldNode(boolean value) { oldNode = value; }

    /** Serves one connection until the client closes it; the socket is not closed here. */
    public void serve(Socket client) throws IOException {
        {
            InputStream in = client.getInputStream();
            OutputStream out = new TappedOutput(client.getOutputStream());
            if (mode == Mode.RFC2217 && adapterGreeting) {
                out.write(ADAPTER_GREETING);
                out.flush();
            } else if (mode == Mode.RFC2217) {
                out.write(refuseComPort
                        ? new byte[] {(byte) IAC, (byte) DO, BINARY, (byte) IAC, (byte) WILL, BINARY, (byte) IAC, (byte) DONT, COM_PORT}
                        : new byte[] {(byte) IAC, (byte) DO, BINARY, (byte) IAC, (byte) WILL, BINARY, (byte) IAC, (byte) DO, COM_PORT, (byte) IAC, (byte) WILL, COM_PORT});
                out.flush();
            }
            ByteArrayOutputStream pending = new ByteArrayOutputStream();
            int state = 0, command = 0;
            ByteArrayOutputStream sub = new ByteArrayOutputStream();
            byte[] chunk = new byte[1024];
            for (int read; (read = in.read(chunk)) >= 0;) {
                Tap seen = tap;
                if (seen != null) seen.accept('>', chunk, read);
                if (mode == Mode.ECHO) {
                    out.write(concat("ADAPTER:".getBytes(), java.util.Arrays.copyOf(chunk, read)));
                    out.flush();
                    continue;
                }
                for (int i = 0; i < read; i++) {
                    int b = chunk[i] & 0xff;
                    if (mode == Mode.RAW) {
                        pending.write(b);
                        continue;
                    }
                    switch (state) {
                        case 0 -> { if (b == IAC) state = 1; else pending.write(b); }
                        case 1 -> {
                            if (b == IAC) { pending.write(IAC); state = 0; }
                            else if (b == SB) { sub.reset(); state = 3; }
                            else if (b == WILL || b == WONT || b == DO || b == DONT) { command = b; state = 2; }
                            else state = 0;
                        }
                        case 2 -> state = 0;
                        case 3 -> { if (b == IAC) state = 4; else sub.write(b); }
                        case 4 -> {
                            if (b == SE) { answerOption(sub.toByteArray(), out); state = 0; }
                            else { sub.write(IAC); state = 3; }
                        }
                        default -> state = 0;
                    }
                }
                drain(pending, out);
            }
        }
    }

    /** Output stream that shows every answer to the tap. */
    private final class TappedOutput extends OutputStream {
        private final OutputStream out;

        TappedOutput(OutputStream out) { this.out = out; }

        @Override public void write(int b) throws IOException { write(new byte[] {(byte) b}, 0, 1); }

        @Override public void write(byte[] bytes, int offset, int length) throws IOException {
            out.write(bytes, offset, length);
            Tap seen = tap;
            if (seen != null && length > 0) seen.accept('<', java.util.Arrays.copyOfRange(bytes, offset, offset + length), length);
        }

        @Override public void flush() throws IOException { out.flush(); }
    }

    private void answerOption(byte[] payload, OutputStream out) throws IOException {
        if (payload.length < 2 || (payload[0] & 0xff) != COM_PORT) {
            return;
        }
        int option = payload[1] & 0xff;
        byte[] value = java.util.Arrays.copyOfRange(payload, 2, payload.length);
        StringBuilder text = new StringBuilder("option " + option + ":");
        for (byte v : value) text.append(String.format(" %02x", v));
        serialOptions.add(text.toString());
        if (option == 0 && value.length == 0) {
            // Signature query (RFC 2217): answered with the chain of this PlcDock, if there is one.
            String chain = signature.get();
            if (!chain.isEmpty()) {
                value = chain.getBytes(java.nio.charset.StandardCharsets.US_ASCII);
            }
        }
        ByteArrayOutputStream reply = new ByteArrayOutputStream();
        reply.write(new byte[] {(byte) IAC, (byte) SB, COM_PORT, (byte) (100 + option)});
        for (byte v : value) { reply.write(v); if ((v & 0xff) == IAC) reply.write(IAC); }
        reply.write(new byte[] {(byte) IAC, (byte) SE});
        out.write(reply.toByteArray());
        out.flush();
    }

    /** Takes every complete request frame out of the buffer and answers it. */
    private void drain(ByteArrayOutputStream pending, OutputStream out) throws IOException {
        while (true) {
            byte[] bytes = pending.toByteArray();
            int start = 0;
            while (start < bytes.length && bytes[start] != 0x45) start++;
            if (start + 2 > bytes.length) {
                keep(pending, bytes, start);
                return;
            }
            int length = bytes[start + 1] & 0xff;
            if (start + length + 2 > bytes.length) {
                keep(pending, bytes, start);
                return;
            }
            byte[] frame = java.util.Arrays.copyOfRange(bytes, start, start + length + 2);
            keep(pending, bytes, start + length + 2);
            receivedFrames.add(frame);
            var forward = relay;
            byte[] response = forward != null ? forward.apply(frame) : handle(frame);
            if (response != null) {
                byte[] wire = mode == Mode.RFC2217 ? escape(concat(garbageBeforeResponse, response)) : concat(garbageBeforeResponse, response);
                out.write(wire);
                out.flush();
            }
        }
    }

    private static void keep(ByteArrayOutputStream pending, byte[] bytes, int from) {
        pending.reset();
        if (from < bytes.length) pending.write(bytes, from, bytes.length - from);
    }

    private byte[] handle(byte[] frame) {
        int length = frame[1] & 0xff;
        int check = crc(frame, 1, length - 1);
        if (check != ((frame[length] & 0xff) | (frame[length + 1] & 0xff) << 8)) {
            return null; // a real controller stays silent on a damaged telegram
        }
        int mode = (frame[2] & 0xff) >> 5;
        int netId = frame[2] & 0x0f;
        int command = frame[4] & 0xff;
        int argument = mode == 2 ? 0 : (frame[5] & 0xff) | (frame[6] & 0xff) << 8;
        byte[] payload = mode == 2 ? new byte[0] : java.util.Arrays.copyOfRange(frame, 7, length);
        if (netId != 0 && (family3000 || (command == 0x80 && oldNode))) {
            return error(6);
        }
        if (command == 0x0f && mode == 1) {
            return ok(new byte[] {0}); // a key press: acknowledged only
        }
        if (command == 0x16 && mode == 0) {
            // device information of the capture of 2026-12-01 (V1.21.311), padded
            byte[] info = new byte[52];
            byte[] seen = java.util.HexFormat.of().parseHex("3400312e3231370113dc0000533e");
            System.arraycopy(seen, 0, info, 0, seen.length);
            if (deviceCodeSet) {
                info[0] = (byte) infoCode; // the device code of e60/devices.json leads the information
                info[1] = (byte) (infoCode >>> 8);
            }
            return frame(0, 0, info);
        }
        if (command == 0x0e && (mode == 0 || mode == 4)) {
            return display(netId, mode == 4); // modelled on the capture of 2026-12-01, not on the DLL
        }
        MockModel.Simulation running = simulation;
        if (running != null && running.knows(netId)) {
            byte[] simulated = simulated(running, netId, mode, command, argument, payload);
            if (simulated != null) {
                return simulated;
            }
        }
        if (mode == 0) {
            switch (command) {
                case 0x80: return ok(new byte[] {(byte) deviceCode, (byte) (deviceCode >>> 8)});
                case 0x1b: return family3000 ? error(2) : ok(new byte[] {(byte) clock[0], (byte) clock[1], (byte) clock[2], (byte) clock[3], (byte) clock[4]});
                case 0x95: return family3000 ? ok(new byte[] {0, (byte) clock[4], (byte) clock[3], (byte) clock[2], 0, (byte) clock[0], (byte) clock[1]}) : error(2);
                case 0x86: return family3000 ? ok(java.util.Arrays.copyOf(markerImage, 2)) : error(2);
                case 0x13: return ok(new byte[] {3, 0}); // lamps of the MFD: backlight and L1 on (bits of the first byte, from the vendor software, assumption)
                case 0x0a: return family3000 ? error(2) : ok(java.util.Arrays.copyOf(markerImage, markerSize));
                // connect sequence of the vendor software for the MFD: 0x1f is read as 44 bytes, 0x25 as 2 bytes (lengths from its code, contents unknown)
                // block of a real EASY 819 (capture of 2026-11-29); for the MFD it is a stand-in, the meaning of its bytes is not known
                case 0x1f: return lenient ? ok(java.util.HexFormat.of().parseHex("2c0000002682208c00000000000000000000000000000000010208000000000000020000000000000000e33a")) : error(2);
                case 0x25: return lenient ? ok(new byte[2]) : error(2);
                case 4:
                    if (argument == 0x7f) {
                        return markerSize == 16 ? ok(new byte[] {0}) : error(2);
                    }
                    return ok(markerImage.clone());
                case 0x10: {
                    // a time switch read: the block of an earlier write, otherwise what the real device answered,
                    // 'function block does not exist' (capture of 2026-11-29)
                    byte[] block = switches.get(argument);
                    return block != null ? ok(block.clone()) : lenient ? error(0x40) : error(2);
                }
                default: return lenient ? ok(new byte[] {0, 0, 0, 0}) : error(2);
            }
        }
        if (mode == 1 && lenient && command == 0x1b && payload.length == 5) {
            // the clock is written as hour, minute, day, month, year, the layout of the read answer
            clock = new int[] {payload[0] & 0xff, payload[1] & 0xff, payload[2] & 0xff, payload[3] & 0xff, payload[4] & 0xff};
            return ok(new byte[] {0});
        }
        if (mode == 1 && lenient && command == 0x10) {
            // Layout from the captures of 2026-11-29: the write is {1, channel + 2, 4 bytes of the word} (channel 0 is A); the read
            // answer is a block of 8 header bytes and the word of channels A to D at 8 + channel * 4, 24 bytes for the year
            // switch (argument 0x1d0n), plus a trailing 0xff for the 7 day switch (0x1c0n); read from a real device with
            // switches in its program. The header bytes (zero there) are not understood.
            if (payload.length == 6 && payload[0] == 1) {
                int offset = 8 + ((payload[1] & 0xff) - 2) * 4;
                if (offset >= 8 && offset + 4 <= SWITCH_BLOCK) {
                    byte[] block = switches.computeIfAbsent(argument, key -> switchBlock(argument));
                    System.arraycopy(payload, 2, block, offset, 4);
                }
            }
            return ok(new byte[] {0});
        }
        if (mode == 1 && (command == 4 || command == 0x86) && argument < markerImage.length && payload.length == 1) {
            markerImage[argument] = payload[0];
            return ok(new byte[] {0}); // a real controller acknowledges a write with one data byte 0 (see the capture of 2026-11-29)
        }
        if (mode == 2) {
            return ok(new byte[] {0}); // start, stop and lock commands, assumed to be acknowledged the same way
        }
        return lenient ? ok(new byte[] {0}) : error(2);
    }

    private static final String[] WEEKDAYS = {"MO", "DI", "MI", "DO", "FR", "SA", "SO"};
    private volatile String[] screenLines;

    /** Typical text displays of a program (invented texts, like the examples of a manual): status, counter, temperature, fault, pump. */
    private static final Map<String, String[]> SCREENS = Map.of(
            "counter", new String[] {"QUANTITY", "QTY: 0042", "!COUNTING!", ""},
            "temperature", new String[] {"TEMPERATURE", "OUT -010 DEG", "IN  018 DEG", "HEAT.."},
            "fault", new String[] {"FUSE FAULT", "HOUSE 1", "FAILED!", ""},
            "pump", new String[] {"PUMP STATION", "PRESSURE 3.15 BAR", "PUMP 1 RUN", "PUMP 2 OFF"},
            // a warning triangle drawn with the slanted lines of the character set
            "warning", new String[] {"       /!\\", "      /   \\", "     /     \\", "    /_______\\"},
            // bar graph from the full block of the character set; code 0x97 is read from a screenshot of the vendor software, not confirmed
            "bars", new String[] {"LEVEL", "T1 " + "\u0097".repeat(10), "T2 " + "\u0097".repeat(6), "T3 " + "\u0097".repeat(2)});

    /** Shows a typical program text instead of the status display; an unknown name keeps the status display. */
    public void screen(String name) {
        probe = null;
        screenLines = name == null ? null : SCREENS.get(name);
        if (name != null && screenLines == null && name.matches("(fill|check)-[0-9a-fA-F]{2}")) {
            // calibration for the font: every cell with one code (fill) or every second cell (check), for measuring the cell grid
            char code = (char) Integer.parseInt(name.substring(name.indexOf('-') + 1), 16);
            boolean check = name.startsWith("check");
            String[] lines = new String[displayRows];
            for (int row = 0; row < displayRows; row++) {
                StringBuilder line = new StringBuilder();
                for (int column = 0; column < displayColumns; column++) {
                    line.append(!check || (row + column) % 2 == 0 ? code : ' ');
                }
                lines[row] = line.toString();
            }
            screenLines = lines;
        }
        if (name != null && screenLines == null && name.matches("codes-\\d+-[0-9a-fA-F]{1,2}")) {
            String[] parts = name.split("-");
            probe = new int[] {Integer.parseInt(parts[1]), Integer.parseInt(parts[2], 16)};
        }
    }

    /**
     * Test pattern for the vendor software ({@code codes-<page>-<attribute in hex>}): the cells carry the character codes
     * page * cells to page * cells + cells - 1 (modulo 256), each with the given attribute (high) byte. What the vendor
     * software draws for a code or an attribute is a reading of its own renderer, not a statement about the device.
     */
    private volatile int[] probe;

    private volatile int displayColumns = 16;
    private volatile int displayRows = 4;
    private final java.util.ArrayDeque<byte[]> displayBlocks = new java.util.ArrayDeque<>();

    /** A larger or smaller display than the 4 x 16 of the capture; the contents are the 4 x 16 text, cut or padded. */
    public void displaySize(int columns, int rows) { displayColumns = columns; displayRows = rows; }

    /**
     * The display as the vendor software reads it (capture of 2026-12-01, one controller): 4 lines of 16 characters as
     * UTF-16LE, delivered as 12 header bytes and 34 characters with a continuation count, then the rest. The inputs and
     * outputs show their number (the last digit above 9, an assumption) or a dot; the colon carries the attribute 2.
     * Other sizes and more than two blocks (40 characters each) are an assumption, there is no capture of them.
     */
    private synchronized byte[] display(int netId, boolean continued) {
        if (continued) {
            byte[] block = displayBlocks.poll();
            return block != null ? block : error(2);
        }
        MockModel.Simulation running = simulation;
        long now = System.currentTimeMillis();
        byte[] inputs = running != null && running.knows(netId) ? running.image(netId, 0, now) : new byte[2];
        byte[] outputs = running != null && running.knows(netId) ? running.image(netId, 1, now) : new byte[1];
        StringBuilder inputText = new StringBuilder("I ");
        for (int i = 0; i < 12; i++) {
            boolean on = i / 8 < inputs.length && (inputs[i / 8] >> (i % 8) & 1) != 0;
            inputText.append(on ? (char) ('0' + (i + 1) % 10) : '.');
        }
        StringBuilder outputText = new StringBuilder("Q ");
        for (int i = 0; i < 8; i++) {
            boolean on = i / 8 < outputs.length && (outputs[i / 8] >> (i % 8) & 1) != 0;
            outputText.append(on ? (char) ('0' + (i + 1) % 10) : '.');
        }
        var time = java.time.LocalDateTime.now();
        String[] source = screenLines != null ? screenLines : new String[] {inputText.toString(), "     I NT" + netId + " AC P",
                WEEKDAYS[time.getDayOfWeek().getValue() - 1] + " %02d:%02d".formatted(time.getHour(), time.getMinute()),
                outputText + "  RUN"};
        int columns = displayColumns;
        int rows = displayRows;
        StringBuilder text = new StringBuilder();
        for (int row = 0; row < rows; row++) {
            String line = row < source.length ? source[row] : "";
            text.append((line + " ".repeat(columns)).substring(0, columns));
        }
        // blocks: 34 characters after the 12 header bytes, then 40 per block
        java.util.List<byte[]> blocks = new java.util.ArrayList<>();
        int position = 0;
        while (position < text.length() || blocks.isEmpty()) {
            boolean head = blocks.isEmpty();
            int count = Math.min(head ? 34 : 40, text.length() - position);
            ByteArrayOutputStream data = new ByteArrayOutputStream();
            if (head) {
                // byte 0 = columns - 1, byte 6 = rows - 1, byte 7 counts, byte 8 blinks: readings of the capture
                byte[] header = {(byte) (columns - 1), 0, 0, 0, 0x20, 9, (byte) (rows - 1), (byte) (now / 400 % 3),
                        (byte) (now / 600 % 2), 0, (byte) 0x80, 0};
                data.write(header, 0, header.length);
            }
            int[] pattern = probe;
            for (int i = position; i < position + count; i++) {
                if (pattern != null) {
                    data.write((pattern[0] * columns * rows + i) & 0xff);
                    data.write(pattern[1]);
                    continue;
                }
                data.write(text.charAt(i));
                data.write(text.charAt(i) == ':' ? 2 : 0);
            }
            blocks.add(data.toByteArray());
            position += count;
        }
        displayBlocks.clear();
        for (int i = 1; i < blocks.size(); i++) {
            displayBlocks.add(frame(0, blocks.size() - 1 - i, blocks.get(i)));
        }
        return frame(0, blocks.size() - 1, blocks.get(0));
    }

    private static String pad(String line) {
        return (line + " ".repeat(16)).substring(0, 16);
    }

    /** The answers that follow the simulated circuit: the process images, the marker image, the analog values and the clock. */
    private byte[] simulated(MockModel.Simulation running, int netId, int mode, int command, int argument, byte[] payload) {
        long now = System.currentTimeMillis();
        if (mode == 0) {
            switch (command) {
                case 0, 1, 2, 3, 5: return ok(running.image(netId, command, now));
                case 4:
                    if (argument == 0x7f) {
                        return markerSize == 16 ? ok(new byte[] {0}) : error(2);
                    }
                    return ok(running.image(netId, 4, now));
                case 0x0a: return ok(java.util.Arrays.copyOf(running.image(netId, 4, now), markerSize));
                case 8, 9: return ok(new byte[8]);
                case 0x1b: {
                    var time = java.time.LocalDateTime.now();
                    return ok(new byte[] {(byte) time.getHour(), (byte) time.getMinute(), (byte) time.getDayOfMonth(),
                            (byte) time.getMonthValue(), (byte) (time.getYear() % 100)});
                }
                default: return null;
            }
        }
        if (mode == 1 && command == 4 && payload.length == 1) {
            running.writeMarker(netId, argument, payload[0] != 0);
            return ok(new byte[] {0});
        }
        return null;
    }

    private static byte[] switchBlock(int argument) {
        byte[] block = new byte[(argument >> 8) == 0x1c ? SWITCH_BLOCK + 1 : SWITCH_BLOCK];
        if (block.length > SWITCH_BLOCK) {
            block[SWITCH_BLOCK] = (byte) 0xff;
        }
        return block;
    }

    private byte[] ok(byte[] data) {
        return frame(0, data);
    }

    private byte[] error(int code) {
        return frame(1, new byte[] {(byte) code});
    }

    private byte[] frame(int status, byte[] data) {
        return frame(status, 0, data);
    }

    private byte[] frame(int status, int continuation, byte[] data) {
        int length = 4 + data.length;
        byte[] out = new byte[length + 2];
        out[0] = 0x65;
        out[1] = (byte) length;
        out[2] = (byte) status;
        out[3] = (byte) continuation;
        System.arraycopy(data, 0, out, 4, data.length);
        int check = crc(out, 1, length - 1);
        if (corruptNextResponse) {
            corruptNextResponse = false;
            check ^= 0x00ff;
        }
        out[length] = (byte) check;
        out[length + 1] = (byte) (check >>> 8);
        return out;
    }

    private static int crc(byte[] bytes, int offset, int length) {
        int crc = 0;
        for (int i = offset; i < offset + length; i++) {
            crc ^= bytes[i] & 0xff;
            for (int bit = 0; bit < 8; bit++) {
                crc = (crc >>> 1) ^ ((crc & 1) == 0 ? 0 : 0xa001);
            }
        }
        return crc;
    }

    private static byte[] escape(byte[] data) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        for (byte b : data) { out.write(b); if ((b & 0xff) == IAC) out.write(IAC); }
        return out.toByteArray();
    }

    private static byte[] concat(byte[] a, byte[] b) {
        byte[] out = java.util.Arrays.copyOf(a, a.length + b.length);
        System.arraycopy(b, 0, out, a.length, b.length);
        return out;
    }
}
