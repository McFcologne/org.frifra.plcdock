package org.frifra.plcdock.server;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.util.HashSet;
import java.util.Set;
import org.junit.jupiter.api.Test;

class MockModelTest {
    private static final ObjectMapper MAPPER = JsonMapper.builder()
            .disable(DeserializationFeature.FAIL_ON_NULL_FOR_PRIMITIVES).build();

    /** One rung: rail 1 -> contact I1 (nodes 1 to 2) -> coil of the given type, number and function. */
    private static MockModel.Simulation rung(int coilType, int fn) throws Exception {
        return MockModel.parse(MAPPER.readTree("""
                {"version":1,"nets":[{"net":1,"rails":[1],"edges":[[1,2,1,1,false]],
                 "coils":[{"node":2,"type":%d,"number":1,"fn":%d}]}]}""".formatted(coilType, fn))).simulation();
    }

    private static int bit(byte[] image) {
        return image[0] & 1;
    }

    @Test
    void contactorFollowsItsInput() throws Exception {
        var simulation = rung(3, 1);
        long base = System.currentTimeMillis();
        Set<Integer> seen = new HashSet<>();
        for (int second = 0; second < 6000; second += 3) {
            long now = base + second * 1000L;
            int input = bit(simulation.image(1, 0, now));
            assertEquals(input, bit(simulation.image(1, 1, now)), "Q1 follows I1 at " + second + " s");
            seen.add(input);
        }
        assertEquals(Set.of(0, 1), seen, "the input switches");
    }

    @Test
    void impulseRelayTogglesOnEveryRisingEdge() throws Exception {
        var simulation = rung(3, 2);
        long base = System.currentTimeMillis();
        int edges = 0, previous = 0;
        for (int second = 0; second < 6000; second += 3) {
            long now = base + second * 1000L;
            int input = bit(simulation.image(1, 0, now));
            if (input == 1 && previous == 0) edges++;
            previous = input;
            assertEquals(edges % 2, bit(simulation.image(1, 1, now)));
        }
        assertTrue(edges > 2);
    }

    @Test
    void setCoilLatches() throws Exception {
        var simulation = rung(6, 3);
        long base = System.currentTimeMillis();
        int latched = 0;
        for (int second = 0; second < 6000; second += 3) {
            long now = base + second * 1000L;
            int marker = bit(simulation.image(1, 4, now));
            assertTrue(marker >= latched, "a set coil never drops by itself");
            latched = marker;
        }
        assertEquals(1, latched);
    }

    @Test
    void unsupportedContactsStayOpenAndClientWritesMarkers() throws Exception {
        var simulation = MockModel.parse(MAPPER.readTree("""
                {"version":1,"nets":[{"net":1,"rails":[1],"edges":[[1,2,294,1,false]],
                 "coils":[{"node":2,"type":3,"number":1,"fn":1}]}]}""")).simulation();
        assertEquals(0, bit(simulation.image(1, 1, System.currentTimeMillis())));
        simulation.writeMarker(1, 9, true);
        assertEquals(2, simulation.image(1, 4, System.currentTimeMillis())[1]);
    }

    @Test
    void thePlcAnswersFromTheSimulatedImages() throws Exception {
        var model = MockModel.parse(MAPPER.readTree("""
                {"version":1,"nets":[{"net":1,"rails":[1],"edges":[[1,2]],
                 "coils":[{"node":2,"type":3,"number":3,"fn":1},{"node":2,"type":6,"number":2,"fn":1}]}]}"""));
        MockPlc plc = new MockPlc(MockPlc.Mode.RAW);
        plc.simulation(model.simulation());
        try (ServerSocket server = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            Thread thread = new Thread(() -> {
                try (var client = server.accept()) {
                    plc.serve(client);
                } catch (Exception ignored) {
                    // the test ends the connection
                }
            });
            thread.setDaemon(true);
            thread.start();
            AdapterSession session = new AdapterSession("t", 0, "127.0.0.1", server.getLocalPort(), "raw", 9600, 2000, 2000, 0, false);
            var outputs = session.scanObject(1, 1);
            assertEquals(1, outputs.get(2).value(), "Q3 is energised");
            assertEquals(0, outputs.get(0).value());
            var markers = session.scanObject(1, 4);
            assertEquals(1, markers.get(1).value(), "M2 is energised");
            session.close();
        }
    }
}
