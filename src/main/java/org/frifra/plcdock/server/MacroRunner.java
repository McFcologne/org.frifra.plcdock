package org.frifra.plcdock.server;

import tools.jackson.databind.JsonNode;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/**
 * Runs a macro: a list of steps of the types {@code if} (a guard: when it does not hold, the macro ends without doing
 * anything), {@code then} (writes: set a value or pulse), {@code wait} and {@code check} (the macro fails when it does
 * not hold). Reads and writes go through {@link Plc}, so the macro uses the same path as every other command.
 * Nothing is written blindly: when a value cannot be read, the macro stops with an error.
 */
final class MacroRunner {
    /** The PLC as the macro sees it. */
    interface Plc {
        int read(int net, int object, int index) throws IOException;

        /** {@code data} is one value, or {@code on|off|ms} for a pulse (the syntax of write_object_value). */
        void write(int net, int object, int index, int length, String data) throws IOException;
    }

    @FunctionalInterface
    interface Pause {
        void sleep(long millis) throws InterruptedException;
    }

    static final String DONE = "done";
    static final String SKIPPED = "skipped";
    static final String FAILED = "failed";

    /** {@code status} is done, skipped (a guard did not hold, nothing was changed) or failed. */
    record Result(String status, String message, List<String> steps) {}

    private record Outcome(boolean passed, String text) {}

    Result run(JsonNode macro, Plc plc, boolean dry, Pause pause) {
        List<String> steps = new ArrayList<>();
        String success = "";
        int number = 0;
        try {
            for (JsonNode step : macro.path("steps")) {
                number++;
                String prefix = number + " " + step.path("type").asText() + ": ";
                switch (step.path("type").asText()) {
                    case "if" -> {
                        Outcome outcome = evaluate(step, plc);
                        steps.add(prefix + outcome.text());
                        if (!outcome.passed()) {
                            String otherwise = step.path("otherwise").asText("");
                            return new Result(SKIPPED, otherwise.isEmpty() ? "Condition not met, nothing done" : otherwise, steps);
                        }
                    }
                    case "then" -> {
                        for (JsonNode action : step.path("actions")) {
                            String target = operand(action);
                            int length = action.path("length").asInt(1);
                            boolean pulse = action.path("mode").asText().equals("pulse");
                            String data = pulse
                                    ? action.path("on").asInt(1) + "|" + action.path("off").asInt(0) + "|" + action.path("ms").asInt()
                                    : String.valueOf(action.path("value").asInt());
                            String what = (pulse ? "pulse " : "set ") + target + " " + data.replace("|", " ");
                            if (dry) {
                                steps.add(prefix + "would " + what);
                            } else {
                                plc.write(action.path("net").asInt(), action.path("object").asInt(), action.path("index").asInt(),
                                        length, data);
                                steps.add(prefix + what);
                            }
                        }
                    }
                    case "wait" -> {
                        long millis = step.path("ms").asLong();
                        if (dry) {
                            steps.add(prefix + "would wait " + millis + " ms");
                        } else {
                            pause.sleep(millis);
                            steps.add(prefix + millis + " ms");
                        }
                    }
                    case "check" -> {
                        if (dry) {
                            steps.add(prefix + "not evaluated in a dry run");
                        } else {
                            Outcome outcome = evaluate(step, plc);
                            steps.add(prefix + outcome.text());
                            if (!outcome.passed()) {
                                String failure = step.path("failure").asText("");
                                return new Result(FAILED, failure.isEmpty() ? "Check failed" : failure, steps);
                            }
                            success = step.path("success").asText(success);
                        }
                    }
                    default -> throw new IllegalArgumentException("Unknown step type: " + step.path("type").asText());
                }
            }
        } catch (IOException | IllegalArgumentException failure) {
            steps.add(number + " error: " + failure.getMessage());
            return new Result(FAILED, failure.getMessage(), steps);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return new Result(FAILED, "Interrupted", steps);
        }
        return new Result(DONE, dry ? "Dry run, nothing written" : success.isEmpty() ? "Macro finished" : success, steps);
    }

    private Outcome evaluate(JsonNode step, Plc plc) throws IOException {
        boolean all = !step.path("match").asText("all").equals("any");
        boolean passed = all;
        List<String> parts = new ArrayList<>();
        for (JsonNode condition : step.path("conditions")) {
            int value = plc.read(condition.path("net").asInt(), condition.path("object").asInt(), condition.path("index").asInt());
            String operator = condition.path("op").asText("==");
            int expected = condition.path("value").asInt();
            boolean holds = compare(value, operator, expected);
            parts.add(operand(condition) + " is " + value + (holds ? " (" : " (needs ") + operator + " " + expected
                    + (holds ? ": yes)" : ")"));
            passed = all ? passed && holds : passed || holds;
        }
        return new Outcome(passed, String.join(", ", parts) + (passed ? ": holds" : ": does not hold"));
    }

    static boolean compare(int value, String operator, int expected) {
        return switch (operator) {
            case "==" -> value == expected;
            case "!=" -> value != expected;
            case "<" -> value < expected;
            case ">" -> value > expected;
            case "<=" -> value <= expected;
            case ">=" -> value >= expected;
            default -> throw new IllegalArgumentException("Unknown operator: " + operator);
        };
    }

    private static String operand(JsonNode node) {
        return node.path("net").asInt() + "." + node.path("object").asInt() + "." + node.path("index").asInt();
    }
}
