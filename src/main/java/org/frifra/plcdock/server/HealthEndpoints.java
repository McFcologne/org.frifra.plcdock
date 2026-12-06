package org.frifra.plcdock.server;

import tools.jackson.databind.JsonNode;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Health status of the PLC connections and the InfluxDB reporting settings. */
@RestController
final class HealthEndpoints {
    private final HealthMonitor monitor;
    private final CaptureEndpoint capture;

    HealthEndpoints(HealthMonitor monitor, CaptureEndpoint capture) {
        this.monitor = monitor;
        this.capture = capture;
    }

    @GetMapping(value = "/internal/developer", produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<Map<String, Object>> developer() {
        return ResponseEntity.ok(capture.state());
    }

    @PutMapping(value = "/internal/developer", consumes = MediaType.APPLICATION_JSON_VALUE,
            produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<Map<String, Object>> saveDeveloper(@RequestBody JsonNode body) {
        try {
            capture.save(new CaptureEndpoint.Config(body.path("enabled").asBoolean(false), body.path("port").asInt(0),
                    body.path("plc").asText(AdapterRegistry.DEFAULT), body.path("network").asBoolean(false),
                    body.path("mock").asBoolean(false), body.path("device").asText("CLASSIC_16"),
                    body.path("basePort").asInt(CaptureEndpoint.DEFAULT_BASE_PORT),
                    CaptureEndpoint.entriesOf(body.path("entries")), CaptureEndpoint.textsOf(body.path("allowedIps")),
                    body.path("parallel").asBoolean(false)));
            return ResponseEntity.ok(capture.state());
        } catch (IOException | IllegalArgumentException failure) {
            return ResponseEntity.status(400).body(Map.of("ok", false, "error", String.valueOf(failure.getMessage())));
        }
    }

    @GetMapping(value = "/internal/developer/status", produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<Map<String, Object>> developerStatus() {
        return ResponseEntity.ok(capture.status());
    }

    @GetMapping(value = "/internal/developer/live", produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<Map<String, Object>> live(@org.springframework.web.bind.annotation.RequestParam(defaultValue = "0") long since) {
        return ResponseEntity.ok(capture.liveSince(since));
    }

    @PostMapping(value = "/internal/developer/probe-dll/fetch", produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<Map<String, Object>> fetchDll() {
        try {
            capture.fetchDll();
            return ResponseEntity.ok(capture.state());
        } catch (IOException | IllegalArgumentException failure) {
            return ResponseEntity.status(400).body(Map.of("ok", false, "error", String.valueOf(failure.getMessage())));
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return ResponseEntity.status(500).body(Map.of("ok", false, "error", "Interrupted"));
        }
    }

    @PutMapping(value = "/internal/developer/probe-dll", consumes = MediaType.APPLICATION_OCTET_STREAM_VALUE,
            produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<Map<String, Object>> uploadDll(@RequestBody byte[] body) {
        try {
            capture.storeDll(body);
            return ResponseEntity.ok(capture.state());
        } catch (IOException | IllegalArgumentException failure) {
            return ResponseEntity.status(400).body(Map.of("ok", false, "error", String.valueOf(failure.getMessage())));
        }
    }

    @GetMapping("/internal/developer/probe.zip")
    ResponseEntity<?> probe(@org.springframework.web.bind.annotation.RequestParam String host,
                            @org.springframework.web.bind.annotation.RequestParam(defaultValue = "false") boolean writes,
                            @org.springframework.web.bind.annotation.RequestParam(defaultValue = "0") int com,
                            @org.springframework.web.bind.annotation.RequestParam(defaultValue = "false") boolean safeWrites,
                            @org.springframework.web.bind.annotation.RequestParam(defaultValue = "") String entry) {
        try {
            return ResponseEntity.ok().contentType(MediaType.parseMediaType("application/zip"))
                    .header("Content-Disposition", "attachment; filename=\"plcdock-dll-probe.zip\"")
                    .body(capture.probePackage(host, writes, com, safeWrites, entry));
        } catch (IOException | IllegalArgumentException failure) {
            return ResponseEntity.status(400).body(Map.of("ok", false, "error", String.valueOf(failure.getMessage())));
        }
    }

    @GetMapping("/internal/developer/logs/{name}")
    ResponseEntity<org.springframework.core.io.Resource> captureLog(@org.springframework.web.bind.annotation.PathVariable String name) {
        java.nio.file.Path file = capture.logFile(name);
        if (file == null) {
            return ResponseEntity.notFound().build();
        }
        return ResponseEntity.ok().contentType(MediaType.TEXT_PLAIN)
                .header("Content-Disposition", "attachment; filename=\"" + file.getFileName() + "\"")
                .body(new org.springframework.core.io.FileSystemResource(file));
    }

    /**
     * Health of every configured PLC connection; 503 when one is not ok. The result of the last check is used when it
     * is younger than a minute, otherwise the connections are checked now (nothing is switched or sent to Influx).
     */
    @GetMapping(value = "/api/v1/health", produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<Map<String, Object>> health() {
        List<HealthMonitor.Result> results = monitor.freshResults(java.time.Duration.ofMinutes(1));
        boolean ok = results.stream().allMatch(HealthMonitor.Result::ok);
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("ok", ok);
        body.put("checked", !results.isEmpty());
        body.put("connections", results);
        return ResponseEntity.status(ok ? 200 : 503).body(body);
    }

    @GetMapping(value = "/internal/influx", produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<Map<String, Object>> influx() {
        return ResponseEntity.ok(state());
    }

    @PutMapping(value = "/internal/influx", consumes = MediaType.APPLICATION_JSON_VALUE,
            produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<Map<String, Object>> save(@RequestBody JsonNode body) {
        try {
            monitor.save(new HealthMonitor.Config(body.path("enabled").asBoolean(false), body.path("url").asText(""),
                    body.path("org").asText(""), body.path("bucket").asText(""), body.path("token").asText(""),
                    body.path("intervalMinutes").asInt(60), body.path("heartbeatMinutes").asInt(5), rules(body.path("track"))));
            return ResponseEntity.ok(state());
        } catch (IOException | IllegalArgumentException failure) {
            return ResponseEntity.status(400).body(Map.of("ok", false, "error", String.valueOf(failure.getMessage())));
        }
    }

    private static List<HealthMonitor.TrackRule> rules(JsonNode node) {
        List<HealthMonitor.TrackRule> rules = new java.util.ArrayList<>();
        for (JsonNode item : node) {
            List<Integer> indices = new java.util.ArrayList<>();
            item.path("indices").forEach(index -> indices.add(index.asInt()));
            rules.add(new HealthMonitor.TrackRule(item.hasNonNull("net") ? item.get("net").asInt() : null,
                    item.hasNonNull("object") ? item.get("object").asInt() : null, indices,
                    item.path("read").asBoolean(false), item.path("write").asBoolean(false)));
        }
        return rules;
    }

    /** Checks all connections now and reports them to Influx when it is enabled. */
    @PostMapping(value = "/internal/influx/run", produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<Map<String, Object>> run() {
        monitor.runNow();
        return ResponseEntity.ok(state());
    }

    private Map<String, Object> state() {
        HealthMonitor.Config config = monitor.config();
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("ok", true);
        body.put("enabled", config.enabled());
        body.put("url", config.url());
        body.put("org", config.org());
        body.put("bucket", config.bucket());
        body.put("tokenSet", !config.token().isEmpty());
        body.put("intervalMinutes", config.intervalMinutes());
        body.put("heartbeatMinutes", config.heartbeatMinutes());
        body.put("track", config.track());
        body.put("results", monitor.results());
        body.put("delivery", monitor.delivery());
        return body;
    }
}
