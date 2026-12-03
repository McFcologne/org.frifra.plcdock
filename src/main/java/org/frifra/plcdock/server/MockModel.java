package org.frifra.plcdock.server;

import com.fasterxml.jackson.databind.JsonNode;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The simplified circuit model of a project that the console builds when it reads the project (the client interprets
 * the E60 file, the server never does) and that the mock mode runs. Per station: the rails, the edges between cell ends
 * (a wire or a contact of a given operand) and the coils with the node where their power arrives. Power flows from the
 * rails through wires and closed contacts. Contacts of types other than I, R, Q, S, P and M (timers, counters, ...)
 * count as open, coils of other types do nothing. Nothing here is evidence of how a real device behaves.
 * <pre>{"version":1,"nets":[{"net":1,"rails":[n,...],"edges":[[from,to],[from,to,type,number,negated],...],
 *  "coils":[{"node":n,"type":3,"number":1,"fn":1}]}]}</pre>
 */
final class MockModel {
    static final int VERSION = 1;
    /** Process-image object per operand type (I, R, Q, S, P, M), as the explorer lists the objects. */
    private static final Map<Integer, Integer> OBJECT_OF_TYPE = Map.of(1, 0, 2, 2, 3, 1, 4, 3, 5, 5, 6, 4);
    private static final int[] IMAGE_BYTES = {2, 1, 2, 1, 16, 1};

    private record Edge(int from, int to, int type, int number, boolean negated) {}
    private record Coil(int node, int type, int number, int fn) {}
    private record Net(int net, List<Integer> rails, List<Edge> edges, List<Coil> coils) {}

    private final List<Net> nets = new ArrayList<>();

    static MockModel parse(JsonNode json) {
        if (json == null || json.path("version").asInt() != VERSION || !json.path("nets").isArray()) {
            throw new IllegalArgumentException("Not a mirror model of version " + VERSION);
        }
        MockModel model = new MockModel();
        for (JsonNode node : json.get("nets")) {
            List<Integer> rails = new ArrayList<>();
            node.path("rails").forEach(rail -> rails.add(rail.asInt()));
            List<Edge> edges = new ArrayList<>();
            for (JsonNode edge : node.path("edges")) {
                edges.add(edge.size() >= 5
                        ? new Edge(edge.get(0).asInt(), edge.get(1).asInt(), edge.get(2).asInt(), edge.get(3).asInt(), edge.get(4).asBoolean())
                        : new Edge(edge.get(0).asInt(), edge.get(1).asInt(), 0, 0, false));
            }
            List<Coil> coils = new ArrayList<>();
            for (JsonNode coil : node.path("coils")) {
                coils.add(new Coil(coil.path("node").asInt(), coil.path("type").asInt(), coil.path("number").asInt(), coil.path("fn").asInt()));
            }
            model.nets.add(new Net(node.path("net").asInt(), rails, edges, coils));
        }
        return model;
    }

    Simulation simulation() {
        return new Simulation(this);
    }

    /** The running state: process images per station and object, advanced by {@link #step}. */
    static final class Simulation {
        private final MockModel model;
        private final long started = System.currentTimeMillis();
        private final Map<Integer, byte[][]> images = new HashMap<>();
        private final Set<String> powered = new HashSet<>();

        private Simulation(MockModel model) {
            this.model = model;
            for (Net net : model.nets) {
                byte[][] image = new byte[IMAGE_BYTES.length][];
                for (int object = 0; object < IMAGE_BYTES.length; object++) {
                    image[object] = new byte[IMAGE_BYTES[object]];
                }
                images.put(net.net(), image);
            }
        }

        boolean knows(int net) {
            return images.containsKey(net);
        }

        /** The bytes of an object image (0 I, 1 Q, 2 R, 3 S, 4 M, 5 P) after a scan at the given time; null when the station is not in the model. */
        synchronized byte[] image(int net, int object, long now) {
            byte[][] image = images.get(net);
            if (image == null || object < 0 || object >= image.length) {
                return null;
            }
            scan(now);
            return image[object].clone();
        }

        /** A bit marker written by a client. */
        synchronized void writeMarker(int net, int index, boolean value) {
            byte[][] image = images.get(net);
            if (image != null && index >= 0 && index < image[4].length * 8) {
                setBit(image[4], index, value);
            }
        }

        private static boolean bit(byte[] image, int index) {
            return index >= 0 && index < image.length * 8 && (image[index / 8] >> (index % 8) & 1) != 0;
        }

        private static void setBit(byte[] image, int index, boolean value) {
            if (index < 0 || index >= image.length * 8) {
                return;
            }
            image[index / 8] = (byte) (value ? image[index / 8] | 1 << (index % 8) : image[index / 8] & ~(1 << (index % 8)));
        }

        /** Inputs follow a repeatable pseudo-random pattern: each one switches at its own period of 20 to 120 seconds. */
        private void drive(Net net, byte[][] image, long now) {
            long seconds = Math.max(0, (now - started) / 1000);
            for (Edge edge : net.edges()) {
                Integer object = OBJECT_OF_TYPE.get(edge.type());
                if (edge.type() == 0 || object == null || !(object == 0 || object == 2 || object == 5)) {
                    continue;
                }
                int index = edge.number() - 1;
                int hash = Integer.hashCode(net.net() * 7919 + object * 131 + edge.number() * 31);
                long period = 20 + Math.floorMod(hash, 101);
                long slot = seconds / period;
                int mixed = Integer.hashCode((int) (slot * 2654435761L) ^ hash);
                setBit(image[object], index, Math.floorMod(mixed, 3) == 0);
            }
        }

        private void scan(long now) {
            for (Net net : model.nets) {
                byte[][] image = images.get(net.net());
                drive(net, image, now);
                Set<Integer> power = new HashSet<>(net.rails());
                for (boolean grown = true; grown;) {
                    grown = false;
                    for (Edge edge : net.edges()) {
                        if (!power.contains(edge.from()) || power.contains(edge.to())) {
                            continue;
                        }
                        boolean closed = true;
                        if (edge.type() != 0) {
                            Integer object = OBJECT_OF_TYPE.get(edge.type());
                            closed = object != null && bit(image[object], edge.number() - 1) != edge.negated();
                        }
                        if (closed) {
                            power.add(edge.to());
                            grown = true;
                        }
                    }
                }
                for (Coil coil : net.coils()) {
                    Integer object = OBJECT_OF_TYPE.get(coil.type());
                    if (object == null || (object != 1 && object != 4)) {
                        continue;
                    }
                    String key = net.net() + ":" + coil.node() + ":" + coil.type() + ":" + coil.number();
                    boolean on = power.contains(coil.node());
                    boolean was = powered.contains(key);
                    if (on) powered.add(key); else powered.remove(key);
                    int index = coil.number() - 1;
                    switch (coil.fn()) {
                        case 2 -> { if (on && !was) setBit(image[object], index, !bit(image[object], index)); }
                        case 3 -> { if (on) setBit(image[object], index, true); }
                        case 4 -> { if (on) setBit(image[object], index, false); }
                        default -> setBit(image[object], index, on);
                    }
                }
            }
        }
    }
}
