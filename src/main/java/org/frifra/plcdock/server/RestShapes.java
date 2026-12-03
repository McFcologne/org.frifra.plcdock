package org.frifra.plcdock.server;

import com.fasterxml.jackson.databind.JsonNode;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** JSON shapes of the REST API: the text answers of the command layer become objects, request objects become arguments. */
final class RestShapes {
    /** The device uses 255 for "not set"; the API uses null. */
    private static final int UNSET = 255;

    private RestShapes() {
    }

    /** A connection as object: what is configured (connection) apart from what is happening (state). */
    static Map<String, Object> connection(AdapterSession.Info info) {
        return connection(info, List.of());
    }

    /** A connection with the external clients that share it (the capture endpoint relays them through the adapter). */
    static Map<String, Object> connection(AdapterSession.Info info, List<String> sharedWith) {
        Map<String, Object> parameters = new LinkedHashMap<>();
        parameters.put("mode", info.mode());
        parameters.put("com", info.com() > 0 ? info.com() : null);
        parameters.put("host", info.host() == null || info.host().isEmpty() ? null : info.host());
        parameters.put("port", info.port() > 0 ? info.port() : null);
        parameters.put("baudRate", info.baudRate());
        parameters.put("idleTimeoutSeconds", info.idleTimeoutSeconds());
        parameters.put("waitingTimeMs", info.waitingTimeMs());
        Map<String, Object> state = new LinkedHashMap<>();
        state.put("connected", info.connected());
        state.put("status", info.status());
        state.put("sharedWith", sharedWith);
        state.put("lastError", info.lastError() == null || info.lastError().isEmpty() ? null : info.lastError());
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("name", info.name());
        result.put("folder", info.folder());
        result.put("type", info.type());
        result.put("mock", info.mock());
        result.put("connection", parameters);
        result.put("state", state);
        return result;
    }

    /** The text behind a leading "OK" line or word. */
    static String payload(String text) {
        String value = text.strip();
        return value.startsWith("OK") ? value.substring(2).strip() : value;
    }

    static int number(String text) {
        return ints(text, 1)[0];
    }

    private static int[] ints(String text, int count) {
        String[] parts = payload(text).split("\\s+");
        if (parts.length != count) {
            throw new IllegalArgumentException("Unexpected answer: " + text.strip());
        }
        int[] values = new int[count];
        for (int i = 0; i < count; i++) {
            values[i] = Integer.parseInt(parts[i]);
        }
        return values;
    }

    static Map<String, Object> clock(String text) {
        int[] v = ints(text, 5);
        return clock(v[0], v[1], v[2], v[3], v[4]);
    }

    static Map<String, Object> clock(int year, int month, int day, int hour, int minute) {
        Map<String, Object> clock = new LinkedHashMap<>();
        clock.put("year", year);
        clock.put("month", month);
        clock.put("day", day);
        clock.put("hour", hour);
        clock.put("minute", minute);
        return clock;
    }

    /** The answer of read_info: version|device code|data (hex). */
    static Map<String, Object> info(String text) {
        String[] parts = payload(text).split("\\|", 3);
        if (parts.length != 3) {
            throw new IllegalArgumentException("Unexpected device information: " + text);
        }
        Map<String, Object> info = new LinkedHashMap<>();
        info.put("version", parts[0]);
        int code = Integer.parseInt(parts[1]);
        info.put("code", code);
        info.put("model", DeviceTable.model(code));
        info.put("family", DeviceTable.family(code));
        info.put("layout", DisplayLayouts.layoutOf(DeviceTable.family(code)));
        info.put("data", parts[2]);
        return info;
    }

    /** The answer of read_display: columns|rows|blink|header|characters, the characters running line after line. */
    static Map<String, Object> display(String text) {
        // not payload(): it strips, and the last line may end in blanks that belong to the display
        String value = text.startsWith("OK") ? text.substring(2).replaceFirst("^\\r?\\n", "") : text;
        String[] parts = value.split("\\|", 5);
        if (parts.length != 5) {
            throw new IllegalArgumentException("Unexpected display answer: " + text);
        }
        int columns = Integer.parseInt(parts[0]);
        int rows = Integer.parseInt(parts[1]);
        if (columns < 1 || rows < 1) {
            throw new IllegalArgumentException("Unexpected display size: " + columns + " x " + rows);
        }
        int size = columns * rows;
        String characters = parts[4];
        if (characters.length() > size && characters.substring(size).isBlank()) {
            characters = characters.substring(0, size); // a line break after the text
        } else if (characters.length() < size && characters.length() + 2 >= size) {
            characters = (characters + " ".repeat(size)).substring(0, size); // trailing blanks cut by the transport
        }
        if (characters.length() != size) {
            throw new IllegalArgumentException("Unexpected display text: " + characters.length() + " characters for "
                    + columns + " x " + rows);
        }
        List<String> lines = new java.util.ArrayList<>();
        for (int row = 0; row < rows; row++) {
            lines.add(characters.substring(row * columns, (row + 1) * columns));
        }
        Map<String, Object> display = new LinkedHashMap<>();
        display.put("columns", columns);
        display.put("rows", rows);
        display.put("lines", lines);
        display.put("blink", parts[2].equals("1"));
        String[] header = parts[3].split(":", 2);
        display.put("header", header[0]);
        if (header.length == 2) {
            display.put("raw", header[1]);
        }
        return display;
    }

    static Map<String, Object> yearSwitch(String text) {
        int[] v = ints(text, 6);
        Map<String, Object> value = new LinkedHashMap<>();
        value.put("on", date(v[0], v[1], v[2]));
        value.put("off", date(v[3], v[4], v[5]));
        return value;
    }

    /** Days run from 0 (Sunday) to 6 (Saturday) as the device counts them; a missing day or time is null. */
    static Map<String, Object> daySwitch(String text) {
        int[] v = ints(text, 6);
        Map<String, Object> value = new LinkedHashMap<>();
        value.put("days", java.util.Arrays.asList(unset(v[0]), unset(v[1])));
        value.put("on", time(v[2], v[3]));
        value.put("off", time(v[4], v[5]));
        return value;
    }

    private static Map<String, Object> date(int year, int month, int day) {
        Map<String, Object> date = new LinkedHashMap<>();
        date.put("year", year);
        date.put("month", month);
        date.put("day", day);
        return date;
    }

    private static Map<String, Object> time(int hour, int minute) {
        if (hour == UNSET) {
            return null;
        }
        Map<String, Object> time = new LinkedHashMap<>();
        time.put("hour", hour);
        time.put("minute", minute);
        return time;
    }

    private static Integer unset(int value) {
        return value == UNSET ? null : value;
    }

    /** Arguments of write_channel_yeartimeswitch from {"on":{year,month,day},"off":{...}}. */
    static List<String> yearArguments(JsonNode body) {
        JsonNode on = object(body, "on");
        JsonNode off = object(body, "off");
        return List.of(field(on, "on.year", "year"), field(on, "on.month", "month"), field(on, "on.day", "day"),
                field(off, "off.year", "year"), field(off, "off.month", "month"), field(off, "off.day", "day"));
    }

    /** Arguments of write_channel_7daytimeswitch from {"days":[d1,d2],"on":{hour,minute}|null,"off":{...}|null}. */
    static List<String> dayArguments(JsonNode body) {
        JsonNode days = body.path("days");
        if (!days.isMissingNode() && !days.isNull() && !(days.isArray() && days.size() == 2)) {
            throw new IllegalArgumentException("days must be null or an array of two values");
        }
        String day1 = days.isArray() ? optional(days.get(0), "days[0]") : String.valueOf(UNSET);
        String day2 = days.isArray() ? optional(days.get(1), "days[1]") : String.valueOf(UNSET);
        JsonNode on = body.path("on");
        JsonNode off = body.path("off");
        boolean onSet = on.isObject();
        boolean offSet = off.isObject();
        return List.of(day1, day2,
                onSet ? field(on, "on.hour", "hour") : String.valueOf(UNSET),
                onSet ? field(on, "on.minute", "minute") : String.valueOf(UNSET),
                offSet ? field(off, "off.hour", "hour") : String.valueOf(UNSET),
                offSet ? field(off, "off.minute", "minute") : String.valueOf(UNSET));
    }

    private static JsonNode object(JsonNode body, String key) {
        JsonNode node = body.path(key);
        if (!node.isObject()) {
            throw new IllegalArgumentException("Required: " + key + " (object)");
        }
        return node;
    }

    private static String optional(JsonNode value, String name) {
        if (value == null || value.isNull()) {
            return String.valueOf(UNSET);
        }
        if (!value.isIntegralNumber() || !value.canConvertToInt()) {
            throw new IllegalArgumentException(name + " must be an integer or null");
        }
        return value.asText();
    }

    private static String field(JsonNode node, String name, String key) {
        JsonNode value = node.path(key);
        if (!value.isIntegralNumber() || !value.canConvertToInt()) {
            throw new IllegalArgumentException("Required: " + name + " (integer)");
        }
        return value.asText();
    }
}
