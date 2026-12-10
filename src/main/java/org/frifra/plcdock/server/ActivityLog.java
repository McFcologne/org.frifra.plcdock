package org.frifra.plcdock.server;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;

/** Ring buffer of executed commands and their results, shown as live log in the console. */
@Service
final class ActivityLog {
    private static final Logger LOG = LoggerFactory.getLogger("plcdock.activity");
    private static final int LIMIT = 500;
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm:ss.SSS");

    /** Caller of the request being handled on this thread (set by {@link SourceFilter} and the telnet listener). */
    static final ThreadLocal<String> SOURCE = new ThreadLocal<>();

    /** Console that sent the request being handled on this thread (header {@code X-Console-Client}), empty for other callers. */
    static final ThreadLocal<String> CLIENT = new ThreadLocal<>();

    /**
     * The request being handled on this thread must not enter the command history (a background read of the console).
     * It is still written to the live log and the log file with the caller's address.
     */
    static final ThreadLocal<Boolean> SILENT = new ThreadLocal<>();

    record Entry(long seq, String time, String folder, String source, String kind, String text, String client) {}

    private final Deque<Entry> entries = new ArrayDeque<>();
    private long sequence;
    private CommandHistory history;

    @Autowired
    void history(CommandHistory history) {
        this.history = history;
    }

    synchronized void add(String folder, String kind, String text) {
        if (entries.size() == LIMIT) {
            entries.removeFirst();
        }
        String source = SOURCE.get();
        if ("err".equals(kind)) {
            LOG.warn("[{}] {} {}", source == null ? "-" : source, folder, text);
        } else {
            LOG.info("[{}] {} {} {}", source == null ? "-" : source, folder, kind, text);
        }
        String client = CLIENT.get();
        entries.addLast(new Entry(++sequence, LocalTime.now().format(TIME), folder, source == null ? "" : source,
                kind, text, client == null ? "" : client));
        if ("cmd".equals(kind) && history != null && !Boolean.TRUE.equals(SILENT.get())) {
            history.record(text, folder.replaceAll("^/|/$", ""), source == null || source.isEmpty() ? null : source,
                    client == null || client.isEmpty() ? null : client);
        }
    }

    synchronized List<Entry> since(long seq) {
        return entries.stream().filter(entry -> entry.seq() > seq).toList();
    }
}
