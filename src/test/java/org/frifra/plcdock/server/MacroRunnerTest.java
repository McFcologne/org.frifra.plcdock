package org.frifra.plcdock.server;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

class MacroRunnerTest {
    private static final ObjectMapper MAPPER = JsonMapper.builder().build();

    /** A light: the output 1.1.1 follows the marker 1.4.5 whenever that is pulsed, like a toggle in the PLC program. */
    private static final class Light implements MacroRunner.Plc {
        int output;
        final List<String> writes = new ArrayList<>();
        boolean follows = true;
        boolean unreadable;

        @Override
        public int read(int net, int object, int index) throws IOException {
            if (unreadable) {
                throw new IOException("adapter gone");
            }
            return object == 1 && index == 1 ? output : 0;
        }

        @Override
        public void write(int net, int object, int index, int length, String data) {
            writes.add(net + "." + object + "." + index + "/" + length + "=" + data);
            if (follows && object == 4 && index == 5 && data.contains("|")) {
                output = 1 - output;
            }
        }
    }

    private static JsonNode macro(String steps) throws Exception {
        return MAPPER.readTree("{\"name\":\"Guest room on\",\"steps\":" + steps + "}");
    }

    private static final String SWITCH_ON = """
            [{"type":"if","conditions":[{"net":1,"object":1,"index":1,"op":"==","value":0}],"otherwise":"Already on"},
             {"type":"then","actions":[{"net":1,"object":4,"index":5,"mode":"pulse","ms":10}]},
             {"type":"wait","ms":500},
             {"type":"check","conditions":[{"net":1,"object":1,"index":1,"value":1}],"success":"On","failure":"No reaction"}]""";

    private final List<Long> pauses = new ArrayList<>();

    private MacroRunner.Result run(JsonNode macro, Light light, boolean dry) {
        return new MacroRunner().run(macro, light, dry, pauses::add);
    }

    @Test
    void switchesTheLightOnWhenItIsOffAndChecksIt() throws Exception {
        var light = new Light();
        var result = run(macro(SWITCH_ON), light, false);
        assertEquals(MacroRunner.DONE, result.status());
        assertEquals("On", result.message());
        assertEquals(List.of("1.4.5/1=1|0|10"), light.writes);
        assertEquals(List.of(500L), pauses);
    }

    @Test
    void doesNothingWhenTheGuardDoesNotHold() throws Exception {
        var light = new Light();
        light.output = 1;
        var result = run(macro(SWITCH_ON), light, false);
        assertEquals(MacroRunner.SKIPPED, result.status());
        assertEquals("Already on", result.message());
        assertTrue(light.writes.isEmpty());
        assertTrue(pauses.isEmpty());
    }

    @Test
    void failsWhenTheCheckDoesNotHold() throws Exception {
        var light = new Light();
        light.follows = false;
        var result = run(macro(SWITCH_ON), light, false);
        assertEquals(MacroRunner.FAILED, result.status());
        assertEquals("No reaction", result.message());
        assertEquals(1, light.writes.size());
    }

    @Test
    void writesNothingWhenAValueCannotBeRead() throws Exception {
        var light = new Light();
        light.unreadable = true;
        var result = run(macro(SWITCH_ON), light, false);
        assertEquals(MacroRunner.FAILED, result.status());
        assertEquals("adapter gone", result.message());
        assertTrue(light.writes.isEmpty());
    }

    @Test
    void aDryRunReadsAndReportsButWritesNothing() throws Exception {
        var light = new Light();
        var result = run(macro(SWITCH_ON), light, true);
        assertEquals(MacroRunner.DONE, result.status());
        assertTrue(light.writes.isEmpty());
        assertTrue(pauses.isEmpty());
        assertTrue(result.steps().stream().anyMatch(step -> step.contains("would pulse 1.4.5")));
    }

    @Test
    void setsAValueWithoutPulse() throws Exception {
        var light = new Light();
        var result = run(macro("""
                [{"type":"then","actions":[{"net":1,"object":4,"index":12,"mode":"set","value":1}]}]"""), light, false);
        assertEquals(MacroRunner.DONE, result.status());
        assertEquals(List.of("1.4.12/1=1"), light.writes);
    }

    @Test
    void allAndAnyCombineTheConditions() throws Exception {
        var light = new Light();
        light.output = 1;
        String two = """
                {"type":"if","match":"%s","conditions":[{"net":1,"object":1,"index":1,"value":1},
                {"net":1,"object":1,"index":2,"value":1}]}""";
        assertEquals(MacroRunner.SKIPPED, run(macro("[" + two.formatted("all") + "]"), light, false).status());
        assertEquals(MacroRunner.DONE, run(macro("[" + two.formatted("any") + "]"), light, false).status());
    }
}
