package org.frifra.plcdock.server;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import org.frifra.plcdock.protocol.EasyProtocol;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;

/**
 * Checks every configured PLC connection at a fixed interval (adapter reachable, PLC answers its EASY identification)
 * and reports healthy / not healthy to InfluxDB v2, together with how long the connection has been healthy. Optionally
 * element accesses are reported as points (measurement {@code plcdock_element}): every write, and a read whenever the
 * value changed plus a heartbeat for an unchanged value, so statistics and clean curves are made in Influx; nothing is
 * counted here. Which elements are reported is chosen by rules down to a single element. Settings section
 * {@code influx}; the last results are also served at {@code GET /api/v1/health}.
 */
@Service
final class HealthMonitor {
    private static final Logger LOG = LoggerFactory.getLogger(HealthMonitor.class);
    static final String MEASUREMENT = "plcdock_health";
    static final String ELEMENT_MEASUREMENT = "plcdock_element";
    private static final int MAX_PENDING_POINTS = 5000;
    private static final int MAX_TRACKED_ELEMENTS = 20000;

    /**
     * What is reported: net null = every station, object null = every object type, no indices = every element of it.
     * The most specific matching rule decides (element over object type over everything).
     */
    record TrackRule(Integer net, Integer object, List<Integer> indices, boolean read, boolean write) {
        TrackRule {
            indices = indices == null ? List.of() : List.copyOf(new TreeSet<>(indices));
        }

        int specificity(int forNet, int forObject, int forIndex) {
            if ((net != null && net != forNet) || (object != null && object != forObject)
                    || (!indices.isEmpty() && !indices.contains(forIndex))) {
                return -1;
            }
            return (indices.isEmpty() ? 0 : 4) + (object == null ? 0 : 2) + (net == null ? 0 : 1);
        }
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record Config(boolean enabled, String url, String org, String bucket, String token, int intervalMinutes,
                  int heartbeatMinutes, List<TrackRule> track) {
        Config {
            url = url == null ? "" : url.trim().replaceAll("/+$", "");
            org = org == null ? "" : org.trim();
            bucket = bucket == null ? "" : bucket.trim();
            token = token == null ? "" : token.trim();
            intervalMinutes = intervalMinutes <= 0 ? 60 : intervalMinutes;
            heartbeatMinutes = heartbeatMinutes <= 0 ? 5 : heartbeatMinutes;
            track = track == null ? List.of() : List.copyOf(track);
        }
    }

    private static Config disabled() {
        return new Config(false, "", "", "", "", 60, 5, List.of());
    }

    /** The last value of a read element and when it was last reported, to report changes and heartbeats only. */
    private record Seen(long value, long reportedAt) {}

    /**
     * state: ok | unreachable (adapter not reachable) | error (adapter reachable, PLC or protocol failed).
     * uptimeSeconds: how long the connection has been healthy without a failed check in between (0 when not ok).
     */
    record Result(String plc, String type, boolean ok, String state, long latencyMs, long uptimeSeconds,
                  String error, String time) {}

    record Delivery(boolean ok, String time, String error, int points, int status) {}

    private final AdapterRegistry registry;
    private final SettingsStore store;
    private final ObjectMapper mapper;
    private final MarkerInventory markers;
    private final HttpClient http = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).connectTimeout(Duration.ofSeconds(5)).build();
    private volatile Config config = disabled();
    private final Map<String, Result> results = new LinkedHashMap<>();
    private final Map<String, Instant> healthySince = new HashMap<>();
    private volatile Delivery delivery;
    private Instant nextRun = Instant.now().plusSeconds(60);
    private final ArrayDeque<String> pendingPoints = new ArrayDeque<>();
    private final Map<String, Seen> seen = new HashMap<>();

    HealthMonitor(AdapterRegistry registry, SettingsStore store, ObjectMapper mapper, MarkerInventory markers) {
        this.registry = registry;
        this.store = store;
        this.mapper = mapper;
        this.markers = markers;
        reload();
    }

    /** Takes over the influx section of the settings store, for example after an import. */
    final synchronized void reload() {
        try {
            var section = store.section("influx");
            config = section == null ? disabled() : migrate(section);
            synchronized (seen) {
                seen.clear();
            }
            nextRun = Instant.now().plusSeconds(60);
        } catch (IOException | RuntimeException failure) {
            LOG.warn("Cannot read the influx settings: {}", failure.getMessage());
        }
    }

    /** Settings from before the rules (reportSwitches) become one rule: write everything. */
    private Config migrate(JsonNode section) throws IOException {
        Config read = mapper.treeToValue(section, Config.class);
        if (section.path("reportSwitches").asBoolean(false) && !section.has("track")) {
            return new Config(read.enabled(), read.url(), read.org(), read.bucket(), read.token(),
                    read.intervalMinutes(), read.heartbeatMinutes(),
                    List.of(new TrackRule(null, null, List.of(), false, true)));
        }
        return read;
    }

    Config config() {
        return config;
    }

    Delivery delivery() {
        return delivery;
    }

    synchronized List<Result> results() {
        return List.copyOf(results.values());
    }

    /** An empty token keeps the stored one. */
    synchronized void save(Config submitted) throws IOException {
        Config next = new Config(submitted.enabled(), submitted.url(), submitted.org(), submitted.bucket(),
                submitted.token().isEmpty() ? config.token() : submitted.token(), submitted.intervalMinutes(),
                submitted.heartbeatMinutes(), submitted.track());
        if (next.enabled()) {
            if (!next.url().matches("https?://[^\\s/]+(/\\S*)?")) {
                throw new IllegalArgumentException("InfluxDB URL: http:// or https:// address required");
            }
            if (next.org().isEmpty() || next.bucket().isEmpty() || next.token().isEmpty()) {
                throw new IllegalArgumentException("InfluxDB: organization, bucket and token are required");
            }
        }
        if (next.intervalMinutes() > 1440) {
            throw new IllegalArgumentException("Interval: 1-1440 minutes");
        }
        if (next.heartbeatMinutes() > 1440) {
            throw new IllegalArgumentException("Heartbeat: 1-1440 minutes");
        }
        for (TrackRule rule : next.track()) {
            if ((rule.net() != null && (rule.net() < 0 || rule.net() > 255))
                    || (rule.object() != null && (rule.object() < 0 || rule.object() > 255))
                    || rule.indices().stream().anyMatch(index -> index < 0 || index > 65535)) {
                throw new IllegalArgumentException("Rule: NET-ID, object type or index out of range");
            }
        }
        store.put("influx", next);
        config = next;
        nextRun = Instant.now();
        synchronized (seen) {
            seen.clear();
        }
        LOG.info("Influx reporting {} (every {} min, {} element rule(s))", next.enabled() ? "on" : "off",
                next.intervalMinutes(), next.track().size());
    }

    @Scheduled(fixedDelay = 30_000)
    void tick() {
        synchronized (this) {
            if (!config.enabled() || Instant.now().isBefore(nextRun)) {
                return;
            }
            nextRun = Instant.now().plus(Duration.ofMinutes(config.intervalMinutes()));
        }
        // the schedule only reports the state of the connections: it never connects or asks the PLC itself, because the
        // adapter allows one connection and a periodic request would keep it occupied
        runNow(true, false);
    }

    /** Results of the last check; a check is run first when there is none or it is older than the given age. */
    List<Result> freshResults(Duration maxAge) {
        List<Result> current = results();
        boolean stale = current.isEmpty() || current.stream()
                .anyMatch(r -> Duration.between(Instant.parse(r.time()), Instant.now()).compareTo(maxAge) > 0);
        return stale ? runNow(false, true) : current;
    }

    /** Checks all PLC connections and reports them when Influx is enabled; returns the fresh results. */
    List<Result> runNow() {
        return runNow(true, true);
    }

    /** {@code active}: ask the PLC (connects if needed); otherwise only the state of the existing connection is reported. */
    private List<Result> runNow(boolean report, boolean active) {
        List<Result> fresh = new ArrayList<>();
        for (AdapterSession.Info info : registry.listConfigured()) {
            if (info.host().isEmpty()) {
                continue;
            }
            AdapterSession session = registry.find(info.name().equals(AdapterRegistry.DEFAULT) ? null : info.name());
            if (session != null) {
                fresh.add(active ? check(plcLabel(info.folder(), info.name()), info.type(), session) : passive(info, session));
            }
        }
        Config current = config;
        synchronized (this) {
            results.clear();
            fresh.forEach(r -> results.put(r.plc(), r));
        }
        if (report && current.enabled()) {
            delivery = post(current, healthLines(fresh));
        }
        return fresh;
    }

    /** The name that the user gave the PLC (its folder, e.g. "keller") for the plc tag; the internal name when there is none. */
    static String plcLabel(String folder, String name) {
        return folder == null || folder.isBlank() ? name : folder;
    }

    /**
     * The state of the connection without using it: connected or idle (no connection open, nothing wrong) is ok; a failed
     * last exchange is reported as it was. No request is sent, so the adapter stays free for other clients.
     */
    private Result passive(AdapterSession.Info info, AdapterSession session) {
        Instant now = Instant.now();
        String error = session.lastError();
        boolean failed = !info.connected() && error != null && !error.isEmpty() && !"0".equals(error);
        String plc = plcLabel(info.folder(), info.name());
        long uptime = 0;
        synchronized (this) {
            if (failed) {
                healthySince.remove(plc);
            } else {
                uptime = Duration.between(healthySince.computeIfAbsent(plc, key -> now), now).toSeconds();
            }
        }
        if (failed) {
            return new Result(plc, info.type(), false, error.startsWith("TCP connection") ? "unreachable" : "error", 0, 0,
                    error, now.toString());
        }
        return new Result(plc, info.type(), true, info.connected() ? "connected" : "idle", 0, uptime, "", now.toString());
    }

    private Result check(String plc, String type, AdapterSession session) {
        long started = System.nanoTime();
        Instant now = Instant.now();
        try {
            session.healthCheck();
            long latency = (System.nanoTime() - started) / 1_000_000;
            long uptime;
            synchronized (this) {
                uptime = Duration.between(healthySince.computeIfAbsent(plc, key -> now), now).toSeconds();
            }
            return new Result(plc, type, true, "ok", latency, uptime, "", now.toString());
        } catch (IOException | RuntimeException failure) {
            String message = failure.getMessage() == null ? failure.getClass().getSimpleName() : failure.getMessage();
            synchronized (this) {
                healthySince.remove(plc);
            }
            return new Result(plc, type, false, message.startsWith("TCP connection") ? "unreachable" : "error",
                    (System.nanoTime() - started) / 1_000_000, 0, message, now.toString());
        }
    }

    /** The rule that decides for an element: the most specific one that matches, null when none does. */
    private static TrackRule rule(Config current, int net, int object, int index) {
        TrackRule best = null;
        int bestScore = -1;
        for (TrackRule candidate : current.track()) {
            int score = candidate.specificity(net, object, index);
            if (score > bestScore) {
                best = candidate;
                bestScore = score;
            }
        }
        return best;
    }

    /** Called after a successful write; queues one point when a rule asks for writes of this element. */
    void switched(AdapterSession adapter, int net, int object, int index, int value, int pulseMillis) {
        Config current = config;
        if (!current.enabled()) {
            return;
        }
        TrackRule rule = rule(current, net, object, index);
        if (rule != null && rule.write()) {
            queue(point(adapter, null, "write", net, object, index, value, pulseMillis, null));
        }
    }

    /** One value that was read; reported when it changed (or is the first one seen) or at the heartbeat. */
    void observed(AdapterSession adapter, int net, int object, int index, long value) {
        observed(adapter, net, object, List.of(new EasyProtocol.ObjectSample(index, value)));
    }

    /** The values of a read of one object type. */
    void observed(AdapterSession adapter, int net, int object, List<EasyProtocol.ObjectSample> samples) {
        Config current = config;
        if (!current.enabled() || current.track().isEmpty()) {
            return;
        }
        long now = System.currentTimeMillis();
        long heartbeat = current.heartbeatMinutes() * 60_000L;
        MarkerInventory.Inventory[] inventory = new MarkerInventory.Inventory[1];
        for (EasyProtocol.ObjectSample sample : samples) {
            TrackRule rule = rule(current, net, object, sample.index());
            if (rule == null || !rule.read()) {
                continue;
            }
            String key = adapter.name() + '|' + net + '|' + object + '|' + sample.index();
            Boolean changed = null;
            synchronized (seen) {
                Seen last = seen.get(key);
                if (last == null || last.value() != sample.value()) {
                    changed = true;
                } else if (now - last.reportedAt() >= heartbeat) {
                    changed = false;
                }
                if (changed != null) {
                    if (seen.size() >= MAX_TRACKED_ELEMENTS && last == null) {
                        seen.clear();
                    }
                    seen.put(key, new Seen(sample.value(), now));
                }
            }
            if (changed != null) {
                if (inventory[0] == null) {
                    inventory[0] = markers.inventory(adapter.folderName());
                }
                queue(point(adapter, inventory[0], "read", net, object, sample.index(), sample.value(), null, changed));
            }
        }
    }

    /** One line of line protocol; the stored names come from the project inventory (looked up when not given). */
    private String point(AdapterSession adapter, MarkerInventory.Inventory known, String op, int net, int object,
                         int index, long value, Integer pulseMillis, Boolean changed) {
        MarkerInventory.Inventory inventory = known != null ? known : markers.inventory(adapter.folderName());
        StringBuilder line = new StringBuilder(ELEMENT_MEASUREMENT).append(",plc=")
                .append(tag(plcLabel(adapter.folderName(), adapter.name()))).append(",net=").append(net).append(",object=").append(object)
                .append(",index=").append(index).append(",op=").append(op);
        inventory.devices().stream().filter(d -> d.net() == net).findFirst()
                .filter(d -> !d.name().isEmpty()).ifPresent(d -> line.append(",device=").append(tag(d.name())));
        line.append(" value=").append(value).append('i');
        String text = inventory.names().get(net + "." + object + "." + index);
        if (text != null && !text.isBlank()) {
            line.append(",text=\"").append(text(text)).append('"');
        }
        if (pulseMillis != null) {
            line.append(",pulse_ms=").append(pulseMillis).append('i');
        }
        if (changed != null) {
            line.append(",changed=").append(changed);
        }
        return line.append(' ').append(nanos(Instant.now())).toString();
    }

    private void queue(String line) {
        synchronized (pendingPoints) {
            if (pendingPoints.size() >= MAX_PENDING_POINTS) {
                pendingPoints.removeFirst();
            }
            pendingPoints.addLast(line);
        }
    }

    @Scheduled(fixedDelay = 5_000)
    void flushPoints() {
        Config current = config;
        List<String> batch;
        synchronized (pendingPoints) {
            if (pendingPoints.isEmpty()) {
                return;
            }
            if (!current.enabled() || current.track().isEmpty()) {
                pendingPoints.clear();
                return;
            }
            batch = new ArrayList<>(pendingPoints);
            pendingPoints.clear();
        }
        Delivery result = post(current, String.join("\n", batch) + "\n");
        delivery = result;
        if (!result.ok()) {
            synchronized (pendingPoints) {
                for (int i = batch.size() - 1; i >= 0 && pendingPoints.size() < MAX_PENDING_POINTS; i--) {
                    pendingPoints.addFirst(batch.get(i));
                }
            }
        }
    }

    private Delivery post(Config target, String body) {
        String time = Instant.now().toString();
        if (body.isBlank()) {
            return new Delivery(true, time, "", 0, 0);
        }
        int points = (int) body.lines().filter(line -> !line.isBlank()).count();
        try {
            URI uri = URI.create(target.url() + "/api/v2/write?precision=ns&org="
                    + URLEncoder.encode(target.org(), StandardCharsets.UTF_8) + "&bucket="
                    + URLEncoder.encode(target.bucket(), StandardCharsets.UTF_8));
            HttpResponse<String> response = http.send(HttpRequest.newBuilder(uri).timeout(Duration.ofSeconds(8))
                    .header("Authorization", "Token " + target.token())
                    .header("Content-Type", "text/plain; charset=utf-8")
                    .POST(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8)).build(),
                    HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() / 100 == 2) {
                LOG.info("Influx write: {} point(s) to {} (org {}, bucket {}), HTTP {}", points, target.url(),
                        target.org(), target.bucket(), response.statusCode());
                return new Delivery(true, time, "", points, response.statusCode());
            }
            String text = response.body() == null ? "" : response.body().strip();
            String error = "HTTP " + response.statusCode()
                    + (text.isEmpty() ? "" : ": " + text.substring(0, Math.min(200, text.length())));
            LOG.warn("Influx write failed: {}", error);
            return new Delivery(false, time, error, points, response.statusCode());
        } catch (IOException | RuntimeException failure) {
            LOG.warn("Influx write failed: {}", failure.getMessage());
            return new Delivery(false, time, String.valueOf(failure.getMessage()), points, 0);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return new Delivery(false, time, "interrupted", points, 0);
        }
    }

    static String healthLines(List<Result> list) {
        StringBuilder out = new StringBuilder();
        for (Result r : list) {
            out.append(MEASUREMENT).append(",plc=").append(tag(r.plc())).append(",type=").append(tag(r.type()))
                    .append(" ok=").append(r.ok() ? 1 : 0).append("i,latency_ms=").append(r.latencyMs())
                    .append("i,uptime_s=").append(r.uptimeSeconds())
                    .append("i,state=\"").append(text(r.state())).append("\",error=\"").append(text(r.error()))
                    .append("\" ").append(nanos(Instant.parse(r.time()))).append('\n');
        }
        return out.toString();
    }

    private static long nanos(Instant time) {
        return time.getEpochSecond() * 1_000_000_000L + time.getNano();
    }

    private static String tag(String value) {
        return value.replace("\\", "\\\\").replace(",", "\\,").replace(" ", "\\ ").replace("=", "\\=")
                .replaceAll("[\\r\\n]+", " ");
    }

    private static String text(String value) {
        return value.replace("\\", "\\\\").replace("\"", "\\\"").replaceAll("[\\r\\n]+", " ");
    }
}
