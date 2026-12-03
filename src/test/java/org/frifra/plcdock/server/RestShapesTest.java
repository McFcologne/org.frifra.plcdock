package org.frifra.plcdock.server;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

class RestShapesTest {
    private final ObjectMapper json = new ObjectMapper();

    @Test
    void clockBecomesObject() {
        Map<String, Object> clock = RestShapes.clock("OK\r\n26 11 29 13 45");
        assertEquals(Map.of("year", 26, "month", 11, "day", 29, "hour", 13, "minute", 45), clock);
    }

    @Test
    void displayKeepsTheBlanksAtTheEndOfTheLastLine() {
        String text = "I ........9...  " + "     I NT1 AC P " + "DI 18:20        " + "Q .23.....  RUN|";
        Map<String, Object> display = RestShapes.display("OK\r\n16|4|1|0f0000002009030101008000|" + text);
        assertEquals(List.of("I ........9...  ", "     I NT1 AC P ", "DI 18:20        ", "Q .23.....  RUN|"),
                display.get("lines"));
        assertEquals(true, display.get("blink"));
        // blanks cut at the end of the transport text, and a trailing line break
        assertEquals(List.of("abc", "de "), RestShapes.display("OK\r\n3|2|0|00|abcde").get("lines"));
        assertEquals(List.of("abc", "def"), RestShapes.display("OK\r\n3|2|0|00|abcdef\r\n").get("lines"));
    }

    @Test
    void unsetValuesAreNull() {
        Map<String, Object> value = RestShapes.daySwitch("OK\r\n1 255 6 30 255 255");
        assertEquals(Arrays.asList(1, null), value.get("days"));
        assertEquals(Map.of("hour", 6, "minute", 30), value.get("on"));
        assertNull(value.get("off"));
    }

    @Test
    void yearSwitchBodyBecomesArguments() throws Exception {
        var body = json.readTree("{\"on\":{\"year\":26,\"month\":3,\"day\":1},\"off\":{\"year\":26,\"month\":10,\"day\":31}}");
        assertEquals(List.of("26", "3", "1", "26", "10", "31"), RestShapes.yearArguments(body));
    }

    @Test
    void daySwitchBodyUsesUnsetForMissingParts() throws Exception {
        var body = json.readTree("{\"days\":[1,null],\"on\":{\"hour\":6,\"minute\":0},\"off\":null}");
        assertEquals(List.of("1", "255", "6", "0", "255", "255"), RestShapes.dayArguments(body));
        assertThrows(IllegalArgumentException.class, () -> RestShapes.yearArguments(json.readTree("{}")));
    }

    @Test
    void connectionSeparatesParametersFromState() {
        var info = new AdapterSession.Info("Keller", 0, "192.168.1.5", 100, "ethernet", 9600, 30, 500,
                true, "connected", "keller", "", "EASY800", false);
        Map<String, Object> result = RestShapes.connection(info);
        assertEquals("Keller", result.get("name"));
        @SuppressWarnings("unchecked") Map<String, Object> parameters = (Map<String, Object>) result.get("connection");
        @SuppressWarnings("unchecked") Map<String, Object> state = (Map<String, Object>) result.get("state");
        assertEquals("192.168.1.5", parameters.get("host"));
        assertNull(parameters.get("com"));
        assertEquals(true, state.get("connected"));
        assertNull(state.get("lastError"));
    }

    @Test
    void deviceInformationNamesTheModelOfTheCode() {
        var info = RestShapes.info("OK\r\nV1.21.311|52|3400");
        org.junit.jupiter.api.Assertions.assertEquals("EASY 819-AC-RC", info.get("model"));
        org.junit.jupiter.api.Assertions.assertEquals(52, info.get("code"));
    }
}
