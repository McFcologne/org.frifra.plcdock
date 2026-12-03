package org.frifra.plcdock.server;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.io.InputStream;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Display and key layouts per device family, from {@code static/data/display-layouts.json}. The web console draws the
 * keypad from the same file, so the server and the browser share one definition: the key codes sent to the PLC and the
 * layout chosen for a family come from here.
 */
final class DisplayLayouts {
    private static volatile JsonNode definition;
    private static volatile Map<String, Integer> codes;

    private DisplayLayouts() { }

    private static JsonNode definition() {
        JsonNode node = definition;
        if (node == null) {
            node = new ObjectMapper().createObjectNode();
            try (InputStream in = DisplayLayouts.class.getResourceAsStream("/static/data/display-layouts.json")) {
                if (in != null) {
                    node = new ObjectMapper().readTree(in);
                }
            } catch (IOException unreadable) {
                // no layouts: keys are unknown, the console keeps its default
            }
            definition = node;
        }
        return node;
    }

    /** The name of the layout of a device family, the default layout for an unknown family. */
    static String layoutOf(String family) {
        JsonNode node = definition();
        String name = family == null ? "" : node.path("families").path(family).asText("");
        return name.isEmpty() ? node.path("default").asText("") : name;
    }

    /** Key name to key code over all layouts (a key has the same code in every layout). */
    static Map<String, Integer> keyCodes() {
        Map<String, Integer> table = codes;
        if (table == null) {
            table = new LinkedHashMap<>();
            for (JsonNode layout : definition().path("layouts")) {
                for (JsonNode key : layout.path("keys")) {
                    if (key.path("code").isInt()) {
                        table.putIfAbsent(key.path("key").asText(), key.path("code").asInt());
                    }
                }
            }
            codes = table;
        }
        return table;
    }
}
