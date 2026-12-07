package org.frifra.plcdock.server;

import static org.junit.jupiter.api.Assertions.*;

import java.io.IOException;
import org.frifra.plcdock.testsupport.FakeAdapter;
import org.junit.jupiter.api.Test;

class AdapterSessionTest {
    private static AdapterSession session(FakeAdapter adapter, String mode) throws IOException {
        AdapterSession session = new AdapterSession("t", 0, "127.0.0.1", adapter.port(), mode, 9600, 2000, 1000, 0, false);
        return session;
    }

    @Test
    void rawModeTalksToAPlainAdapter() throws Exception {
        try (FakeAdapter adapter = new FakeAdapter(FakeAdapter.Mode.RAW)) {
            AdapterSession session = session(adapter, "raw");
            assertEquals(0x0204, session.identify());
            session.close();
        }
    }

    @Test
    void autoModeUsesRfc2217WhenTheAdapterSpeaksIt() throws Exception {
        try (FakeAdapter adapter = new FakeAdapter(FakeAdapter.Mode.RFC2217)) {
            AdapterSession session = session(adapter, "auto");
            assertEquals(0x0204, session.identify());
            assertFalse(adapter.serialOptions().isEmpty());
            session.close();
        }
    }

    @Test
    void recognisesAnotherPlcDockBySignature() throws Exception {
        try (FakeAdapter adapter = new FakeAdapter(FakeAdapter.Mode.RFC2217)) {
            adapter.signature("PlcDock 9.9");
            AdapterSession session = session(adapter, "auto");
            assertEquals(0x0204, session.identify());
            assertEquals("PlcDock 9.9", session.peerSignature());
            session.close();
        }
        try (FakeAdapter adapter = new FakeAdapter(FakeAdapter.Mode.RFC2217)) {
            adapter.signature("PlcDock 9.9");
            AdapterSession session = session(adapter, "auto");
            assertEquals("PlcDock 9.9", session.detectCascade());
            session.close();
        }
        try (FakeAdapter adapter = new FakeAdapter(FakeAdapter.Mode.RFC2217)) {
            adapter.signature("EXSYS EX-1311");
            AdapterSession session = session(adapter, "auto");
            assertEquals("EXSYS EX-1311", session.detectCascade());
            session.close();
        }
        try (FakeAdapter adapter = new FakeAdapter(FakeAdapter.Mode.RFC2217)) {
            AdapterSession session = session(adapter, "auto");
            assertEquals(0x0204, session.identify());
            assertEquals("", session.peerSignature());
            session.close();
        }
    }

    @Test
    void autoModeFallsBackToRawForAPlainAdapter() throws Exception {
        try (FakeAdapter adapter = new FakeAdapter(FakeAdapter.Mode.RAW)) {
            AdapterSession session = session(adapter, "auto");
            assertEquals(0x0204, session.identify());
            session.close();
        }
    }

    @Test
    void ownTrafficIsReportedToTheWireTap() throws Exception {
        try (FakeAdapter adapter = new FakeAdapter(FakeAdapter.Mode.RAW)) {
            java.util.List<String> seen = java.util.Collections.synchronizedList(new java.util.ArrayList<>());
            AdapterSession.wireTap = (plc, direction, data) -> seen.add(direction + " " + java.util.HexFormat.ofDelimiter(" ").formatHex(data));
            try {
                AdapterSession session = session(adapter, "raw");
                assertEquals(0x0204, session.identify());
                session.close();
            } finally {
                AdapterSession.wireTap = null;
            }
            assertTrue(seen.stream().anyMatch(l -> l.startsWith("> 45 07 00 00 80")), seen.toString());
            String received = seen.stream().filter(l -> l.startsWith("< ")).map(l -> l.substring(2)).collect(java.util.stream.Collectors.joining(" "));
            assertTrue(received.startsWith("65 06 00 00"), received);
        }
    }
}
