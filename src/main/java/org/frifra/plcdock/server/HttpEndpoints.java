package org.frifra.plcdock.server;

import tools.jackson.databind.JsonNode;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;
import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;

@RestController
final class HttpEndpoints {
    private final CommandProcessor commands;
    private final MacroStore macroStore;
    private final org.springframework.beans.factory.ObjectProvider<CaptureEndpoint> capture;
    private final AdapterRegistry registry;
    private final ActivityLog log;
    private final AccessControl access;
    private final CommandHistory history;
    private final SettingsStore settings;
    private final MarkerInventory markers;
    private final HealthMonitor health;
    private final ProjectArchive projects;
    private final tools.jackson.databind.ObjectMapper mapper;
    private final MockBackend mockBackend;
    private final String version;
    /** Live views are polled once on the server and served to every client from the last result. */
    private final PollCache polls = new PollCache();

    HttpEndpoints(CommandProcessor commands, AdapterRegistry registry, ActivityLog log, AccessControl access,
                  CommandHistory history, SettingsStore settings, MarkerInventory markers, HealthMonitor health,
                  ProjectArchive projects, MacroStore macroStore, org.springframework.beans.factory.ObjectProvider<CaptureEndpoint> capture,
                  tools.jackson.databind.ObjectMapper mapper,
                  org.springframework.beans.factory.ObjectProvider<MockBackend> mock,
                  org.springframework.beans.factory.ObjectProvider<org.springframework.boot.info.BuildProperties> build) {
        org.springframework.boot.info.BuildProperties info = build.getIfAvailable();
        this.version = info == null ? "development" : info.getVersion();
        this.health = health;
        this.projects = projects;
        this.macroStore = macroStore;
        this.capture = capture;
        this.mapper = mapper;
        this.mockBackend = mock.getIfAvailable();
        this.commands = commands;
        this.registry = registry;
        this.log = log;
        this.access = access;
        this.history = history;
        this.settings = settings;
        this.markers = markers;
    }

    /** Public state for the pages: is an administrator set, is the caller logged in, is API Basic Auth on, build version. */
    @GetMapping("/internal/session")
    ResponseEntity<Map<String, Object>> session(java.security.Principal principal) {
        return ResponseEntity.ok(Map.of("ok", true, "adminConfigured", access.adminConfigured(),
                "authenticated", principal != null, "user", principal == null ? "" : principal.getName(),
                "apiAuth", access.apiAuth(), "version", version));
    }

    /** The manual PDF; the download name carries the build id (plcdock-manual-0.1.0-g480a5d2.pdf, with -snapshot for uncommitted sources). */
    @GetMapping("/docs/manual/plcdock-manual.pdf")
    ResponseEntity<?> manualPdf() {
        org.springframework.core.io.Resource pdf = new org.springframework.core.io.ClassPathResource("static/docs/manual/plcdock-manual.pdf");
        if (!pdf.exists()) {
            return ResponseEntity.notFound().build();
        }
        String id = "";
        try (java.io.InputStream in = new org.springframework.core.io.ClassPathResource("static/docs/manual/plcdock-manual.id").getInputStream()) {
            id = new String(in.readAllBytes(), StandardCharsets.UTF_8).trim().replaceAll("[^A-Za-z0-9._-]", "");
        } catch (IOException e) {
            // no id file: the plain name
        }
        return ResponseEntity.ok().contentType(MediaType.APPLICATION_PDF)
                .header("Content-Disposition", "inline; filename=\"plcdock-manual" + (id.isEmpty() ? "" : "-" + id) + ".pdf\"")
                .body(pdf);
    }

    @GetMapping("/internal/security")
    ResponseEntity<Map<String, Object>> security() {
        return ResponseEntity.ok(state());
    }

    private Map<String, Object> state() {
        return Map.of("ok", true, "adminConfigured", access.adminConfigured(),
                "adminUser", access.adminConfigured() ? access.user() : "", "apiAuth", access.apiAuth(),
                "apiUser", access.apiUserConfigured() ? access.apiUser() : "",
                "allowedIps", access.allowedIps(),
                "settingsFile", settings.directory().resolve(SettingsStore.FILE_NAME).toString(),
                "logFolder", settings.directory().resolve("logs").toString());
    }

    @PutMapping(value = "/internal/security", consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<Map<String, Object>> saveSecurity(HttpServletRequest request, @RequestBody JsonNode body) {
        try {
            access.save(string(body, "user"), body.hasNonNull("password") ? string(body, "password") : "",
                    access.apiAuthSetting());
            return ResponseEntity.ok(state());
        } catch (IOException | IllegalArgumentException failure) {
            return error(400, failure.getMessage());
        }
    }

    @PutMapping(value = "/internal/api-auth", consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<Map<String, Object>> saveApiAuth(@RequestBody JsonNode body) {
        try {
            access.saveApiAuth(body.path("enabled").asBoolean(false));
            return ResponseEntity.ok(state());
        } catch (IOException | IllegalArgumentException failure) {
            return error(400, failure.getMessage());
        }
    }

    @PutMapping(value = "/internal/api-credentials", consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<Map<String, Object>> saveApiCredentials(@RequestBody JsonNode body) {
        try {
            access.saveApiCredentials(string(body, "user"),
                    body.hasNonNull("password") ? string(body, "password") : "");
            return ResponseEntity.ok(state());
        } catch (IOException | IllegalArgumentException failure) {
            return error(400, failure.getMessage());
        }
    }

    /** The {@code sections} of a request: absent means all, anything else than a list of names is refused. */
    static List<String> sectionsOf(JsonNode body) {
        JsonNode node = body.path("sections");
        if (node.isMissingNode() || node.isNull()) {
            return List.of();
        }
        if (!node.isArray()) {
            throw new IllegalArgumentException("sections must be a list of names");
        }
        List<String> names = new ArrayList<>();
        node.forEach(section -> {
            if (!section.isTextual()) {
                throw new IllegalArgumentException("sections must be a list of names");
            }
            names.add(section.asText());
        });
        return names;
    }

    /** The settings for backup or transfer: encrypted with the given password, contains password hashes. */
    @PostMapping(value = "/internal/settings/export", consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<?> exportSettings(@RequestBody JsonNode body) {
        try {
            List<String> sections = sectionsOf(body);
            return ResponseEntity.ok()
                    .header("Content-Disposition", "attachment; filename=\"plcdock-settings-backup.json\"")
                    .contentType(MediaType.APPLICATION_JSON).body(settings.exportEncrypted(string(body, "password").toCharArray(), sections));
        } catch (IOException failure) {
            return error(500, failure.getMessage());
        } catch (IllegalArgumentException failure) {
            return error(400, failure.getMessage());
        }
    }

    @PutMapping(value = "/internal/settings/import", consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<Map<String, Object>> importSettings(@RequestBody JsonNode body) {
        try {
            java.util.Set<String> taken = settings.importEncrypted(node(body, "file"), string(body, "password").toCharArray(),
                    sectionsOf(body));
            // only what the file changed is loaded again: macros alone must not drop the connections to the PLCs
            if (taken.contains("adapters")) {
                registry.reload();
            }
            if (taken.contains("security")) {
                access.reload();
            }
            if (taken.stream().anyMatch(section -> !java.util.Set.of("macros", "developer", "security").contains(section))) {
                health.reload();
            }
            if (taken.contains("developer")) {
                capture.ifAvailable(CaptureEndpoint::reload);
            }
            org.slf4j.LoggerFactory.getLogger("plcdock.security").warn("Settings imported");
            return ResponseEntity.ok(state());
        } catch (IOException | RuntimeException failure) {
            return error(400, failure.getMessage());
        }
    }

    @PutMapping(value = "/internal/network", consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<Map<String, Object>> saveNetwork(@RequestBody JsonNode body) {
        try {
            access.saveNetwork(lines(body.path("allowedIps")));
            return ResponseEntity.ok(state());
        } catch (IOException | IllegalArgumentException failure) {
            return error(400, failure.getMessage());
        }
    }

    private static java.util.List<String> lines(JsonNode node) {
        java.util.List<String> result = new java.util.ArrayList<>();
        node.forEach(entry -> result.add(entry.asText()));
        return result;
    }

    @DeleteMapping("/internal/security")
    ResponseEntity<Map<String, Object>> deleteSecurity(HttpServletRequest request) {
        try {
            access.remove();
            return ResponseEntity.ok(state());
        } catch (IOException failure) {
            return error(400, failure.getMessage());
        }
    }

    @GetMapping("/internal/history")
    ResponseEntity<Map<String, Object>> history() {
        List<CommandHistory.Entry> entries = history.list();
        return ResponseEntity.ok(Map.of("ok", true, "entries", entries,
                "commands", entries.stream().map(CommandHistory.Entry::command).toList()));
    }

    @PostMapping(value = "/internal/history", consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<Map<String, Object>> addHistory(@RequestBody JsonNode body) {
        try {
            history.add(body.path("command").asText(""), body.path("folder").asText(null));
            return history();
        } catch (IOException failure) {
            return error(400, failure.getMessage());
        }
    }

    @DeleteMapping("/internal/history")
    ResponseEntity<Map<String, Object>> clearHistory() {
        try {
            history.clear();
            return history();
        } catch (IOException failure) {
            return error(400, failure.getMessage());
        }
    }

    @GetMapping("/internal/log")
    ResponseEntity<Map<String, Object>> activity(HttpServletRequest request,
                                                 @RequestParam(name = "since", defaultValue = "0") long since) {
        return ResponseEntity.ok(Map.of("ok", true, "entries", log.since(since)));
    }

    @RequestMapping({"/", "/easy.cmd", "/{folder}/easy.cmd"})
    ResponseEntity<String> legacy(HttpServletRequest request,
                                  @PathVariable(name = "folder", required = false) String folder) {
        String query = request.getQueryString();
        if ((query == null || query.isBlank()) && request.getRequestURI().equals("/")) {
            return ResponseEntity.status(302).location(URI.create("/index.html")).build();
        }
        AdapterSession adapter = registry.find(folder);
        if (adapter == null) {
            return ResponseEntity.status(404).contentType(new MediaType("text", "plain", StandardCharsets.UTF_8))
                    .body("ERROR Unknown folder\r\n");
        }
        String decoded = query == null ? "" : URLDecoder.decode(
                query.replace("+", "%2B"), StandardCharsets.UTF_8).trim();
        String command = Arrays.stream(decoded.split("&")).map(String::trim)
                .filter(part -> !part.isEmpty() && !part.matches("[^ =]{1,19}=.*"))
                .findFirst().orElse(decoded);
        return ResponseEntity.ok().contentType(new MediaType("text", "plain", StandardCharsets.UTF_8))
                .header("X-Content-Type-Options", "nosniff")
                .body(commands.execute(adapter, command, decoded.contains("poll=1")) + "\r\n");
    }

    @GetMapping("/internal/wire-log")
    ResponseEntity<Map<String, Object>> wireLog(HttpServletRequest request,
                                                @RequestParam(name = "folder", required = false) String folder) {
        AdapterSession adapter = registry.find(folder);
        return adapter == null ? error(404, "Unknown folder: " + folder) : ok(adapter.wireLog());
    }

    @PostMapping(value = "/internal/adapter", consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<Map<String, Object>> configure(HttpServletRequest request, @RequestBody JsonNode body) {
        try {
            String mode = body.has("mode") ? string(body, "mode") : null;
            AdapterSession adapter = registry.find(AdapterRegistry.DEFAULT);
            adapter.configure(string(body, "host").trim(), Integer.parseInt(integer(body, "port")), mode);
            return ok(adapter.status());
        } catch (IOException | IllegalArgumentException failure) {
            return error(400, failure.getMessage());
        }
    }

    @PutMapping(value = "/internal/adapters/{name}", consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<Map<String, Object>> saveAdapter(HttpServletRequest request, @PathVariable String name,
                                                    @RequestBody JsonNode body) {
        try {
            AdapterSession.Info info = registry.save(new AdapterRegistry.Entry(name,
                    Integer.parseInt(integer(body, "com")), string(body, "host"),
                    Integer.parseInt(integer(body, "port")), string(body, "mode"),
                    Integer.parseInt(integer(body, "baudRate")),
                    Integer.parseInt(integer(body, "idleTimeoutSeconds")),
                    Integer.parseInt(integer(body, "waitingTimeMs")),
                    body.hasNonNull("folder") ? string(body, "folder") : "",
                    body.hasNonNull("type") ? string(body, "type") : null),
                    body.hasNonNull("rename") ? string(body, "rename") : null);
            if (body.hasNonNull("rename") && !string(body, "rename").equals(name)) {
                markers.rename(name, string(body, "rename"));
                projects.rename(name, string(body, "rename"));
                macroStore.rename(name.trim(), string(body, "rename").trim().toLowerCase());
            }
            return ResponseEntity.ok(Map.of("ok", true, "adapter", info));
        } catch (IOException | IllegalArgumentException failure) {
            return error(400, failure.getMessage());
        }
    }

    /** Marker inventory: names (stored) and current values (read only, not written to the live log). */
    @GetMapping("/internal/markers")
    ResponseEntity<Map<String, Object>> markers(@RequestParam(name = "folder", defaultValue = "") String folder,
                                                @RequestParam(name = "net", defaultValue = "1") int net,
                                                @RequestParam(name = "object", defaultValue = "4") int object,
                                                @RequestParam(name = "from", defaultValue = "1") int from,
                                                @RequestParam(name = "to", defaultValue = "96") int to,
                                                @RequestParam(name = "index", required = false) List<Integer> selected) {
        AdapterSession adapter = registry.find(folder.isEmpty() ? null : folder);
        if (adapter == null) {
            return error(404, "Unknown PLC: " + folder);
        }
        List<Integer> indexes;
        if (selected == null) {
            if (from < 0 || to < from || (long) to - from > 255) {
                return error(400, "Range must be at most 256 entries");
            }
            indexes = IntStream.rangeClosed(from, to).boxed().toList();
        } else {
            if (selected.isEmpty() || selected.size() > 256 || selected.stream().anyMatch(i -> i == null || i < 1 || i > 127)) {
                return error(400, "Select up to 256 marker indexes between 1 and 127");
            }
            indexes = selected.stream().distinct().toList();
        }
        Map<String, String> names = markers.names(adapter.folderName());
        List<Map<String, Object>> list = new ArrayList<>();
        String failure = null;
        boolean readMarkerImage = object == 4 && selected != null;
        byte[] bits = new byte[0];
        if (readMarkerImage) {
            try {
                bits = adapter.readMarkerBits(net);
            } catch (IOException | RuntimeException e) {
                failure = String.valueOf(e.getMessage());
            }
        }
        for (int index : indexes) {
            Integer value = null;
            if (failure == null) {
                if (readMarkerImage) {
                    int bit = index - 1;
                    if (bit / 8 < bits.length) {
                        value = (bits[bit / 8] >>> (bit % 8)) & 1;
                    }
                } else {
                    try {
                        value = adapter.readObjectValue(net, object, index);
                    } catch (IOException | RuntimeException e) {
                        failure = String.valueOf(e.getMessage());
                    }
                }
            }
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("index", index);
            row.put("name", names.getOrDefault(net + "." + object + "." + index, ""));
            row.put("value", value);
            list.add(row);
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("ok", true);
        result.put("net", net);
        result.put("object", object);
        result.put("markers", list);
        result.put("error", failure);
        return ResponseEntity.ok(result);
    }

    @GetMapping("/internal/markers/names")
    ResponseEntity<Map<String, Object>> markerNames(@RequestParam(name = "folder", defaultValue = "") String folder) {
        AdapterSession adapter = registry.find(folder.isEmpty() ? null : folder);
        if (adapter == null) {
            return error(404, "Unknown PLC: " + folder);
        }
        MarkerInventory.Inventory inventory = markers.inventory(adapter.folderName());
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("ok", true);
        result.put("names", inventory.names());
        result.put("devices", inventory.devices());
        result.put("stations", inventory.stations());
        result.put("actions", inventory.actions());
        projects.meta(adapter.folderName()).ifPresent(meta -> result.put("project", meta));
        return ResponseEntity.ok(result);
    }

    /** The imported easySoft project file as it was uploaded. */
    @GetMapping("/internal/project")
    ResponseEntity<?> downloadProject(@RequestParam(name = "folder", defaultValue = "") String folder) {
        AdapterSession adapter = registry.find(folder.isEmpty() ? null : folder);
        if (adapter == null) {
            return error(404, "Unknown PLC: " + folder);
        }
        try {
            var stored = projects.read(adapter.folderName());
            if (stored.isEmpty()) {
                return error(404, "No project file stored for this PLC");
            }
            return ResponseEntity.ok()
                    .header("Content-Disposition", ProjectArchive.contentDisposition(stored.get().meta().name()))
                    .contentType(MediaType.APPLICATION_OCTET_STREAM)
                    .body(stored.get().bytes());
        } catch (IOException failure) {
            return error(500, failure.getMessage());
        }
    }

    @PutMapping(value = "/internal/project", consumes = MediaType.APPLICATION_OCTET_STREAM_VALUE)
    ResponseEntity<Map<String, Object>> storeProject(@RequestParam(name = "folder", defaultValue = "") String folder,
                                                     @RequestParam(name = "name", defaultValue = "") String name,
                                                     @RequestBody byte[] bytes) {
        AdapterSession adapter = registry.find(folder.isEmpty() ? null : folder);
        if (adapter == null) {
            return error(404, "Unknown PLC: " + folder);
        }
        try {
            return ResponseEntity.ok(Map.of("ok", true, "project", projects.save(adapter.folderName(), name, bytes)));
        } catch (IOException | IllegalArgumentException failure) {
            return error(400, failure.getMessage());
        }
    }

    @DeleteMapping("/internal/project")
    ResponseEntity<Map<String, Object>> deleteProject(@RequestParam(name = "folder", defaultValue = "") String folder) {
        AdapterSession adapter = registry.find(folder.isEmpty() ? null : folder);
        if (adapter == null) {
            return error(404, "Unknown PLC: " + folder);
        }
        try {
            projects.remove(adapter.folderName());
            return ok("Removed project file");
        } catch (IOException failure) {
            return error(400, failure.getMessage());
        }
    }

    /** The checksum of the stored mirror model of a PLC's project, so the console only sends a model that changed. */
    @GetMapping("/internal/project/mirror")
    ResponseEntity<Map<String, Object>> mirrorState(@RequestParam(name = "folder", defaultValue = "") String folder) {
        AdapterSession adapter = registry.find(folder.isEmpty() ? null : folder);
        if (adapter == null) {
            return error(404, "Unknown PLC: " + folder);
        }
        try {
            var stored = projects.mirror(adapter.folderName(), mapper);
            Map<String, Object> body = new java.util.LinkedHashMap<>();
            body.put("ok", true);
            body.put("exists", stored.isPresent());
            body.put("sum", stored.map(node -> node.path("sum").asText("")).orElse(""));
            return ResponseEntity.ok(body);
        } catch (IOException failure) {
            return error(500, failure.getMessage());
        }
    }

    /** Stores the mirror model; the body is {"sum":...,"model":{...}} and is checked as a model of the supported version. */
    @PutMapping(value = "/internal/project/mirror", consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<Map<String, Object>> storeMirror(@RequestParam(name = "folder", defaultValue = "") String folder,
                                                    @RequestBody byte[] bytes) {
        AdapterSession adapter = registry.find(folder.isEmpty() ? null : folder);
        if (adapter == null) {
            return error(404, "Unknown PLC: " + folder);
        }
        try {
            JsonNode body = mapper.readTree(bytes);
            if (body.path("sum").asText("").isBlank()) {
                throw new IllegalArgumentException("Mirror model needs a checksum");
            }
            MockModel.parse(body.path("model"));
            if (projects.meta(adapter.folderName()).isEmpty()) {
                throw new IllegalArgumentException("No project file stored for this PLC");
            }
            projects.saveMirror(adapter.folderName(), bytes);
            if (mockBackend != null) {
                mockBackend.modelChanged(adapter);
            }
            return ok("Mirror model stored");
        } catch (IOException | IllegalArgumentException failure) {
            return error(400, failure.getMessage());
        }
    }

    @PutMapping(value = "/internal/markers", consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<Map<String, Object>> saveMarkers(@RequestParam(name = "folder", defaultValue = "") String folder,
                                                    @RequestBody JsonNode body) {
        AdapterSession adapter = registry.find(folder.isEmpty() ? null : folder);
        if (adapter == null) {
            return error(404, "Unknown PLC: " + folder);
        }
        try {
            Map<String, String> names = new LinkedHashMap<>();
            body.path("names").properties().forEach(e -> names.put(e.getKey(), e.getValue().asText("")));
            MarkerInventory.Inventory inventory = markers.save(adapter.folderName(), names, body.get("devices"),
                    body.get("comments"), body.get("stations"), body.get("actions"),
                    body.get("derivedActions"));
            return ResponseEntity.ok(Map.of("ok", true, "result", "Saved", "names", inventory.names(),
                    "devices", inventory.devices(), "stations", inventory.stations(),
                    "actions", inventory.actions()));
        } catch (IOException | IllegalArgumentException failure) {
            return error(400, failure.getMessage());
        }
    }

    @DeleteMapping("/internal/adapters/{name}")
    ResponseEntity<Map<String, Object>> deleteAdapter(HttpServletRequest request, @PathVariable String name) {
        try {
            registry.remove(name);
            markers.remove(name);
            projects.remove(name);
            return ok("Removed /" + name + "/");
        } catch (IOException | IllegalArgumentException failure) {
            return error(400, failure.getMessage());
        }
    }


    @RequestMapping(value = {"/api/v1", "/api/v1/**", "/{folder}/api/v1", "/{folder}/api/v1/**"},
            produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<Map<String, Object>> rest(HttpServletRequest request,
                                              @PathVariable(name = "folder", required = false) String folder,
                                              @RequestBody(required = false) JsonNode body) {
        AdapterSession adapter = registry.find(folder);
        if (adapter == null) {
            return error(404, "Unknown folder: " + folder);
        }
        String uri = request.getRequestURI();
        String relative = uri.substring(uri.indexOf("/api/v1") + "/api/v1".length());
        List<String> path = Arrays.stream(relative.split("/")).filter(s -> !s.isEmpty()).toList();
        String method = request.getMethod();
        try {
            if (path.isEmpty()) {
                return okResult(Map.of("name", "PlcDock REST API", "version", "v1"));
            }
            return switch (path.getFirst()) {
                case "instances" -> path.size() == 1 && method.equals("GET")
                        ? ResponseEntity.ok(Map.of("ok", true, "instances", registry.list()))
                        : error(404, "Not found");
                case "system" -> system(adapter, method, path);
                case "connection" -> connection(adapter, method, path, body);
                case "device" -> device(adapter, method, path, body);
                case "macros" -> macros(adapter, method, path, body, "true".equalsIgnoreCase(request.getParameter("dry")));
                default -> error(404, "Not found");
            };
        } catch (IllegalArgumentException failure) {
            return error(400, failure.getMessage());
        }
    }

    /** The macros of this PLC: list, read, save, delete and run (with {@code dry} only reading and reporting). */
    private ResponseEntity<Map<String, Object>> macros(AdapterSession adapter, String method, List<String> path,
                                                       JsonNode body, boolean dryParameter) {
        String plc = adapter.name();
        if (path.size() == 1 && method.equals("GET")) {
            return okResult(Map.of("macros", macroStore.list(plc)));
        }
        if (path.size() == 2) {
            String reference = decoded(path.get(1));
            JsonNode existing = macroStore.find(plc, reference);
            try {
                switch (method) {
                    case "GET" -> {
                        return existing == null ? error(404, "Unknown macro: " + reference) : okResult(existing);
                    }
                    case "PUT" -> {
                        if (body == null) {
                            return error(400, "A macro is required");
                        }
                        return okResult(macroStore.save(plc, existing == null ? null : existing.path("id").asText(), body));
                    }
                    case "DELETE" -> {
                        return macroStore.delete(plc, reference) ? okResult(Map.of("deleted", reference))
                                : error(404, "Unknown macro: " + reference);
                    }
                    default -> {
                        return error(404, "Not found");
                    }
                }
            } catch (java.io.IOException failure) {
                return error(500, "Cannot save the macro: " + failure.getMessage());
            }
        }
        if (path.size() == 3 && path.get(2).equals("run") && method.equals("POST")) {
            String reference = decoded(path.get(1));
            if (macroStore.find(plc, reference) == null) {
                return error(404, "Unknown macro: " + reference);
            }
            boolean dry = dryParameter || node(body, "dry").asBoolean(false);
            MacroRunner.Result run = commands.runMacroLogged(adapter, reference, dry);
            polls.invalidate(adapter);
            Map<String, Object> result = new LinkedHashMap<>();
            result.put("macro", reference);
            result.put("status", run.status());
            result.put("message", run.message());
            result.put("dry", dry);
            result.put("steps", run.steps());
            if (run.status().equals(MacroRunner.FAILED)) {
                Map<String, Object> failed = new LinkedHashMap<>();
                failed.put("ok", false);
                failed.put("error", run.message());
                failed.put("result", result);
                return ResponseEntity.status(409).body(failed);
            }
            return okResult(result);
        }
        return error(404, "Not found");
    }

    /** A path part as the caller meant it: the server hands it over undecoded, and macro names can have spaces and umlauts. */
    private static String decoded(String part) {
        try {
            return org.springframework.web.util.UriUtils.decode(part, java.nio.charset.StandardCharsets.UTF_8);
        } catch (IllegalArgumentException malformed) {
            return part;
        }
    }

    private ResponseEntity<Map<String, Object>> system(AdapterSession adapter, String method, List<String> path) {
        if (!method.equals("GET")) {
            return error(404, "Not found");
        }
        if (path.size() == 1) {
            Map<String, Object> result = new LinkedHashMap<>();
            result.put("name", "PlcDock");
            result.put("instance", RestShapes.connection(adapter.info()));
            return okResult(result);
        }
        if (path.size() == 2) {
            return switch (path.get(1)) {
                case "error" -> okResult(Map.of("lastError", adapter.lastError()));
                case "connections" -> okResult(Map.of("connections", registry.connectionList()));
                default -> error(404, "Unknown system resource: " + path.get(1));
            };
        }
        return error(404, "Not found");
    }

    private ResponseEntity<Map<String, Object>> connection(AdapterSession adapter, String method,
                                                           List<String> path, JsonNode body) {
        if (path.size() == 1 && method.equals("GET")) {
            return okResult(RestShapes.connection(adapter.info()));
        }
        if (path.size() != 2) {
            return error(404, "Not found");
        }
        return switch (path.get(1) + " " + method) {
            case "baudrate GET" -> typed(adapter, "getcurrent_baudrate", List.of(),
                    text -> Map.of("baudRate", RestShapes.number(text)));
            case "waitingtime GET" -> typed(adapter, "get_userwaitingtime", List.of(),
                    text -> Map.of("waitingTimeMs", RestShapes.number(text)));
            case "waitingtime PUT" -> typed(adapter, "set_userwaitingtime", List.of(integer(body, "ms")),
                    text -> Map.of("waitingTimeMs", RestShapes.number(text)));
            case "com POST" -> changed(adapter, "open_comport", List.of(integer(body, "port"), integer(body, "baud")));
            case "com DELETE" -> changed(adapter, "close_comport", List.of());
            case "ethernet POST" -> changed(adapter, "open_ethernetport", List.of(string(body, "ip"),
                    integer(body, "port"), integer(body, "baud"), node(body, "noBaudScan").asBoolean() ? "1" : "0"));
            case "ethernet DELETE" -> changed(adapter, "close_ethernetport", List.of());
            case "tcp GET" -> typed(adapter, "test_tcp", List.of(),
                    text -> Map.of("connected", true, "endpoint", adapter.endpoint()));
            case "identify GET" -> typed(adapter, "identify", List.of(),
                    text -> Map.of("device", RestShapes.payload(text).replaceFirst("^EASY device ", "")));
            default -> error(405, "Method not allowed");
        };
    }

    private ResponseEntity<Map<String, Object>> device(AdapterSession adapter, String method,
                                                       List<String> path, JsonNode body) {
        if (path.size() < 3 || !isInteger(path.get(1))) {
            return error(404, "Not found");
        }
        String netId = path.get(1);
        String resource = path.get(2);
        return switch (resource + " " + method) {
            case "clock GET" -> typed(adapter, "read_clock", List.of(netId), RestShapes::clock);
            case "key POST" -> {
                Integer code = DisplayLayouts.keyCodes().get(string(body, "key"));
                if (code == null) {
                    yield error(400, "Unknown key, known: " + String.join(", ", DisplayLayouts.keyCodes().keySet()));
                }
                yield done(adapter, "press_key", List.of(netId, String.valueOf(code)));
            }
            case "info GET" -> typed(adapter, "read_info", List.of(netId), RestShapes::info);
            case "display GET" -> cachedTyped(adapter, "display", netId, DISPLAY_POLL_MILLIS, "read_display", RestShapes::display);
            case "clock PUT" -> writeClock(adapter, netId, body);
            case "start POST" -> done(adapter, "start_program", List.of(netId));
            case "stop POST" -> done(adapter, "stop_program", List.of(netId));
            case "unlock POST" -> done(adapter, "unlock_device", List.of(netId, string(body, "password")));
            case "lock POST" -> done(adapter, "lock_device", List.of(netId));
            case "objects GET", "objects PUT", "yeartimeswitch GET", "yeartimeswitch PUT",
                 "7daytimeswitch GET", "7daytimeswitch PUT" -> indexed(adapter, method, path, body);
            default -> error(404, "Unknown device resource: " + resource);
        };
    }

    private ResponseEntity<Map<String, Object>> writeClock(AdapterSession adapter, String netId, JsonNode body) {
        List<String> values = List.of(integer(body, "year"), integer(body, "month"), integer(body, "day"),
                integer(body, "hour"), integer(body, "minute"));
        List<String> args = new ArrayList<>(List.of(netId));
        args.addAll(values);
        return typed(adapter, "write_clock", args, text -> RestShapes.clock(Integer.parseInt(values.get(0)),
                Integer.parseInt(values.get(1)), Integer.parseInt(values.get(2)), Integer.parseInt(values.get(3)),
                Integer.parseInt(values.get(4))));
    }

    private ResponseEntity<Map<String, Object>> indexed(AdapterSession adapter, String method,
                                                        List<String> path, JsonNode body) {
        String resource = path.get(2);
        if (resource.equals("objects") && method.equals("GET") && path.size() == 5
                && isInteger(path.get(3)) && path.get(4).equals("scan")) {
            return scanObject(adapter, Integer.parseInt(path.get(1)), Integer.parseInt(path.get(3)));
        }
        if (resource.equals("objects") && method.equals("GET") && path.size() == 6
                && isInteger(path.get(3)) && isInteger(path.get(4)) && path.get(5).equals("value")) {
            List<String> args = List.of(path.get(1), path.get(3), path.get(4));
            return operand(adapter, args, "read_operand", args, null);
        }
        if (path.size() < 5 || !isInteger(path.get(3)) || !isInteger(path.get(4))) {
            return error(404, "Unknown device resource: " + resource);
        }
        List<String> args = List.of(path.get(1), path.get(3), path.get(4));
        if (resource.equals("objects")) {
            if (method.equals("GET")) {
                return operand(adapter, args, "read_object_value", args, null);
            }
            if (body == null || !body.isObject()) {
                return error(400, "JSON body required");
            }
            String length = integer(body, "length");
            JsonNode pulse = body.get("pulse");
            Map<String, Object> echo = new LinkedHashMap<>();
            echo.put("length", Integer.parseInt(length));
            String value;
            if (pulse == null) {
                value = integer(body, "value");
            } else {
                value = String.join("|", integer(pulse, "on"), integer(pulse, "off"), integer(pulse, "ms"));
                echo.put("pulse", Map.of("on", pulse.get("on").asInt(), "off", pulse.get("off").asInt(),
                        "ms", pulse.get("ms").asInt()));
            }
            return operand(adapter, args, "write_object_value",
                    List.of(args.get(0), args.get(1), args.get(2), length, value), echo);
        }
        boolean year = resource.equals("yeartimeswitch");
        String field = "channel_" + resource;
        java.util.function.Function<String, Map<String, Object>> shape = year ? RestShapes::yearSwitch : RestShapes::daySwitch;
        List<String> verbArgs = new ArrayList<>(args);
        String verb = "read_" + field;
        if (!method.equals("GET")) {
            if (body == null || !body.isObject()) {
                return error(400, "JSON body required");
            }
            verbArgs.addAll(year ? RestShapes.yearArguments(body) : RestShapes.dayArguments(body));
            verb = "write_" + field;
        }
        return typed(adapter, verb, verbArgs, text -> {
            Map<String, Object> result = new LinkedHashMap<>();
            result.put("net", Integer.parseInt(args.get(0)));
            result.put("index", Integer.parseInt(args.get(1)));
            result.put("channel", Integer.parseInt(args.get(2)));
            result.putAll(shape.apply(text));
            return result;
        });
    }

    private static int nameNet() {
        try {
            var attributes = org.springframework.web.context.request.RequestContextHolder.getRequestAttributes();
            String value = attributes instanceof org.springframework.web.context.request.ServletRequestAttributes servlet
                    ? servlet.getRequest().getParameter("nameNet") : null;
            int net = value == null ? 1 : Integer.parseInt(value);
            return net >= 1 && net <= 8 ? net : 1;
        } catch (RuntimeException invalid) {
            return 1;
        }
    }

    private ResponseEntity<Map<String, Object>> scanObject(AdapterSession adapter, int netId, int object) {
        try {
            var values = polls.get(adapter, "scan", netId, object, scanPollMillis(object),
                    () -> commands.scanObject(adapter, netId, object));
            var names = markers.names(adapter.folderName());
            var rows = values.stream().map(value -> Map.of(
                    "index", value.index(), "value", value.value(),
                    "name", names.getOrDefault(netId + "." + object + "." + value.index(),
                            // the directly attached controller is NET-ID 0 on the wire; its names are kept under its real NET-ID
                            // (nameNet, default 1)
                            netId == 0 ? names.getOrDefault(nameNet() + "." + object + "." + value.index(), "") : ""))).toList();
            return ResponseEntity.ok(Map.of("ok", true, "net", netId, "object", object, "markers", rows));
        } catch (IOException failure) {
            return error(502, failure.getMessage());
        }
    }

    /**
     * Reads or writes an operand: net, object, index and value as numbers, plus PLC, device, type and the saved text of the
     * operand when the project knows them. {@code echo} adds what a write sent (length, pulse); without a value in the
     * answer of a pulse the value is left out.
     */
    private ResponseEntity<Map<String, Object>> operand(AdapterSession adapter, List<String> operand, String verb,
                                                        List<String> verbArgs, Map<String, Object> echo) {
        String text = commands.execute(adapter, verb, verbArgs);
        if (verb.startsWith("write")) {
            polls.invalidate(adapter);
        }
        if (text.startsWith("ERROR ")) {
            return failure(text);
        }
        String net = operand.get(0), object = operand.get(1), index = operand.get(2);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("net", Integer.parseInt(net));
        result.put("object", Integer.parseInt(object));
        result.put("index", Integer.parseInt(index));
        if (echo != null) {
            result.putAll(echo);
        }
        String answer = RestShapes.payload(text);
        if (answer.matches("-?\\d+")) {
            result.put("value", Integer.parseInt(answer));
        }
        String folder = adapter.folderName();
        MarkerInventory.Inventory inventory = markers.inventory(folder);
        result.put("plc", folder.isEmpty() ? "/" : folder);
        result.put("type", object.equals("4") ? "marker" : "object");
        inventory.devices().stream().filter(device -> String.valueOf(device.net()).equals(net)).findFirst()
                .ifPresent(device -> result.put("device", device.name()));
        String saved = inventory.names().get(net + "." + object + "." + index);
        if (saved != null && !saved.isEmpty()) {
            result.put("text", saved);
        }
        return okResult(result);
    }

    /** Runs a command and turns its text answer into the result object. */
    private ResponseEntity<Map<String, Object>> typed(AdapterSession adapter, String verb, List<String> args,
                                                      java.util.function.Function<String, Object> shape) {
        String text = commands.execute(adapter, verb, args);
        return text.startsWith("ERROR ") ? failure(text) : okResult(shape.apply(text));
    }

    /** Runs a command without a result value. */
    private static final long DISPLAY_POLL_MILLIS = 400;

    /** Markers, the network bits and the value pages need many requests: they are read less often. */
    private static long scanPollMillis(int object) {
        return switch (object) {
            case 4, 11, 12, 17, 18, 19, 10, 8, 9 -> 3000;
            default -> 1000;
        };
    }

    /** Like {@link #typed}, but the answer comes from the server-side poll of that source. */
    private ResponseEntity<Map<String, Object>> cachedTyped(AdapterSession adapter, String kind, String netId, long interval,
                                                            String verb, java.util.function.Function<String, Object> shape) {
        try {
            String text = polls.get(adapter, kind, Integer.parseInt(netId), 0, interval,
                    // a poll runs every few hundred milliseconds: quiet, so it fills neither the live log nor the history
                    () -> commands.execute(adapter, verb + " " + netId, true));
            return text.startsWith("ERROR ") ? failure(text) : okResult(shape.apply(text));
        } catch (IOException | RuntimeException failure) {
            return error(502, String.valueOf(failure.getMessage()));
        }
    }

    private ResponseEntity<Map<String, Object>> done(AdapterSession adapter, String verb, List<String> args) {
        String text = commands.execute(adapter, verb, args);
        polls.invalidate(adapter);
        return text.startsWith("ERROR ") ? failure(text) : ResponseEntity.ok(Map.of("ok", true));
    }

    /** Runs a command that opens or closes the connection and returns the connection as it is afterwards. */
    private ResponseEntity<Map<String, Object>> changed(AdapterSession adapter, String verb, List<String> args) {
        String text = commands.execute(adapter, verb, args);
        return text.startsWith("ERROR ") ? failure(text) : okResult(RestShapes.connection(adapter.info()));
    }

    private static JsonNode node(JsonNode body, String key) {
        return body == null ? tools.jackson.databind.node.MissingNode.getInstance() : body.path(key);
    }

    private static String integer(JsonNode body, String key) {
        JsonNode value = node(body, key);
        if (!value.isIntegralNumber() || !value.canConvertToInt()) {
            throw new IllegalArgumentException("Required: " + key + " (integer)");
        }
        return value.asText();
    }

    private static String string(JsonNode body, String key) {
        JsonNode value = node(body, key);
        if (!value.isTextual()) {
            throw new IllegalArgumentException("Required: " + key + " (string)");
        }
        return value.asText();
    }

    private static boolean isInteger(String value) {
        try {
            Integer.parseInt(value);
            return true;
        } catch (NumberFormatException ignored) {
            return false;
        }
    }

    private static ResponseEntity<Map<String, Object>> ok(String result) {
        return ResponseEntity.ok(Map.of("ok", true, "result", result));
    }

    private static ResponseEntity<Map<String, Object>> okResult(Object result) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("ok", true);
        body.put("result", result);
        return ResponseEntity.ok(body);
    }

    /** Error of a command: the message, the DLL result code when the device or the function block caused it. */
    private static ResponseEntity<Map<String, Object>> failure(String commandResult) {
        String text = commandResult.substring("ERROR ".length()).strip();
        String message = text.lines().findFirst().orElse(text);
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("ok", false);
        body.put("error", message);
        if (message.startsWith("Device adverse response")) {
            body.put("code", "DEVICE_ADVERSE_RESPONSE");
            body.put("number", 2);
            var code = java.util.regex.Pattern.compile("Device error: (\\d+)").matcher(text);
            if (code.find()) {
                body.put("deviceError", Integer.parseInt(code.group(1)));
            }
        } else if (message.equals("Function block does not exist")) {
            body.put("code", "FB_NOT_EXIST");
            body.put("number", 12);
        } else if (message.equals("Function block has no constant parameter")) {
            body.put("code", "FB_NO_CONSTANT_PARAMETER");
            body.put("number", 13);
        }
        return ResponseEntity.status(400).body(body);
    }

    private static ResponseEntity<Map<String, Object>> error(int status, String reason) {
        return ResponseEntity.status(status).body(Map.of("ok", false, "error", reason));
    }
}
