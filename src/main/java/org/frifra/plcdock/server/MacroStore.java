package org.frifra.plcdock.server;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * The macros of every PLC, in the section {@code macros} of the settings file: a list per PLC name. A macro has a name
 * and steps; see {@link MacroRunner} for what a step does. The URL name of a macro (its slug) is the name in lower case
 * with every run of other characters replaced by a hyphen.
 */
@Service
final class MacroStore {
    static final String SECTION = "macros";
    private static final Set<String> OPERATORS = Set.of("==", "!=", "<", ">", "<=", ">=");

    private final SettingsStore store;
    private final ObjectMapper mapper;

    MacroStore(SettingsStore store, ObjectMapper mapper) {
        this.store = store;
        this.mapper = mapper;
    }

    static String slug(String name) {
        return name.toLowerCase(Locale.ROOT).replaceAll("[^\\p{L}\\p{N}]+", "-").replaceAll("^-+|-+$", "");
    }

    synchronized List<JsonNode> list(String plc) {
        List<JsonNode> result = new ArrayList<>();
        JsonNode section = store.section(SECTION);
        if (section != null && section.path(plc).isArray()) {
            section.get(plc).forEach(result::add);
        }
        return result;
    }

    /** By name (any case) or by slug; null when there is none. */
    synchronized JsonNode find(String plc, String reference) {
        String slug = slug(reference);
        for (JsonNode macro : list(plc)) {
            String name = macro.path("name").asText();
            if (name.equalsIgnoreCase(reference.strip()) || slug(name).equals(slug)) {
                return macro;
            }
        }
        return null;
    }

    /** Saves a macro; {@code replacing} names the macro it replaces (a rename), or is null for the macro of the same name. */
    synchronized JsonNode save(String plc, String replacing, JsonNode macro) throws IOException {
        validate(macro);
        String slug = slug(macro.path("name").asText());
        String replaced = replacing == null ? slug : slug(replacing);
        List<JsonNode> macros = new ArrayList<>(list(plc));
        macros.removeIf(existing -> slug(existing.path("name").asText()).equals(replaced));
        if (macros.stream().anyMatch(existing -> slug(existing.path("name").asText()).equals(slug))) {
            throw new IllegalArgumentException("A macro with this name exists");
        }
        macros.add(macro);
        write(plc, macros);
        return macro;
    }

    synchronized boolean delete(String plc, String reference) throws IOException {
        JsonNode macro = find(plc, reference);
        if (macro == null) {
            return false;
        }
        List<JsonNode> macros = new ArrayList<>(list(plc));
        macros.removeIf(existing -> existing.path("name").asText().equals(macro.path("name").asText()));
        write(plc, macros);
        return true;
    }

    private void write(String plc, List<JsonNode> macros) throws IOException {
        JsonNode current = store.section(SECTION);
        ObjectNode copy = current instanceof ObjectNode object ? object : mapper.createObjectNode();
        if (macros.isEmpty()) {
            copy.remove(plc);
        } else {
            ArrayNode array = mapper.createArrayNode();
            macros.forEach(array::add);
            copy.set(plc, array);
        }
        store.put(SECTION, copy);
    }

    /** Throws IllegalArgumentException with the reason when the macro is malformed; nothing unknown is taken over. */
    static void validate(JsonNode macro) {
        if (!macro.isObject()) {
            throw new IllegalArgumentException("A macro must be a JSON object");
        }
        String name = macro.path("name").asText("").strip();
        if (name.isEmpty() || name.length() > 80 || slug(name).isEmpty()) {
            throw new IllegalArgumentException("A macro needs a name of up to 80 characters");
        }
        JsonNode steps = macro.path("steps");
        if (!steps.isArray() || steps.isEmpty() || steps.size() > 50) {
            throw new IllegalArgumentException("A macro needs 1 to 50 steps");
        }
        int number = 0;
        for (JsonNode step : steps) {
            number++;
            String where = "Step " + number + ": ";
            switch (step.path("type").asText()) {
                case "if" -> {
                    conditions(step, where);
                    text(step, "otherwise", where);
                }
                case "check" -> {
                    conditions(step, where);
                    text(step, "success", where);
                    text(step, "failure", where);
                }
                case "then" -> {
                    JsonNode actions = step.path("actions");
                    if (!actions.isArray() || actions.isEmpty() || actions.size() > 8) {
                        throw new IllegalArgumentException(where + "1 to 8 actions are needed");
                    }
                    for (JsonNode action : actions) {
                        operand(action, where);
                        if (action.has("length")) {
                            number(action, "length", 1, 4, where);
                        }
                        switch (action.path("mode").asText()) {
                            case "set" -> number(action, "value", 0, 255, where);
                            case "pulse" -> {
                                if (action.has("on")) {
                                    number(action, "on", 0, 255, where);
                                }
                                if (action.has("off")) {
                                    number(action, "off", 0, 255, where);
                                }
                                number(action, "ms", 1, 60_000, where);
                            }
                            default -> throw new IllegalArgumentException(where + "mode must be set or pulse");
                        }
                    }
                }
                case "wait" -> number(step, "ms", 0, 10_000, where);
                default -> throw new IllegalArgumentException(where + "type must be if, then, wait or check");
            }
        }
    }

    private static void conditions(JsonNode step, String where) {
        String match = step.path("match").asText("all");
        if (!match.equals("all") && !match.equals("any")) {
            throw new IllegalArgumentException(where + "match must be all or any");
        }
        JsonNode conditions = step.path("conditions");
        if (!conditions.isArray() || conditions.isEmpty() || conditions.size() > 8) {
            throw new IllegalArgumentException(where + "1 to 8 conditions are needed");
        }
        for (JsonNode condition : conditions) {
            operand(condition, where);
            if (!OPERATORS.contains(condition.path("op").asText("=="))) {
                throw new IllegalArgumentException(where + "operator must be one of " + OPERATORS);
            }
            number(condition, "value", Integer.MIN_VALUE, Integer.MAX_VALUE, where);
        }
    }

    private static void operand(JsonNode node, String where) {
        number(node, "net", 0, 8, where);
        number(node, "object", 0, 255, where);
        number(node, "index", 0, 65_535, where);
    }

    private static void number(JsonNode node, String key, int min, int max, String where) {
        JsonNode value = node.path(key);
        if (!value.isIntegralNumber() || !value.canConvertToInt() || value.asInt() < min || value.asInt() > max) {
            throw new IllegalArgumentException(where + key + " must be a whole number from " + min + " to " + max);
        }
    }

    private static void text(JsonNode node, String key, String where) {
        JsonNode value = node.path(key);
        if (!value.isMissingNode() && !value.isNull() && (!value.isTextual() || value.asText().length() > 120)) {
            throw new IllegalArgumentException(where + key + " must be a text of up to 120 characters");
        }
    }
}
