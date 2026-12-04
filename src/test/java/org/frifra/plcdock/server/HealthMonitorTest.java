package org.frifra.plcdock.server;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import org.frifra.plcdock.protocol.EasyProtocol;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class HealthMonitorTest {
    private static final ObjectMapper MAPPER = JsonMapper.builder()
            .disable(DeserializationFeature.FAIL_ON_NULL_FOR_PRIMITIVES).build();

    private static HealthMonitor.TrackRule rule(Integer net, Integer object, List<Integer> indices, boolean read,
                                                boolean write) {
        return new HealthMonitor.TrackRule(net, object, indices, read, write);
    }

    @Test
    void theMostSpecificRuleDecides() {
        var everything = rule(null, null, List.of(), true, false);
        var markers = rule(null, 4, List.of(), true, true);
        var single = rule(1, 4, List.of(3), false, true);
        var config = new HealthMonitor.Config(true, "", "", "", "", 60, 5, List.of(everything, markers, single));
        assertEquals(single, rule(config, 1, 4, 3));
        assertEquals(markers, rule(config, 1, 4, 4));
        assertEquals(markers, rule(config, 2, 4, 3));
        assertEquals(everything, rule(config, 1, 0, 3));
    }

    private static HealthMonitor.TrackRule rule(HealthMonitor.Config config, int net, int object, int index) {
        try {
            var method = HealthMonitor.class.getDeclaredMethod("rule", HealthMonitor.Config.class, int.class, int.class,
                    int.class);
            method.setAccessible(true);
            return (HealthMonitor.TrackRule) method.invoke(null, config, net, object, index);
        } catch (ReflectiveOperationException failure) {
            throw new IllegalStateException(failure);
        }
    }

    private static HealthMonitor monitor(Path directory) throws Exception {
        var store = new SettingsStore(MAPPER, directory.toString());
        var registry = new AdapterRegistry(MAPPER, store, "", 100, "auto", 9600, 1000, 1000, 0, false);
        return new HealthMonitor(registry, store, MAPPER, new MarkerInventory(store));
    }

    @Test
    void oldSwitchSettingBecomesAWriteRule(@TempDir Path directory) throws Exception {
        var store = new SettingsStore(MAPPER, directory.toString());
        store.put("influx", MAPPER.readTree("""
                {"enabled":false,"url":"","org":"","bucket":"","token":"","intervalMinutes":60,"reportSwitches":true}"""));
        var registry = new AdapterRegistry(MAPPER, store, "", 100, "auto", 9600, 1000, 1000, 0, false);
        var monitor = new HealthMonitor(registry, store, MAPPER, new MarkerInventory(store));
        assertEquals(List.of(rule(null, null, List.of(), false, true)), monitor.config().track());
        assertEquals(5, monitor.config().heartbeatMinutes());
    }

    @Test
    void readsReportChangesAndWritesAreReported(@TempDir Path directory) throws Exception {
        List<String> bodies = new CopyOnWriteArrayList<>();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/api/v2/write", exchange -> {
            bodies.add(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            exchange.sendResponseHeaders(204, -1);
            exchange.close();
        });
        server.start();
        try {
            HealthMonitor monitor = monitor(directory);
            monitor.save(new HealthMonitor.Config(true, "http://127.0.0.1:" + server.getAddress().getPort(), "o", "b",
                    "t", 60, 5, List.of(rule(null, 4, List.of(), true, false), rule(1, 4, List.of(3), false, true))));
            AdapterSession adapter = new AdapterSession("cellar", 0, "127.0.0.1", 1, "raw", 9600, 1000, 1000, 0, false);

            monitor.observed(adapter, 1, 4, List.of(new EasyProtocol.ObjectSample(1, 0), new EasyProtocol.ObjectSample(2, 1),
                    new EasyProtocol.ObjectSample(3, 1)));
            monitor.observed(adapter, 1, 4, 1, 0);   // unchanged: nothing
            monitor.observed(adapter, 1, 4, 2, 0);   // changed
            monitor.observed(adapter, 1, 0, 1, 1);   // object type without a rule: nothing
            monitor.switched(adapter, 1, 4, 3, 1, 250);   // write of the single element
            monitor.switched(adapter, 1, 4, 5, 1, 0);     // marker 5 has no write rule: nothing
            monitor.flushPoints();

            List<String> lines = new ArrayList<>();
            bodies.forEach(body -> body.lines().forEach(lines::add));
            // I3 is read-ignored by its own rule (write only): marker 3 is not reported as read
            assertEquals(4, lines.size(), lines.toString());
            assertTrue(lines.get(0).startsWith("plcdock_element,plc=cellar,net=1,object=4,index=1,op=read value=0i,changed=true "), lines.get(0));
            assertTrue(lines.get(1).contains("index=2,op=read value=1i,changed=true"), lines.get(1));
            assertTrue(lines.get(2).contains("index=2,op=read value=0i,changed=true"), lines.get(2));
            assertTrue(lines.get(3).contains("index=3,op=write value=1i,pulse_ms=250i"), lines.get(3));
        } finally {
            server.stop(0);
        }
    }
}
