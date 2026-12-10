package org.frifra.plcdock.protocol;

import org.frifra.plcdock.transport.SerialTransport;

import java.io.EOFException;
import java.io.IOException;
import java.io.InterruptedIOException;
import java.net.SocketTimeoutException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.HexFormat;
import java.util.Objects;
import java.util.concurrent.TimeUnit;

/** EASY serial operations. */
public final class EasyProtocol {
    private static final int IDENTIFY_COMMAND = 0x80;
    private static final int RETRY_FLAG = 0x10;
    private static final int READ_MODE = 0;
    private static final int WRITE_MODE = 1;
    private static final int COMMAND_MODE = 2;
    private static final int DISPLAY_CONTINUATION_MODE = 4;
    private static final int DISPLAY_HEADER = 12;
    private static final int DISPLAY_MAX_BLOCKS = 16;
    private static final int YEAR_SWITCH_ARGUMENT = 0x1d00;
    private static final int DAY_SWITCH_ARGUMENT = 0x1c00;
    private static final int NO_MINUTES = 0x5a0;
    private static final int UNSET = 0xff;
    private final SerialTransport transport;
    private final long openedNanos = System.nanoTime();
    private static final java.security.SecureRandom RANDOM = new java.security.SecureRandom();
    private int directDeviceCode;

    /**
     * How long the answer of a read request is reused for the same request (milliseconds, 0 turns it off). Several clients
     * (the web console, the live view, a shared capture client) often read the same list or display within a moment; the
     * later ones get the answer of the first instead of asking the PLC again. This only applies between different
     * requesters: each requester gets a kept answer once, whoever asks the same question again is asked fresh. Any write or command drops all
     * kept answers.
     */
    private static final long READ_CACHE_NANOS = TimeUnit.MILLISECONDS.toNanos(Math.max(0, Long.getLong("plcdock.read-cache-millis", 1000L)));
    private static final int READ_CACHE_LIMIT = 256;
    private static final int DISPLAY_OPEN_COMMAND = 0x0e;
    private static final int DISPLAY_CLOSE_COMMAND = 0x0f;
    private record KeptAnswer(byte[] frame, long nanos, java.util.Set<Object> seen) {}
    /** A complete display read: the answer to the opening request and the continuation blocks after it. */
    private record KeptDisplay(java.util.List<byte[]> frames, long nanos, java.util.Set<Object> seen) {}
    /** A display read that is being replayed to a client: the blocks it gets next. */
    private static final class Replay {
        final java.util.List<byte[]> frames;
        final Object requester;
        int next = 1;
        Replay(java.util.List<byte[]> frames, Object requester) {
            this.frames = frames;
            this.requester = requester;
        }
    }
    private final java.util.Map<java.nio.ByteBuffer, KeptAnswer> keptAnswers = new java.util.HashMap<>();
    private final java.util.Map<java.nio.ByteBuffer, KeptDisplay> keptDisplays = new java.util.HashMap<>();
    private final java.util.Map<Integer, Replay> replays = new java.util.HashMap<>();
    /** Per NET-ID the display read that is coming in from the PLC right now: its opening request and the blocks so far. */
    private final java.util.Map<Integer, java.util.List<byte[]>> recordings = new java.util.HashMap<>();
    private final java.util.Map<Integer, java.nio.ByteBuffer> recordingKeys = new java.util.HashMap<>();
    private final java.util.Map<Integer, Object> recordingSources = new java.util.HashMap<>();
    /** The requester of PlcDock's own requests (console, explorer, live view, API); external clients bring their own. */
    private static final Object OWN_REQUESTS = new Object();

    public EasyProtocol(SerialTransport transport) {
        this.transport = Objects.requireNonNull(transport, "transport");
    }

    /** Checks that the attached device responds to the read-only identification request. */
    public synchronized int identify() throws IOException {
        if (directDeviceCode == 0) {
            // Wait for the port to settle before the first identification request.
            long remaining = TimeUnit.MILLISECONDS.toNanos(505) - (System.nanoTime() - openedNanos);
            pause(remaining);
            directDeviceCode = probe(0);
        }
        return directDeviceCode;
    }

    public synchronized Clock readClock(int netId) throws IOException {
        boolean alternateClock = deviceFor(netId).directCode() == 0x3000;
        byte[] fields = request(netId, alternateClock ? 0x95 : 0x1b, 0);
        if (alternateClock && fields.length == 7) {
            return new Clock(unsigned(fields[1]), unsigned(fields[2]), unsigned(fields[3]),
                    unsigned(fields[5]), unsigned(fields[6]));
        }
        if (!alternateClock && fields.length == 5) {
            return new Clock(unsigned(fields[4]), unsigned(fields[3]), unsigned(fields[2]),
                    unsigned(fields[0]), unsigned(fields[1]));
        }
        throw new IOException("Unexpected EASY clock response length: " + fields.length);
    }

    /** Reads the packed bit-marker image (object 4). */
    public synchronized byte[] readMarkerBits(int netId) throws IOException {
        Device device = deviceFor(netId);
        if (device.directCode() == 0x3000) {
            return requireMarkerBytes(request(netId, 0x86, 0), 2);
        }

        return readMarkerBits(device, netId);
    }

    private int markerImageSize(int netId) throws IOException {
        try {
            return request(netId, 4, 0x7f).length == 1 ? 16 : 12;
        } catch (DeviceException unsupportedMarker) {
            return 12;
        }
    }

    private byte[] readMarkerBits(Device device, int netId) throws IOException {
        int size = markerImageSize(netId);
        // Older nodes read their marker memory through the unencoded address zero.
        int argument = device.nodeCode() == 1 ? 0 : (size / 4) << 9;
        return requireMarkerBytes(request(netId, 0x0a, argument), size);
    }

    private static byte[] requireMarkerBytes(byte[] value, int expected) throws IOException {
        if (value.length < expected) {
            throw new IOException("Incomplete EASY marker response: expected " + expected + " bytes, got " + value.length);
        }
        return Arrays.copyOf(value, expected);
    }

    public synchronized int readObjectValue(int netId, int object, int index) throws IOException {
        Device device = deviceFor(netId);
        byte[] value = readObjectBytes(device, netId, object, index);
        return (int) littleEndianValue(value, 0, Math.min(Integer.BYTES, value.length));
    }

    private byte[] readObjectBytes(Device device, int netId, int object, int index) throws IOException {
        int command = object;
        int argument = 0;
        if (device.directCode() == 0x3000) {
            command = switch (object) {
                case 0 -> 0x84;
                case 1 -> 0x85;
                case 2 -> 0x88;
                case 3 -> 0x89;
                case 4 -> 0x86;
                case 5 -> 0x8a;
                case 16 -> 0x87;
                default -> throw new IllegalArgumentException("Object type is not implemented for this EASY device");
            };
        } else {
            switch (object) {
                case 0, 1, 2, 3, 5, 8 -> { }
                case 6, 7, 9, 11, 12 -> argument = requireIndex(index, 1, 8);
                case 10 -> argument = 4 * (requireIndex(index, 1, 128) - 1);
                case 13 -> command = 0x2a;
                case 14 -> command = 0x13;
                case 15 -> command = 0x87;
                case 17 -> {
                    if (device.nodeCode() == 1) {
                        throw new IllegalArgumentException("Marker byte reads are not implemented for this EASY device");
                    }
                    command = 0x0a;
                    argument = requireIndex(index, 1, 512) - 1;
                }
                default -> throw new IllegalArgumentException("Object type is not implemented for this EASY device");
            }
        }
        byte[] value = request(netId, command, argument);
        if (value.length == 0) {
            throw new IOException("Empty EASY object response");
        }
        return value;
    }

    public record ObjectSample(int index, long value) {}

    /** Read one station's process-image type at its device-specific capacity. */
    public synchronized List<ObjectSample> scanObject(int netId, int object) throws IOException {
        Device device = deviceFor(netId);
        if (object == 4) {
            byte[] image = device.directCode() == 0x3000
                    ? requireMarkerBytes(request(netId, 0x86, 0), 2)
                    : readMarkerBits(device, netId);
            return bitSamples(image, image.length * 8, 0);
        }
        if (object == 10 || object == 17) {
            if (device.directCode() == 0x3000) {
                throw new IllegalArgumentException("Marker memory scan is not supported for this EASY device");
            }
            int unit = object == 10 ? 4 : 1;
            int limit = markerImageSize(netId) * 32 / unit;
            List<ObjectSample> values = new ArrayList<>();
            for (int index = 1; index <= limit;) {
                byte[] image;
                try {
                    image = readObjectBytes(device, netId, object, index);
                } catch (DeviceException endOfMemory) {
                    if (values.isEmpty()) throw endOfMemory;
                    break;
                }
                int count = Math.min(image.length / unit, limit - index + 1);
                if (count == 0) throw new IOException("Incomplete EASY marker value");
                for (int i = 0; i < count; i++) {
                    values.add(new ObjectSample(index++, littleEndianValue(image, i * unit, unit)));
                }
            }
            return values;
        }
        if (netId == 0 && (object == 11 || object == 12) && device.directCode() != 0x3000) {
            // The vendor software reads all 256 network bits of the directly attached controller with one telegram
            // (command 11 or 12, argument 0, 32 bytes; capture of 2026-12-01). The per-peer reads below are refused by it.
            byte[] image = request(netId, object, 0);
            if (image.length == 32) {
                return bitSamples(image, 256, 0);
            }
        }
        if (object == 13 && device.directCode() != 0x3000) {
            // Diagnostic bits ID1 to ID16: command 0x0d, argument 0, four bytes (capture of 2026-12-01: 0x7c = ID3 to ID7 set).
            // Command 0x2a, which the vendor software also tries first, is answered with error 6 there.
            byte[] image;
            try {
                image = request(netId, 0x0d, 0);
            } catch (DeviceException unsupported) {
                image = readObjectBytes(device, netId, 13, 1);
            }
            return bitSamples(image, 16, 0);
        }
        if (object == 6 || object == 7 || object == 11 || object == 12) {
            if (device.directCode() == 0x3000) {
                throw new IllegalArgumentException("Network objects are not supported for this EASY device");
            }
            List<ObjectSample> values = new ArrayList<>();
            for (int peer = 1; peer <= 8; peer++) {
                try {
                    byte[] image = readObjectBytes(device, netId, object, peer);
                    if (object == 6 || object == 7) {
                        values.add(new ObjectSample(peer, littleEndianValue(image, 0, Math.min(4, image.length))));
                    } else if (image.length == 4) {
                        values.addAll(bitSamples(image, 32, (peer - 1) * 32));
                    } else if (image.length == 32 && isBinaryImage(image)) {
                        for (int i = 0; i < image.length; i++) {
                            values.add(new ObjectSample((peer - 1) * 32 + i + 1, unsigned(image[i])));
                        }
                    }
                } catch (DeviceException unavailablePeer) {
                    // A station can have data for only a subset of its peers.
                }
            }
            return values;
        }

        if (object == 18 || object == 19) {
            if (device.directCode() == 0x3000 || markerImageSize(netId) != 16) {
                throw new IllegalArgumentException("SWD image is not supported for this EASY device");
            }
            byte[] image = request(netId, object - 18, 1);
            return bitSamples(image, 128, 0);
        }

        int bitCount = switch (object) {
            case 0, 2, 13, 14, 16 -> 16;
            case 1, 3 -> 8;
            case 5 -> 4;
            case 15 -> 3;
            case 8, 9 -> 0;
            default -> throw new IllegalArgumentException("Unsupported scan object type");
        };
        byte[] image = object == 9 && device.directCode() != 0x3000
                ? request(netId, 9, 0) : readObjectBytes(device, netId, object, 1);
        if (bitCount > 0) return bitSamples(image, bitCount, 0);

        List<ObjectSample> values = new ArrayList<>();
        int words = Math.min(image.length / 2, object == 8 ? 4 : 1);
        if (words == 0) throw new IOException("Incomplete EASY analog value");
        for (int i = 0; i < words; i++) {
            values.add(new ObjectSample(i + 1, littleEndianValue(image, i * 2, 2)));
        }
        return values;
    }

    private static boolean isBinaryImage(byte[] image) {
        for (byte value : image) {
            if (unsigned(value) > 1) return false;
        }
        return true;
    }

    private static List<ObjectSample> bitSamples(byte[] image, int count, int offset) {
        List<ObjectSample> values = new ArrayList<>();
        for (int bit = 0; bit < Math.min(count, image.length * 8); bit++) {
            values.add(new ObjectSample(offset + bit + 1, (image[bit / 8] >>> (bit % 8)) & 1));
        }
        return values;
    }

    private static long littleEndianValue(byte[] bytes, int offset, int length) {
        long result = 0;
        for (int i = length - 1; i >= 0; i--) {
            result = (result << 8) | unsigned(bytes[offset + i]);
        }
        return result;
    }

    /**
     * Writes object data (markers, outputs): the command and argument depend on the device family,
     * the telegram carries the data bytes behind the argument and uses request mode 1.
     *
     * @param data the bytes to write; objects 4 and 16 take exactly one byte, objects 10 and 17 one to 80
     */
    public synchronized void writeObjectValue(int netId, int object, int index, byte[] data) throws IOException {
        Device device = deviceFor(netId);
        int command;
        int argument;
        int length = 1;
        if (device.directCode() == 0x3000) {
            // 0x3000 family: bit marker M, N and marker bytes, index 1..16, always one byte
            command = switch (object) {
                case 4 -> 0x86;
                case 16 -> 0x87;
                case 10, 17 -> 0x0a;
                default -> throw new IllegalArgumentException("Object type cannot be written on this EASY device");
            };
            argument = requireIndex(index, 1, 16) - 1;
        } else {
            switch (object) {
                case 4 -> {
                    command = 4;
                    argument = requireIndex(index, 1, 128) - 1;
                }
                case 10 -> {
                    command = 10;
                    argument = 4 * (requireIndex(index, 1, 128) - 1);
                    length = data.length;
                }
                case 16 -> {
                    command = 0x87;
                    argument = requireIndex(index, 1, 16) - 1;
                }
                case 17 -> {
                    if (device.nodeCode() == 1) {
                        throw new IllegalArgumentException("Marker byte writes are not implemented for this EASY device");
                    }
                    command = 0x0a;
                    argument = requireIndex(index, 1, 512) - 1;
                    length = data.length;
                }
                default -> throw new IllegalArgumentException("Object type cannot be written on this EASY device");
            }
        }
        if (object == 10 || object == 17) {
            if (device.directCode() != 0x3000 && (length < 1 || length > 80)) {
                throw new IllegalArgumentException("Length must be between 1 and 80");
            }
        }
        if (data.length < length) {
            throw new IllegalArgumentException("Data is shorter than the length");
        }
        request(WRITE_MODE, netId, command, argument, Arrays.copyOf(data, length), 0);
    }

    /** Start_Program and Stop_Program: command-only telegrams. */
    public synchronized void startProgram(int netId) throws IOException {
        programControl(netId, true);
    }

    public synchronized void stopProgram(int netId) throws IOException {
        programControl(netId, false);
    }

    private void programControl(int netId, boolean start) throws IOException {
        Device device = deviceFor(netId);
        if (device.directCode() == 0x3000) {
            command(netId, 0x84);
            pause(TimeUnit.MILLISECONDS.toNanos(200));
            command(netId, start ? 0x81 : 0x80);
            return;
        }
        int code = start ? 1 : 0;
        try {
            command(netId, code);
        } catch (DeviceException rejection) {
            if (rejection.code() != 0x85) {
                throw rejection;
            }
            // 0x85: the device wants command 0x13 first; its answer is ignored, then the command is repeated
            try {
                command(netId, 0x13);
            } catch (DeviceException ignored) {
                // the answer is not used
            }
            pause(TimeUnit.MILLISECONDS.toNanos(200));
            command(netId, code);
        }
    }

    /** Lock_Device. */
    public synchronized void lockDevice(int netId) throws IOException {
        command(netId, deviceFor(netId).directCode() == 0x3000 ? 0x86 : 0x16);
    }

    /**
     * Unlock_Device. The password is four decimal digits (0x3000 family, value 1-9999) or six
     * hexadecimal digits (others, value 1-0x999999). The telegram interleaves the password with a random value,
     * two bits per output bit pair, so the password never travels in clear.
     */
    public synchronized void unlockDevice(int netId, String password) throws IOException {
        Device device = deviceFor(netId);
        boolean alternate = device.directCode() == 0x3000;
        int digits = alternate ? 4 : 6;
        if (password == null || password.length() != digits) {
            throw new IllegalArgumentException("Password must have " + digits + " digits");
        }
        long value;
        try {
            value = Long.parseLong(password, alternate ? 10 : 16);
        } catch (NumberFormatException invalid) {
            throw new IllegalArgumentException("Password contains invalid characters");
        }
        if (password.startsWith("+") || password.startsWith("-") || value < 1 || value > (alternate ? 9999 : 0x999999)) {
            throw new IllegalArgumentException("Password is out of range");
        }
        int nonce = RANDOM.nextInt();
        int scrambled = (int) value ^ nonce;
        int width = alternate ? 4 : 8;
        byte[] telegram = new byte[width];
        int valueMask = 0x80;
        int nonceMask = 0x40;
        int bit = 1;
        for (int round = 0; round < 4; round++) {
            for (int i = 0; i < width; i++, bit <<= 1) {
                if ((scrambled & bit) != 0) {
                    telegram[i] |= (byte) valueMask;
                }
                if ((nonce & bit) != 0) {
                    telegram[width - 1 - i] |= (byte) nonceMask;
                }
            }
            valueMask >>= 2;
            nonceMask >>= 2;
        }
        try {
            request(WRITE_MODE, netId, alternate ? 0x97 : 0x25, 0, telegram, 0);
        } catch (DeviceException rejection) {
            if (rejection.code() == (alternate ? 0x10 : 0x67)) {
                pause(TimeUnit.SECONDS.toNanos(5)); // pause after a wrong password
            }
            throw rejection;
        }
    }

    /** Write_Clock. Year is two digits (2000-2099 is accepted and reduced). */
    public synchronized void writeClock(int netId, int year, int month, int day, int hour, int minute)
            throws IOException {
        if (year >= 2000 && year <= 2099) {
            year -= 2000;
        }
        requireRange("Year", year, 0, 99);
        requireRange("Month", month, 1, 12);
        requireRange("Day", day, 1, 31);
        requireRange("Hour", hour, 0, 23);
        requireRange("Minute", minute, 0, 59);
        Device device = deviceFor(netId);
        if (device.directCode() == 0x3000) {
            request(WRITE_MODE, netId, 0x95, 0, new byte[] {(byte) (year & 0xff), (byte) (month & 0xff), (byte) (day & 0xff), (byte) (hour & 0xff),
                    (byte) (minute & 0xff)}, 0);
        } else {
            request(WRITE_MODE, netId, 0x1b, 0, new byte[] {(byte) (hour & 0xff), (byte) (minute & 0xff), (byte) (day & 0xff), (byte) (month & 0xff),
                    (byte) (year & 0xff)}, 0);
        }
    }

    /** Read_Channel_YearTimeSwitch. */
    public synchronized YearSwitch readYearTimeSwitch(int netId, int index, int channel) throws IOException {
        requireSwitch(index, channel);
        Device device = deviceFor(netId);
        long word;
        if (device.directCode() == 0x3000) {
            byte[] data = request(READ_MODE, netId, 0xa2, index - 1, new byte[0], 0);
            requireFunctionBlock(data);
            word = dword(data, 2 + channel * 4, 0x12);
        } else {
            word = dword(readSwitch(netId, YEAR_SWITCH_ARGUMENT | index), 8 + channel * 4, 0x18);
        }
        return new YearSwitch((int) (word >>> 9) & 0x7f, (int) (word >>> 5) & 0xf, (int) word & 0x1f,
                (int) (word >>> 25) & 0x7f, (int) (word >>> 21) & 0xf, (int) (word >>> 16) & 0x1f);
    }

    /** Write_Channel_YearTimeSwitch. */
    public synchronized void writeYearTimeSwitch(int netId, int index, int channel, YearSwitch value)
            throws IOException {
        requireSwitch(index, channel);
        requireRange("Year", value.onYear(), 0, 99);
        requireRange("Month", value.onMonth(), 0, 12);
        requireRange("Day", value.onDay(), 0, 31);
        requireRange("Year", value.offYear(), 0, 99);
        requireRange("Month", value.offMonth(), 0, 12);
        requireRange("Day", value.offDay(), 0, 31);
        Device device = deviceFor(netId);
        int word = value.onDay() | value.onMonth() << 5 | value.onYear() << 9
                | value.offDay() << 16 | value.offMonth() << 21 | value.offYear() << 25;
        if (device.directCode() == 0x3000) {
            requireFunctionBlock(request(READ_MODE, netId, 0xa2, index - 1, new byte[0], 0));
            int tag = (channel + 1) << 4;
            request(WRITE_MODE, netId, 0xa2, index - 1,
                    new byte[] {(byte) (tag | 1), (byte) word, (byte) (word >>> 8)}, 0);
            request(WRITE_MODE, netId, 0xa2, index - 1,
                    new byte[] {(byte) (tag | 2), (byte) (word >>> 16), (byte) (word >>> 24)}, 0);
        } else {
            writeSwitch(netId, YEAR_SWITCH_ARGUMENT | index, channel, word);
        }
    }

    /** Read_Channel_7DayTimeSwitch. Values the device did not set come back as 255. */
    public synchronized DaySwitch readDayTimeSwitch(int netId, int index, int channel) throws IOException {
        requireSwitch(index, channel);
        Device device = deviceFor(netId);
        if (device.directCode() == 0x3000) {
            byte[] data = request(READ_MODE, netId, 0xa1, index - 1, new byte[0], 0);
            requireFunctionBlock(data);
            int base = 2 + channel * 6;
            if (data.length < 0x1a) {
                throw new IOException("Internal error: short EASY response");
            }
            int on = unsigned(data[base + 2]) | unsigned(data[base + 3]) << 8;
            int off = unsigned(data[base + 4]) | unsigned(data[base + 5]) << 8;
            return new DaySwitch(unsigned(data[base]) == 0 ? UNSET : unsigned(data[base]) - 1,
                    unsigned(data[base + 1]) == 0 ? UNSET : unsigned(data[base + 1]) - 1,
                    on < NO_MINUTES ? on / 60 : UNSET, on < NO_MINUTES ? on % 60 : UNSET,
                    off < NO_MINUTES ? off / 60 : UNSET, off < NO_MINUTES ? off % 60 : UNSET);
        }
        long word = dword(readSwitch(netId, DAY_SWITCH_ARGUMENT | index), 8 + channel * 4, 0x18);
        return new DaySwitch(limit((int) (word >>> 11) & 0x1f, 6), limit((int) (word >>> 27) & 0x1f, 6),
                limit((int) (word >>> 6) & 0x1f, 23), limit((int) word & 0x3f, 59),
                limit((int) (word >>> 22) & 0x1f, 23), limit((int) (word >>> 16) & 0x3f, 59));
    }

    /** Write_Channel_7DayTimeSwitch. 255 means "not set". */
    public synchronized void writeDayTimeSwitch(int netId, int index, int channel, DaySwitch input)
            throws IOException {
        requireSwitch(index, channel);
        int day1 = limitInput(input.day1(), 6);
        int day2 = limitInput(input.day2(), 6);
        int onHour = limitInput(input.onHour(), 23);
        int onMinute = limitInput(input.onMinute(), 59);
        int offHour = limitInput(input.offHour(), 23);
        int offMinute = limitInput(input.offMinute(), 59);
        boolean consistent = (onHour == UNSET) == (onMinute == UNSET) && (offHour == UNSET) == (offMinute == UNSET)
                && (day1 != UNSET || day2 == UNSET && onHour == UNSET && offHour == UNSET);
        if (!consistent) {
            throw new IllegalArgumentException("Inconsistent time switch values");
        }
        Device device = deviceFor(netId);
        if (device.directCode() == 0x3000) {
            requireFunctionBlock(request(READ_MODE, netId, 0xa1, index - 1, new byte[0], 0));
            int on = onHour == UNSET ? NO_MINUTES : onHour * 60 + onMinute;
            int off = offHour == UNSET ? NO_MINUTES : offHour * 60 + offMinute;
            int tag = (channel + 1) << 4;
            int argument = index - 1;
            request(WRITE_MODE, netId, 0xa1, argument,
                    new byte[] {(byte) (tag | 1), (byte) (day1 == UNSET ? 0 : day1 + 1)}, 0);
            request(WRITE_MODE, netId, 0xa1, argument,
                    new byte[] {(byte) (tag | 2), (byte) (day2 == UNSET ? 0 : day2 + 1)}, 0);
            request(WRITE_MODE, netId, 0xa1, argument, new byte[] {(byte) (tag | 3), (byte) on, (byte) (on >>> 8)}, 0);
            request(WRITE_MODE, netId, 0xa1, argument, new byte[] {(byte) (tag | 4), (byte) off, (byte) (off >>> 8)}, 0);
        } else {
            int word = (onMinute & 0x3f) | (onHour & 0x1f) << 6 | (day1 & 0x1f) << 11
                    | (offMinute & 0x3f) << 16 | (offHour & 0x1f) << 22 | (day2 & 0x1f) << 27;
            writeSwitch(netId, DAY_SWITCH_ARGUMENT | index, channel, word);
        }
    }

    private byte[] readSwitch(int netId, int argument) throws IOException {
        try {
            return request(READ_MODE, netId, 0x10, argument, new byte[0], 0);
        } catch (DeviceException rejection) {
            if (rejection.code() == 0x40 || rejection.code() == 0x41) {
                throw new EasyException(12, "Function block does not exist");
            }
            throw rejection;
        }
    }

    private void writeSwitch(int netId, int argument, int channel, int word) throws IOException {
        byte[] data = {1, (byte) (channel + 2), (byte) word, (byte) (word >>> 8), (byte) (word >>> 16),
                (byte) (word >>> 24)};
        try {
            request(WRITE_MODE, netId, 0x10, argument, data, 0);
        } catch (DeviceException rejection) {
            int code = rejection.code();
            if (code == 0x40 || code == 0x41) {
                throw new EasyException(12, "Function block does not exist");
            }
            if (code >= 0x42 && code <= 0x47) {
                throw new EasyException(13, "Function block has no constant parameter");
            }
            throw rejection;
        }
    }

    private static void requireFunctionBlock(byte[] data) throws EasyException {
        if (data.length == 0 || (data[0] & 0x10) == 0) {
            throw new EasyException(12, "Function block does not exist");
        }
    }

    private static long dword(byte[] data, int offset, int expected) throws IOException {
        if (data.length < expected) {
            throw new IOException("Internal error: short EASY response");
        }
        return unsigned(data[offset]) | unsigned(data[offset + 1]) << 8 | unsigned(data[offset + 2]) << 16
                | (long) unsigned(data[offset + 3]) << 24;
    }

    private static int limit(int value, int maximum) {
        return value > maximum ? UNSET : value;
    }

    private static int limitInput(int value, int maximum) {
        if (value < 0 || value > 255) {
            throw new IllegalArgumentException("Values must be between 0 and 255");
        }
        return value > maximum ? UNSET : value;
    }

    private static void requireSwitch(int index, int channel) {
        requireRange("Index", index, 1, 255);
        requireRange("Channel", channel, 0, 3);
    }

    private static void requireRange(String name, int value, int min, int max) {
        if (value < min || value > max) {
            throw new IllegalArgumentException(name + " must be between " + min + " and " + max);
        }
    }

    private void command(int netId, int command) throws IOException {
        request(COMMAND_MODE, netId, command, 0, new byte[0], 0);
    }

    /**
     * The controller display: its lines, the size, the header bytes and the blink flag. Size and blink come from the
     * header and are readings of one capture (NT1, 4 lines of 16 characters), see {@link #readDisplay}. {@code raw} is
     * the unchanged data after the header as hex (character and attribute bytes of every cell and any bytes beyond), so
     * a screen with symbols or graphics can be inspected; how the controller encodes those is not known.
     */
    public record DisplayImage(List<String> lines, int columns, int rows, boolean blink, String header, String raw) { }

    /**
     * Reads the display like the vendor software does (capture of 2026-12-01, assumption: not part of the DLL): command
     * 0x0e opens the display, a read of 0x0e answers the first characters with a continuation, mode 4 with argument
     * 0x8000 fetches the rest, command 0x0f closes it. The characters are UTF-16LE.
     *
     * <p>The 12 header bytes of the first answer, as seen on a controller with a 4 x 16 display: byte 0 = 15 (readings:
     * columns - 1), byte 6 = 3 (rows - 1), byte 7 counts 0 to 2 per read, byte 8 alternates 0 and 1 with the period of
     * the blinking clock colon (reading: the blink phase), the others are constant and not understood. Columns times rows
     * matches the 64 characters of the two answers; where it does not, the characters are not split into lines.
     */
    public synchronized DisplayImage readDisplay(int netId) throws IOException {
        command(netId, 0x0e);
        try {
            byte[] first = exchange(READ_MODE, netId, 0x0e, 0, new byte[0], 0);
            List<byte[]> more = new ArrayList<>();
            // Continuation count of the answer: 1 = one more block follows (seen on a 64 character display). More blocks
            // for larger displays are assumed to be fetched the same way, with the argument 0x8000 (not observed).
            byte[] frame = first;
            for (int blocks = 1; frame[3] != 0; blocks++) {
                if (blocks >= DISPLAY_MAX_BLOCKS) {
                    throw new IOException("EASY display answer has too many blocks");
                }
                frame = exchange(DISPLAY_CONTINUATION_MODE, netId, 0x0e, 0x8000, new byte[0], 0);
                more.add(frame);
            }
            return parseDisplay(first, more);
        } finally {
            command(netId, 0x0f);
        }
    }

    /**
     * Presses a key of the device: command 0x0f in write mode with the key code as the only data byte (capture of 2026-12-01,
     * vendor software on NET-ID 8, one telegram per press). Captured codes, from the order of the presses: 2 up, 3 down,
     * 5 ESC, 6 OK. The codes 1 left, 4 right, 7 DEL, 8 ALT, 9 DEL+ALT and 10 star (MFD) are defined in
     * static/data/display-layouts.json. Not part of the DLL.
     */
    public synchronized void pressKey(int netId, int code, boolean openDisplay) throws IOException {
        // The device answers a key without an open display with error 0x31 (seen on NET-ID 1 after the display was closed).
        // The vendor software keeps the display open while it sends keys, so the key goes between open and close, unless
        // the display is already open for another client (openDisplay false).
        if (openDisplay) {
            command(netId, 0x0e);
        }
        try {
            request(WRITE_MODE, netId, 0x0f, 0, new byte[] {(byte) (code & 0xff)}, 0);
        } finally {
            if (openDisplay) {
                command(netId, 0x0f);
            }
        }
    }

    /** Operating system version of a device as the vendor software shows it (capture of 2026-12-01, command 0x16; not part of the DLL). */
    public record DeviceInfo(String version, int code, String data) { }

    /**
     * Reads the device information: command 0x16 (read, argument 0). In the answer the text "1.21" follows two length bytes,
     * then comes the build number as a 16 bit value (0x0137 = 311): the vendor software shows V1.21.311. The first two
     * bytes are the device code (52 = EASY 819-AC-RC on the three stations of the capture, the same code as in the device
     * table of the E60 files); the other bytes are not decoded and are returned as hex.
     */
    public synchronized DeviceInfo readDeviceInfo(int netId) throws IOException {
        return parseDeviceInfo(exchange(READ_MODE, netId, 0x16, 0, new byte[0], 0));
    }

    public static DeviceInfo parseDeviceInfo(byte[] frame) throws IOException {
        if (frame.length < 14) {
            throw new IOException("Unexpected EASY device information");
        }
        String text = new String(frame, 6, 4, java.nio.charset.StandardCharsets.US_ASCII);
        if (!text.matches("\\d\\.\\d\\d")) {
            throw new IOException("Unexpected EASY device information");
        }
        int build = unsigned(frame[10]) | unsigned(frame[11]) << 8;
        int code = unsigned(frame[4]) | unsigned(frame[5]) << 8;
        return new DeviceInfo("V" + text + "." + build, code, HexFormat.of().formatHex(frame, 4, frame.length - 2));
    }

    /** Builds the display from the first answer frame of a 0x0e read and the continuation frames (also used for frames seen in a shared session). */
    public static DisplayImage parseDisplay(byte[] first, List<byte[]> more) throws IOException {
        if (first.length - 6 < DISPLAY_HEADER) {
            throw new IOException("Unexpected EASY display response");
        }
        StringBuilder text = new StringBuilder();
        StringBuilder raw = new StringBuilder();
        appendDisplayText(text, first, 4 + DISPLAY_HEADER, first.length - 2);
        raw.append(HexFormat.of().formatHex(first, 4 + DISPLAY_HEADER, first.length - 2));
        for (byte[] frame : more) {
            appendDisplayText(text, frame, 4, frame.length - 2);
            raw.append(HexFormat.of().formatHex(frame, 4, frame.length - 2));
        }
        int columns = unsigned(first[4]) + 1;
        int rows = unsigned(first[10]) + 1;
        if (columns * rows != text.length()) {
            columns = text.length();
            rows = 1;
        }
        List<String> lines = new ArrayList<>();
        for (int line = 0; line < rows; line++) {
            lines.add(text.substring(line * columns, (line + 1) * columns));
        }
        return new DisplayImage(lines, columns, rows, first[12] != 0,
                HexFormat.of().formatHex(first, 4, 4 + DISPLAY_HEADER), raw.toString());
    }

    /** The low byte is the character; the high byte (0 or an attribute, for example 2 at the clock colon) is dropped. */
    private static void appendDisplayText(StringBuilder text, byte[] frame, int from, int to) {
        for (int i = from; i + 1 < to; i += 2) {
            int character = unsigned(frame[i]);
            text.append(character >= 32 && character < 127 ? (char) character : ' ');
        }
    }

    private Device deviceFor(int netId) throws IOException {
        if (netId < 0 || netId > 8) {
            throw new IllegalArgumentException("NET_ID must be between 0 and 8");
        }
        int directCode = identify();
        if (directCode == 0x3000 && netId != 0) {
            throw new IllegalArgumentException("This EASY device requires NET_ID 0");
        }
        return new Device(directCode, netId == 0 ? directCode : probe(netId));
    }

    private static int requireIndex(int index, int min, int max) {
        if (index < min || index > max) {
            throw new IllegalArgumentException("Object index must be between " + min + " and " + max);
        }
        return index;
    }

    private record Device(int directCode, int nodeCode) {}

    /**
     * Identifies the device at NET-ID. An answer without the code (seen through another PlcDock that has just opened its
     * COM port) is asked for again after a pause: identification only reads, so nothing is sent twice that matters.
     */
    private int probe(int netId) throws IOException {
        for (int attempt = 1; ; attempt++) {
            try {
                return probeOnce(netId);
            } catch (IncompleteIdentification incomplete) {
                if (attempt >= IDENTIFY_ATTEMPTS) {
                    throw new IOException(incomplete.getMessage(), incomplete);
                }
                pause(TimeUnit.MILLISECONDS.toNanos(IDENTIFY_PAUSE_MILLIS * attempt));
            }
        }
    }

    private static final int IDENTIFY_ATTEMPTS = 3;
    private static final long RETRY_SETTLE_MILLIS = 300;
    private static final long IDENTIFY_PAUSE_MILLIS = 400;

    private static final class IncompleteIdentification extends IOException {
        private static final long serialVersionUID = 1L;

        IncompleteIdentification() {
            super("Incomplete EASY identification response");
        }
    }

    private int probeOnce(int netId) throws IOException {
        byte[] data;
        try {
            try {
                data = request(netId, IDENTIFY_COMMAND, 0);
            } catch (HeaderTimeout firstTimeout) {
                if (netId != 0) {
                    throw firstTimeout;
                }
                pause(TimeUnit.MILLISECONDS.toNanos(500));
                try {
                    data = request(netId, IDENTIFY_COMMAND, 0, RETRY_FLAG);
                } catch (IOException secondFailure) {
                    secondFailure.addSuppressed(firstTimeout);
                    throw secondFailure;
                }
                // The first request may still be answered: let that answer arrive, the next request discards it.
                pause(TimeUnit.MILLISECONDS.toNanos(RETRY_SETTLE_MILLIS));
            }
        } catch (DeviceException failure) {
            if (failure.code() == 6) {
                return 1;
            }
            throw failure;
        }
        if (data.length < 2) {
            throw new IncompleteIdentification();
        }
        int code = unsigned(data[0]) | unsigned(data[1]) << 8;
        if (code == 0) {
            throw new IOException("Empty EASY device identification");
        }
        return code;
    }

    private byte[] request(int netId, int command, int argument) throws IOException {
        return request(netId, command, argument, 0);
    }

    private byte[] request(int netId, int command, int argument, int flags) throws IOException {
        return request(READ_MODE, netId, command, argument, new byte[0], flags);
    }

    /**
     * Frame layout: 0x45, length (7 plus data), mode in bits 5-7 and NET_ID in bits 0-3 of the
     * third byte, continuation count, command, argument (little endian), data, CRC-16 over bytes 1 to length-1.
     */
    private byte[] request(int mode, int netId, int command, int argument, byte[] payload, int flags)
            throws IOException {
        byte[] frame = exchange(mode, netId, command, argument, payload, flags);
        if (frame[3] != 0) {
            throw new IOException("EASY continuation response is not supported for this operation");
        }
        return Arrays.copyOfRange(frame, 4, frame.length - 2);
    }

    /** One request and its complete, checked response frame (the continuation count at index 3 is left to the caller). */
    private byte[] exchange(int mode, int netId, int command, int argument, byte[] payload, int flags)
            throws IOException {
        boolean withArgument = mode != COMMAND_MODE;
        int frameLength = (withArgument ? 7 : 5) + payload.length;
        byte[] request = new byte[frameLength + 2];
        request[0] = 0x45;
        request[1] = (byte) (frameLength & 0xff);
        request[2] = (byte) ((mode << 5 | netId | flags) & 0xff);
        request[4] = (byte) (command & 0xff);
        if (withArgument) {
            request[5] = (byte) (argument & 0xff);
            request[6] = (byte) ((argument >>> 8) & 0xff);
        }
        System.arraycopy(payload, 0, request, frameLength - payload.length, payload.length);
        int check = checksum(request, 1, frameLength - 1);
        request[frameLength] = (byte) check;
        request[frameLength + 1] = (byte) (check >>> 8);
        byte[] kept = keptAnswer(request, OWN_REQUESTS);
        if (kept != null) {
            return kept;
        }
        beforeSending(request);
        // Nothing may be waiting here. A late answer to an earlier request (slow COM port at the far end, a repeated
        // request) would be read as the answer to this one, and every answer after it would stay one behind.
        transport.discardPending();
        transport.write(request, 0, request.length);

        byte[] header = readResponseHeader();
        int length = unsigned(header[1]);
        byte[] frame = Arrays.copyOf(header, length + 2);
        readExactly(frame, 2, length);
        int receivedCheck = unsigned(frame[length]) | unsigned(frame[length + 1]) << 8;
        if (checksum(frame, 1, length - 1) != receivedCheck) {
            throw new IOException("Invalid EASY response checksum");
        }
        if (frame[2] != 0) {
            throw new DeviceException(unsigned(frame[4]));
        }
        keepAnswer(request, frame, OWN_REQUESTS);
        return frame;
    }

    private static int modeOf(byte[] request) {
        return (request[2] & 0xff) >> 5;
    }

    /** The display session belongs to the NET-ID; the directly attached controller is NET-ID 0 for some clients and 1 for PlcDock. */
    private static int displaySlot(byte[] request) {
        int net = request[2] & 0x0f;
        return net == 0 ? 1 : net;
    }

    /** The key of a display read: the request without its NET-ID spelling and checksum, so NET-ID 0 and 1 share one. */
    private static java.nio.ByteBuffer displayKey(byte[] request) {
        byte[] key = new byte[request.length - 4];
        key[0] = request[1];
        key[1] = (byte) ((request[2] & 0xf0) | displaySlot(request));
        System.arraycopy(request, 4, key, 2, request.length - 6);
        return java.nio.ByteBuffer.wrap(key);
    }

    private static boolean displayOpen(byte[] request) {
        return modeOf(request) == READ_MODE && unsigned(request[4]) == DISPLAY_OPEN_COMMAND;
    }

    /** The request is one that the kept answers may serve: it is long enough, not a retry and not the identification. */
    private static boolean keepable(byte[] request) {
        return request.length >= 7 && (request[2] & RETRY_FLAG) == 0 && unsigned(request[4]) != IDENTIFY_COMMAND;
    }

    /**
     * The answer kept for this request, or null (a copy: callers may change it). A plain read is answered by its bytes.
     * A display read is answered as a whole: the opening request gets the first block of a recent read of the same
     * display, and the continuation requests that follow get the next blocks, as the PLC would hand them out.
     */
    private byte[] keptAnswer(byte[] request, Object who) {
        if (READ_CACHE_NANOS <= 0 || !keepable(request)) {
            return null;
        }
        int mode = modeOf(request);
        int net = displaySlot(request);
        if (mode == DISPLAY_CONTINUATION_MODE) {
            Replay replay = replays.get(net);
            if (replay == null || !java.util.Objects.equals(replay.requester, who)) {
                return null;
            }
            byte[] frame = replay.frames.get(replay.next++).clone();
            if (replay.next >= replay.frames.size()) {
                replays.remove(net);
            }
            return frame;
        }
        if (mode != READ_MODE) {
            return null;
        }
        if (displayOpen(request)) {
            java.nio.ByteBuffer shown = displayKey(request);
            KeptDisplay found = keptDisplays.get(shown);
            if (found == null) {
                return null;
            }
            if (System.nanoTime() - found.nanos() > READ_CACHE_NANOS) {
                keptDisplays.remove(shown);
                return null;
            }
            if (!found.seen().add(who)) {
                return null;
            }
            if (found.frames().size() > 1) {
                replays.put(net, new Replay(found.frames(), who));
            } else {
                replays.remove(net);
            }
            return found.frames().get(0).clone();
        }
        java.nio.ByteBuffer key = java.nio.ByteBuffer.wrap(request);
        KeptAnswer found = keptAnswers.get(key);
        if (found == null) {
            return null;
        }
        if (System.nanoTime() - found.nanos() > READ_CACHE_NANOS) {
            keptAnswers.remove(key);
            return null;
        }
        if (!found.seen().add(who)) {
            return null;
        }
        return found.frame().clone();
    }

    /** Keeps the answer of the PLC to a read request (only successful ones, with a valid frame). */
    private void keepAnswer(byte[] request, byte[] frame, Object who) {
        if (READ_CACHE_NANOS <= 0 || !keepable(request) || frame.length < 6 || frame[2] != 0) {
            return;
        }
        int mode = modeOf(request);
        int net = displaySlot(request);
        if (mode == DISPLAY_CONTINUATION_MODE) {
            java.util.List<byte[]> blocks = recordings.get(net);
            if (blocks != null) {
                blocks.add(frame.clone());
                if (frame[3] == 0) {
                    finishDisplay(net);
                } else if (blocks.size() > DISPLAY_MAX_BLOCKS) {
                    recordings.remove(net);
                    recordingKeys.remove(net);
                    recordingSources.remove(net);
                }
            }
            return;
        }
        if (mode != READ_MODE) {
            return;
        }
        if (displayOpen(request)) {
            java.util.List<byte[]> blocks = new ArrayList<>();
            blocks.add(frame.clone());
            recordings.put(net, blocks);
            recordingKeys.put(net, displayKey(request));
            recordingSources.put(net, who);
            if (frame[3] == 0) {
                finishDisplay(net);
            }
            return;
        }
        if (keptAnswers.size() >= READ_CACHE_LIMIT) {
            keptAnswers.clear();
        }
        keptAnswers.put(java.nio.ByteBuffer.wrap(request.clone()), new KeptAnswer(frame.clone(), System.nanoTime(), new java.util.HashSet<>(java.util.List.of(who))));
    }

    private void finishDisplay(int net) {
        java.util.List<byte[]> blocks = recordings.remove(net);
        java.nio.ByteBuffer key = recordingKeys.remove(net);
        Object who = recordingSources.remove(net);
        if (blocks != null && key != null) {
            keptDisplays.put(key, new KeptDisplay(blocks, System.nanoTime(), new java.util.HashSet<>(java.util.List.of(who))));
        }
    }

    /**
     * Before a request goes to the PLC: anything that is not a read may change what a read returns, so everything kept
     * goes (opening and closing a display keep it). A display read that starts at the PLC
     * replaces the replay and the recording of its display.
     */
    private void beforeSending(byte[] request) {
        if (request.length < 5 || unsigned(request[4]) == IDENTIFY_COMMAND) {
            return;
        }
        int mode = modeOf(request);
        if (mode == DISPLAY_CONTINUATION_MODE) {
            return;
        }
        if (mode != READ_MODE) {
            // opening and closing a display are commands (mode 2) that change nothing a read returns; a key press is a
            // write with the same command number and does change the display
            int command = unsigned(request[4]);
            boolean displayCommand = mode == COMMAND_MODE && (command == DISPLAY_OPEN_COMMAND || command == DISPLAY_CLOSE_COMMAND);
            if (!displayCommand) {
                keptAnswers.clear();
                keptDisplays.clear();
                replays.clear();
                recordings.clear();
                recordingKeys.clear();
                recordingSources.clear();
            }
            return;
        }
        if (displayOpen(request)) {
            int net = displaySlot(request);
            replays.remove(net);
            recordings.remove(net);
            recordingKeys.remove(net);
            recordingSources.remove(net);
        }
    }

    /**
     * Forwards one complete request frame of another client (shared capture session) and returns the complete response
     * frame as the device sent it, or null when the device stays silent. The frame is not interpreted.
     */
    public byte[] relay(byte[] request) throws IOException {
        return relay(request, "client");
    }

    /**
     * As {@link #relay(byte[])}, for the client named {@code client}: a recent answer that another requester caused is
     * reused, the client's own earlier answers are not.
     */
    public synchronized byte[] relay(byte[] request, String client) throws IOException {
        byte[] kept = keptAnswer(request, client);
        if (kept != null) {
            return kept;
        }
        beforeSending(request);
        transport.write(request, 0, request.length);
        byte[] header;
        try {
            header = readResponseHeader();
        } catch (HeaderTimeout silent) {
            return null;
        }
        int length = unsigned(header[1]);
        byte[] frame = Arrays.copyOf(header, length + 2);
        readExactly(frame, 2, length);
        if (length >= 4 && checksum(frame, 1, length - 1) == (unsigned(frame[length]) | unsigned(frame[length + 1]) << 8)) {
            keepAnswer(request, frame, client);
        }
        return frame;
    }

    private byte[] readResponseHeader() throws IOException {
        byte[] skipped = new byte[64];
        byte[] next = new byte[1];
        int count = 0;
        int previous = -1;
        try {
            while (count < skipped.length) {
                readExactly(next, 0, 1);
                int value = unsigned(next[0]);
                if (previous == 0x65 && value >= 5 && value <= 87) {
                    return new byte[] {0x65, next[0]};
                }
                if (previous >= 0) {
                    skipped[count++] = (byte) previous;
                }
                previous = value;
            }
        } catch (SocketTimeoutException | EOFException failure) {
            int received = count;
            if (previous >= 0) {
                skipped[received++] = (byte) previous;
            }
            String leading = received == 0 ? "" : " after " + HexFormat.ofDelimiter(" ")
                    .formatHex(skipped, 0, received);
            String message = "No EASY response header" + leading + ": " + failure.getMessage();
            if (failure instanceof SocketTimeoutException) {
                throw new HeaderTimeout(message, failure);
            }
            throw new IOException(message, failure);
        }
        throw new IOException("No EASY response header within the first " + skipped.length + " bytes");
    }

    private static void pause(long nanos) throws InterruptedIOException {
        if (nanos <= 0) {
            return;
        }
        try {
            TimeUnit.NANOSECONDS.sleep(nanos);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            InterruptedIOException failure = new InterruptedIOException("Interrupted during EASY initialization");
            failure.initCause(interrupted);
            throw failure;
        }
    }

    private static final class HeaderTimeout extends IOException {
        private static final long serialVersionUID = 1L;

        HeaderTimeout(String message, Throwable cause) {
            super(message, cause);
        }
    }

    private void readExactly(byte[] bytes, int offset, int length) throws IOException {
        int end = offset + length;
        while (offset < end) {
            int count = transport.read(bytes, offset, end - offset);
            if (count < 0) {
                throw new EOFException("EASY connection closed during response");
            }
            if (count == 0) {
                throw new IOException("Serial transport read made no progress");
            }
            offset += count;
        }
    }

    static int checksum(byte[] bytes, int offset, int length) {
        int crc = 0;
        for (int i = offset; i < offset + length; i++) {
            crc ^= unsigned(bytes[i]);
            for (int bit = 0; bit < 8; bit++) {
                crc = (crc >>> 1) ^ ((crc & 1) == 0 ? 0 : 0xa001);
            }
        }
        return crc;
    }

    private static int unsigned(byte value) {
        return Byte.toUnsignedInt(value);
    }

    public record Clock(int year, int month, int day, int hour, int minute) {}

    public record YearSwitch(int onYear, int onMonth, int onDay, int offYear, int offMonth, int offDay) {}

    public record DaySwitch(int day1, int day2, int onHour, int onMinute, int offHour, int offMinute) {}

    /** Return code other than success: 2 device answered with an error, 12/13 function block problems. */
    public static class EasyException extends IOException {
        private static final long serialVersionUID = 1L;
        private final int returnCode;

        EasyException(int returnCode, String message) {
            super(message);
            this.returnCode = returnCode;
        }

        public int returnCode() {
            return returnCode;
        }
    }

    public static final class DeviceException extends EasyException {
        private static final long serialVersionUID = 1L;
        private final int code;

        DeviceException(int code) {
            super(2, "EASY device error: " + code);
            this.code = code;
        }

        public int code() {
            return code;
        }
    }
}
