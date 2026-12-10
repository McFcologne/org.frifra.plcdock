package org.frifra.plcdock.server;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * The macros of every PLC, in the section {@code macros} of the settings file: a list per PLC name. A macro has a name
 * and steps; see {@link MacroRunner} for what a step does. A macro is called by its ID: ASCII letters, digits and hyphens,
 * made from the name when the macro is first saved ({@code Gästezimmer an} becomes {@code gaestezimmer-an}). The ID stays
 * when the macro is renamed and can be changed on purpose. The name (or its slug) is still accepted when calling.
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

    private static final Pattern ID = Pattern.compile("[a-z0-9]+(-[a-z0-9]+)*");

    /** The ID a name leads to: lower case ASCII, umlauts spelled out, every run of other characters one hyphen. */
    static String slug(String name) {
        String text = name.toLowerCase(Locale.ROOT).replace("ä", "ae").replace("ö", "oe").replace("ü", "ue").replace("ß", "ss");
        text = Normalizer.normalize(text, Normalizer.Form.NFD).replaceAll("\\p{M}+", "");
        return text.replaceAll("[^a-z0-9]+", "-").replaceAll("^-+|-+$", "");
    }

    /** The macros of a PLC, each with its ID; a macro saved without one gets the ID of its name here (kept when saved). */
    synchronized List<JsonNode> list(String plc) {
        List<JsonNode> result = new ArrayList<>();
        JsonNode section = store.section(SECTION);
        if (section == null || !section.path(plc).isArray()) {
            return result;
        }
        Set<String> used = new java.util.HashSet<>();
        section.get(plc).forEach(macro -> {
            if (!macro.path("id").asText("").isEmpty()) {
                used.add(macro.path("id").asText());
            }
        });
        section.get(plc).forEach(macro -> {
            if (macro.path("id").asText("").isEmpty() && macro instanceof ObjectNode object) {
                String id = freeId(slug(macro.path("name").asText()), used);
                used.add(id);
                macro = withId(object, id);
            }
            result.add(macro);
        });
        return result;
    }

    /** By ID, else by name (any case), else by the ID the name leads to; null when there is none. */
    synchronized JsonNode find(String plc, String reference) {
        String wanted = reference.strip();
        List<JsonNode> macros = list(plc);
        for (JsonNode macro : macros) {
            if (macro.path("id").asText().equalsIgnoreCase(wanted)) {
                return macro;
            }
        }
        String slug = slug(wanted);
        for (JsonNode macro : macros) {
            String name = macro.path("name").asText();
            if (name.equalsIgnoreCase(wanted) || (!slug.isEmpty() && slug(name).equals(slug))) {
                return macro;
            }
        }
        return null;
    }

    /**
     * Saves a macro; {@code replacing} is the reference of the macro it replaces (a rename or a new ID), or null for a new
     * one. The ID is the one given, else that of the replaced macro, else made from the name.
     */
    synchronized JsonNode save(String plc, String replacing, JsonNode macro) throws IOException {
        validate(macro);
        JsonNode target = replacing == null ? null : find(plc, replacing);
        List<JsonNode> macros = new ArrayList<>(list(plc));
        if (target != null) {
            String targetId = target.path("id").asText();
            macros.removeIf(existing -> existing.path("id").asText().equals(targetId));
        }
        String slug = slug(macro.path("name").asText());
        if (macros.stream().anyMatch(existing -> slug(existing.path("name").asText()).equals(slug)
                || existing.path("name").asText().equalsIgnoreCase(macro.path("name").asText().strip()))) {
            throw new IllegalArgumentException("A macro with this name exists");
        }
        Set<String> used = new java.util.HashSet<>();
        macros.forEach(existing -> used.add(existing.path("id").asText()));
        String id = macro.path("id").asText("").strip();
        if (id.isEmpty()) {
            id = target != null ? target.path("id").asText() : freeId(slug, used);
        } else if (used.contains(id)) {
            throw new IllegalArgumentException("A macro with this ID exists");
        }
        ObjectNode saved = withId((ObjectNode) macro, id);
        macros.add(saved);
        write(plc, macros);
        return saved;
    }

    synchronized boolean delete(String plc, String reference) throws IOException {
        JsonNode macro = find(plc, reference);
        if (macro == null) {
            return false;
        }
        List<JsonNode> macros = new ArrayList<>(list(plc));
        macros.removeIf(existing -> existing.path("id").asText().equals(macro.path("id").asText()));
        write(plc, macros);
        return true;
    }

    private ObjectNode withId(ObjectNode macro, String id) {
        ObjectNode copy = mapper.createObjectNode();
        copy.put("id", id);
        macro.properties().forEach(entry -> {
            if (!entry.getKey().equals("id")) {
                copy.set(entry.getKey(), entry.getValue());
            }
        });
        return copy;
    }

    private static String freeId(String base, Set<String> used) {
        String stem = base.isEmpty() ? "macro" : (base.length() > 60 ? base.substring(0, 60) : base);
        String id = stem;
        for (int n = 2; used.contains(id); n++) {
            id = stem + "-" + n;
        }
        return id;
    }

    /** Moves the macros of a PLC to its new folder name, so a renamed PLC keeps them. */
    synchronized void rename(String from, String to) throws IOException {
        JsonNode current = store.section(SECTION);
        if (!(current instanceof ObjectNode object) || !object.has(from) || from.equals(to)) {
            return;
        }
        ObjectNode copy = object.deepCopy();
        copy.set(to, copy.remove(from));
        store.put(SECTION, copy);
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
        if (name.isEmpty() || name.length() > 80) {
            throw new IllegalArgumentException("A macro needs a name of up to 80 characters");
        }
        String id = macro.path("id").asText("").strip();
        if (!id.isEmpty() && (id.length() > 60 || !ID.matcher(id).matches())) {
            throw new IllegalArgumentException("The ID may only have lower case letters a-z, digits and single hyphens (up to 60)");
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
