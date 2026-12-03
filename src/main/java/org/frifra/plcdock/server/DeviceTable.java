package org.frifra.plcdock.server;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.io.InputStream;
import java.util.HashMap;
import java.util.Map;

/** Device code to model name, from the table of the E60 import ({@code e60/devices.json}); the wire code of the device information is the same code. */
final class DeviceTable {
    private static volatile Map<Integer, String> models;
    private static volatile Map<Integer, String> families;

    private DeviceTable() { }

    /** The model of a code, or null when the code is not in the table. */
    static String model(int code) {
        Map<Integer, String> table = models;
        if (table == null) {
            table = load();
            models = table;
        }
        return table.get(code);
    }

    /** All devices of the table as {code, model, family}, sorted by model: the choice of the simulated controller. */
    static java.util.List<Map<String, Object>> all() {
        model(0); // loads the table
        java.util.List<Map<String, Object>> list = new java.util.ArrayList<>();
        models.forEach((code, model) -> list.add(Map.of("code", code, "model", model, "family", families.getOrDefault(code, ""))));
        list.sort(java.util.Comparator.comparing((Map<String, Object> d) -> (String) d.get("model")).thenComparing(d -> (Integer) d.get("code")));
        return list;
    }

    /** The family of a code (easy800, easy700, mfd-titan, ...), or null when the code is not in the table. */
    static String family(int code) {
        if (families == null) {
            models = load();
        }
        return families.get(code);
    }

    private static Map<Integer, String> load() {
        Map<Integer, String> table = new HashMap<>();
        Map<Integer, String> family = new HashMap<>();
        try (InputStream in = DeviceTable.class.getResourceAsStream("/e60/devices.json")) {
            if (in != null) {
                JsonNode devices = new ObjectMapper().readTree(in).path("devices");
                for (JsonNode device : devices) {
                    String model = device.path("model").asText("");
                    if (device.path("code").isInt() && !model.isBlank()) {
                        table.putIfAbsent(device.path("code").asInt(), model);
                        family.putIfAbsent(device.path("code").asInt(), device.path("family").asText(""));
                    }
                }
            }
        } catch (IOException unreadable) {
            // an unknown code is shown as such
        }
        families = family;
        return table;
    }
}
