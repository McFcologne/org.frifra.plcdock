package org.frifra.plcdock.server;

import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.TreeSet;

/** Names of the operands per PLC, keyed "netId.object.index" (marker M1 of net 1 = "1.4.1"), settings section {@code markers}. */
@Service
final class MarkerInventory {
    record ProjectDevice(int net, String name, String model) {}
    record Action(String mode, int ms, String source) {}
    record Inventory(Map<String, String> names, List<ProjectDevice> devices, List<Integer> stations,
                     Map<String, Action> actions) {}

    private final SettingsStore store;

    MarkerInventory(SettingsStore store) {
        this.store = store;
    }

    private static String key(String folder) {
        return folder == null || folder.isEmpty() ? "/" : folder;
    }

    private Map<String, Map<String, String>> all() {
        Map<String, Map<String, String>> result = new TreeMap<>();
        JsonNode section = store.section("markers");
        if (section != null) {
            section.fields().forEachRemaining(plc -> {
                Map<String, String> names = new TreeMap<>();
                plc.getValue().fields().forEachRemaining(n -> names.put(n.getKey(), n.getValue().asText()));
                result.put(plc.getKey(), names);
            });
        }
        return result;
    }

    synchronized Map<String, String> names(String folder) {
        return inventory(folder).names();
    }

    private Map<String, List<ProjectDevice>> allDevices() {
        Map<String, List<ProjectDevice>> result = new TreeMap<>();
        JsonNode section = store.section("markerDevices");
        if (section != null) {
            section.fields().forEachRemaining(plc -> result.put(plc.getKey(), decodeDevices(plc.getValue())));
        }
        return result;
    }

    private static List<ProjectDevice> decodeDevices(JsonNode devices) {
        if (!devices.isArray() || devices.size() > 8) {
            throw new IllegalArgumentException("Expected at most eight project devices");
        }
        Map<Integer, ProjectDevice> decoded = new TreeMap<>();
        for (JsonNode device : devices) {
            int net = device.path("net").isInt() ? device.path("net").asInt() : -1;
            String name = device.path("name").asText("").strip();
            String model = device.path("model").asText("").strip();
            if (net < 0 || net > 8 || decoded.containsKey(net) || name.length() > 64
                    || model.isEmpty() || model.length() > 64) {
                throw new IllegalArgumentException("Invalid project device");
            }
            decoded.put(net, new ProjectDevice(net, name, model));
        }
        return List.copyOf(decoded.values());
    }

    private Map<String, JsonNode> allComments() {
        Map<String, JsonNode> result = new TreeMap<>();
        JsonNode section = store.section("e60Comments");
        if (section != null) section.fields().forEachRemaining(plc -> result.put(plc.getKey(), plc.getValue()));
        return result;
    }

    private static void putComments(Map<String, JsonNode> stored, String plc, JsonNode comments) {
        if (!comments.isArray() || comments.size() > 65535) {
            throw new IllegalArgumentException("Invalid E60 comment table");
        }
        for (JsonNode entry : comments) {
            if (!isUnsignedWord(entry.path("station")) || !isUnsignedWord(entry.path("code"))
                    || !entry.path("text").isTextual()) {
                throw new IllegalArgumentException("Invalid E60 comment");
            }
        }
        if (comments.isEmpty()) stored.remove(plc);
        else stored.put(plc, comments);
    }

    private Map<String, List<Integer>> allStations() {
        Map<String, List<Integer>> result = new TreeMap<>();
        JsonNode section = store.section("netStations");
        if (section != null) {
            section.fields().forEachRemaining(plc -> result.put(plc.getKey(), decodeStations(plc.getValue())));
        }
        return result;
    }

    private static List<Integer> decodeStations(JsonNode stations) {
        if (!stations.isArray() || stations.size() > 9) {
            throw new IllegalArgumentException("Expected a list of up to nine NET-IDs");
        }
        var ids = new TreeSet<Integer>();
        for (JsonNode station : stations) {
            if (!station.isInt() || station.asInt() < 0 || station.asInt() > 8) {
                throw new IllegalArgumentException("NET-ID must be between 0 and 8");
            }
            ids.add(station.asInt());
        }
        if (ids.size() >= 3) ids.remove(0);
        return List.copyOf(ids);
    }

    private static boolean isUnsignedWord(JsonNode field) {
        return field.isInt() && field.asInt() >= 0 && field.asInt() <= 65535;
    }

    synchronized Inventory inventory(String folder) {
        String plc = key(folder);
        List<ProjectDevice> devices = allDevices().getOrDefault(plc, List.of());
        Map<String, String> names = new TreeMap<>(all().getOrDefault(plc, Map.of()));
        JsonNode comments = store.section("e60Comments");
        if (comments != null) {
            boolean direct = devices.size() == 1 && devices.getFirst().net() == 0;
            expansionNames(comments.path(plc), direct).forEach(names::putIfAbsent);
        }
        return new Inventory(names, devices, allStations().getOrDefault(plc, List.of()),
                allActions().getOrDefault(plc, Map.of()));
    }

    private static Map<String, String> expansionNames(JsonNode comments, boolean direct) {
        Map<String, String> names = new LinkedHashMap<>();
        for (JsonNode comment : comments) {
            int station = comment.path("station").asInt(-1);
            int code = comment.path("code").asInt(-1);
            int object = switch (code & 0x1ff) {
                case 2 -> 2; // R, expansion input
                case 4 -> 3; // S, expansion output
                default -> -1;
            };
            int index = code >>> 9;
            if (station < 0 || station > 7 || object < 0 || index < 1 || index > (object == 2 ? 16 : 8)) {
                continue;
            }
            String label = comment.path("text").asText("").replaceAll("\\s*[\\r\\n]+\\s*", " ").strip();
            if (label.isEmpty()) continue;
            int net = direct && station == 0 ? 0 : station + 1;
            String key = net + "." + object + "." + index;
            // Keep an empty sentinel when competing comments disagree on the same operand.
            names.merge(key, label, (first, second) -> first.equals(second) ? first : "");
        }
        names.values().removeIf(String::isEmpty);
        return names;
    }

    private Map<String, Map<String, Action>> allActions() {
        Map<String, Map<String, Action>> result = new TreeMap<>();
        JsonNode section = store.section("markerActions");
        if (section != null) {
            section.fields().forEachRemaining(plc -> {
                Map<String, Action> actions = new TreeMap<>();
                plc.getValue().fields().forEachRemaining(a -> actions.put(a.getKey(), new Action(
                        a.getValue().path("mode").asText("hold"), a.getValue().path("ms").asInt(0),
                        a.getValue().path("source").asText("user"))));
                result.put(plc.getKey(), actions);
            });
        }
        return result;
    }

    private static Action decodeAction(String index, JsonNode value, String source) {
        if (!index.matches("\\d{1,3}\\.\\d{1,3}\\.\\d{1,4}")) {
            throw new IllegalArgumentException("Key must be <net>.<object>.<index>: " + index);
        }
        String mode = value.path("mode").asText("");
        int ms = value.path("ms").asInt(0);
        if (!mode.equals("hold") && !mode.equals("pulse")) {
            throw new IllegalArgumentException("Action mode must be hold or pulse: " + index);
        }
        if (mode.equals("pulse") && (ms < 10 || ms > 600000)) {
            throw new IllegalArgumentException("Pulse length must be between 10 and 600000 ms: " + index);
        }
        return new Action(mode, mode.equals("pulse") ? ms : 0, source);
    }

    /**
     * Applies user overrides (null removes one) and, when given, the actions derived from a project, which
     * replace all earlier derived ones but never an override of the user.
     */
    private static Map<String, Action> mergeActions(Map<String, Action> stored, JsonNode overrides, JsonNode derived) {
        Map<String, Action> result = new TreeMap<>(stored);
        if (derived != null && derived.isObject()) {
            result.values().removeIf(action -> action.source().equals("project"));
            derived.fields().forEachRemaining(e -> {
                Action action = decodeAction(e.getKey(), e.getValue(), "project");
                result.putIfAbsent(e.getKey(), action);
            });
        }
        if (overrides != null && overrides.isObject()) {
            overrides.fields().forEachRemaining(e -> {
                if (e.getValue().isNull()) result.remove(e.getKey());
                else result.put(e.getKey(), decodeAction(e.getKey(), e.getValue(), "user"));
            });
        }
        return result;
    }

    synchronized Inventory save(String folder, Map<String, String> names, JsonNode projectDevices,
                                JsonNode comments, JsonNode stationIds, JsonNode actions,
                                JsonNode derivedActions) throws IOException {
        String plc = key(folder);
        Map<String, Map<String, String>> all = all();
        Map<String, List<ProjectDevice>> devices = allDevices();
        Map<String, String> clean = new LinkedHashMap<>(all.getOrDefault(plc, Map.of()));
        names.forEach((index, name) -> {
            if (!index.matches("\\d{1,3}\\.\\d{1,3}\\.\\d{1,4}")) {
                throw new IllegalArgumentException("Key must be <net>.<object>.<index>: " + index);
            }
            if (name != null && !name.isBlank()) {
                clean.put(index, name.trim());
            } else {
                clean.remove(index);
            }
        });
        if (clean.isEmpty()) {
            all.remove(plc);
        } else {
            all.put(plc, clean);
        }
        if (projectDevices != null) {
            List<ProjectDevice> decoded = decodeDevices(projectDevices);
            if (decoded.isEmpty()) {
                devices.remove(plc);
            } else {
                devices.put(plc, decoded);
            }
        }
        Map<String, Object> sections = new LinkedHashMap<>();
        sections.put("markers", all);
        sections.put("markerDevices", devices);
        if (comments != null) {
            var storedComments = allComments();
            putComments(storedComments, plc, comments);
            sections.put("e60Comments", storedComments);
        }
        if (stationIds != null) {
            var stations = allStations();
            List<Integer> decoded = decodeStations(stationIds);
            if (decoded.isEmpty()) stations.remove(plc);
            else stations.put(plc, decoded);
            sections.put("netStations", stations);
        }
        if (actions != null || derivedActions != null) {
            var storedActions = allActions();
            Map<String, Action> merged = mergeActions(storedActions.getOrDefault(plc, Map.of()), actions, derivedActions);
            if (merged.isEmpty()) storedActions.remove(plc);
            else storedActions.put(plc, merged);
            sections.put("markerActions", storedActions);
        }
        store.putSections(sections);
        return inventory(folder);
    }

    synchronized void rename(String from, String to) throws IOException {
        Map<String, Map<String, String>> all = all();
        Map<String, List<ProjectDevice>> devices = allDevices();
        Map<String, String> names = all.remove(key(from));
        List<ProjectDevice> projectDevices = devices.remove(key(from));
        if (names != null) {
            all.put(key(to), names);
        }
        if (projectDevices != null) {
            devices.put(key(to), projectDevices);
        }
        var comments = allComments();
        JsonNode projectComments = comments.remove(key(from));
        if (projectComments != null) comments.put(key(to), projectComments);
        var stations = allStations();
        List<Integer> stationIds = stations.remove(key(from));
        if (stationIds != null) stations.put(key(to), stationIds);
        var actions = allActions();
        Map<String, Action> movedActions = actions.remove(key(from));
        if (movedActions != null) actions.put(key(to), movedActions);
        if (names != null || projectDevices != null || projectComments != null || stationIds != null
                || movedActions != null) {
            store.putSections(Map.of("markers", all, "markerDevices", devices, "e60Comments", comments,
                    "netStations", stations, "markerActions", actions));
        }
    }

    synchronized void remove(String folder) throws IOException {
        Map<String, Map<String, String>> all = all();
        Map<String, List<ProjectDevice>> devices = allDevices();
        boolean removedNames = all.remove(key(folder)) != null;
        boolean removedDevices = devices.remove(key(folder)) != null;
        var comments = allComments();
        boolean removedComments = comments.remove(key(folder)) != null;
        var stations = allStations();
        boolean removedStations = stations.remove(key(folder)) != null;
        var actions = allActions();
        boolean removedActions = actions.remove(key(folder)) != null;
        if (removedNames || removedDevices || removedComments || removedStations || removedActions) {
            store.putSections(Map.of("markers", all, "markerDevices", devices, "e60Comments", comments,
                    "netStations", stations, "markerActions", actions));
        }
    }
}
