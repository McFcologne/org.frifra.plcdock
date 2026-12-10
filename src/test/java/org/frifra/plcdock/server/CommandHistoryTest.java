package org.frifra.plcdock.server;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class CommandHistoryTest {
    private static final ObjectMapper MAPPER = JsonMapper.builder().build();

    private static CommandHistory history(Path directory) {
        return new CommandHistory(MAPPER, new SettingsStore(MAPPER, directory.toString()));
    }

    @Test
    void everyCommandThatReachesTheServerIsEntered(@TempDir Path directory) {
        CommandHistory history = history(directory);
        ActivityLog log = new ActivityLog();
        log.history(history);
        ActivityLog.SOURCE.set("192.168.1.9 via 127.0.0.1");
        try {
            log.add("/keller/", "cmd", "WRITE_OBJECT_VALUE 1 4 5 1 1|0|14000");
            log.add("/keller/", "ok", "OK PULSE 1->0 (14000ms) async");
        } finally {
            ActivityLog.SOURCE.remove();
        }
        var entries = history.list();
        assertEquals(1, entries.size());
        assertEquals("WRITE_OBJECT_VALUE 1 4 5 1 1|0|14000", entries.get(0).command());
        assertEquals("keller", entries.get(0).folder());
        assertEquals("192.168.1.9 via 127.0.0.1", entries.get(0).source());
        assertNull(entries.get(0).client());
    }

    @Test
    void aConsoleIsToldApartAndSilentCallsStayOut(@TempDir Path directory) {
        CommandHistory history = history(directory);
        ActivityLog log = new ActivityLog();
        log.history(history);
        ActivityLog.CLIENT.set("console-1");
        try {
            log.add("/", "cmd", "show server");
            ActivityLog.SILENT.set(true);
            log.add("/", "cmd", "read_object_value 1 1 5");
        } finally {
            ActivityLog.SILENT.remove();
            ActivityLog.CLIENT.remove();
        }
        var entries = history.list();
        assertEquals(1, entries.size());
        assertEquals("console-1", entries.get(0).client());
        assertEquals("", entries.get(0).folder());
    }

    @Test
    void theSameCommandIsKeptOncePerCaller(@TempDir Path directory) {
        CommandHistory history = history(directory);
        history.record("show server", "keller", "10.0.0.1", null);
        history.record("show server", "keller", "10.0.0.1", null);
        history.record("show server", "keller", "10.0.0.2", null);
        history.record("show server", "keller", "10.0.0.1", "console-1");
        assertEquals(3, history.list().size());
        assertEquals("console-1", history.list().get(0).client());
        assertEquals("10.0.0.2", history.list().get(1).source());
    }

    @Test
    void anEntryFromBeforeCallersWereRecordedIsReplaced(@TempDir Path directory) {
        CommandHistory history = history(directory);
        history.record("run_macro flurlicht-an", "keller", null, null);
        history.record("run_macro flurlicht-an", "keller", "10.0.0.1", "console-1");
        assertEquals(1, history.list().size());
        assertEquals("console-1", history.list().get(0).client());
    }

    @Test
    void aSilentCommandStaysInTheLiveLogButNotInTheHistory(@TempDir Path directory) {
        ActivityLog log = new ActivityLog();
        CommandHistory history = history(directory);
        log.history(history);
        ActivityLog.SOURCE.set("10.0.0.5");
        ActivityLog.SILENT.set(true);
        try {
            log.add("/keller/", "cmd", "read_clock 1");
        } finally {
            ActivityLog.SOURCE.remove();
            ActivityLog.SILENT.remove();
        }
        assertEquals(1, log.since(0).size());
        assertEquals("10.0.0.5", log.since(0).get(0).source());
        assertEquals(0, history.list().size());
        history.stop();
    }

    @Test
    void aCommandAfterShutdownIsNotLost(@TempDir Path directory) {
        CommandHistory history = history(directory);
        history.stop();
        history.record("show server", "keller", "10.0.0.1", null);
        assertEquals(1, history.list().size());
    }

    @Test
    void theFileIsWrittenAtShutdownAndReadAgain(@TempDir Path directory) throws Exception {
        CommandHistory history = history(directory);
        history.record("show server", "keller", "10.0.0.1", null);
        history.record("help", "keller", null, null);
        history.stop();
        var again = history(directory).list();
        assertEquals(2, again.size());
        assertEquals("help", again.get(0).command());
        assertEquals("10.0.0.1", again.get(1).source());
    }
}
