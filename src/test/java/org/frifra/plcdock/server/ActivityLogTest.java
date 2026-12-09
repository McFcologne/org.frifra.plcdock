package org.frifra.plcdock.server;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class ActivityLogTest {
    @Test
    void entryCarriesTheConsoleThatSentTheRequest() {
        ActivityLog log = new ActivityLog();
        ActivityLog.CLIENT.set("abc-123");
        try {
            log.add("/", "cmd", "read_clock 1");
        } finally {
            ActivityLog.CLIENT.remove();
        }
        log.add("/", "ok", "OK");
        var entries = log.since(0);
        assertEquals("abc-123", entries.get(0).client());
        assertEquals("", entries.get(1).client());
    }
}
