package org.frifra.plcdock.server;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import jakarta.annotation.PreDestroy;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * Command history, kept on the server in {@code plcdock-history.json}, newest entry first. Every command that reaches the
 * server is entered here (console, REST API, {@code easy.cmd}, Telnet), with the caller and, for the web console, its
 * own ID, so that a console can show only its own commands.
 */
@Service
final class CommandHistory {
    private static final int LIMIT = 200;

    record Entry(String command, String folder, String timestamp, String source, String client) {}

    private final ObjectMapper mapper;
    private final Path file;
    private volatile List<Entry> entries = List.of();
    private boolean flushPending;
    private final Object fileLock = new Object();
    private final ScheduledExecutorService flusher = Executors.newSingleThreadScheduledExecutor(task -> {
        Thread thread = new Thread(task, "plcdock-history");
        thread.setDaemon(true);
        return thread;
    });

    CommandHistory(ObjectMapper mapper, SettingsStore settings) {
        this.mapper = mapper;
        this.file = settings.directory().resolve("plcdock-history.json");
        if (Files.isRegularFile(file)) {
            try {
                List<Entry> loaded = new ArrayList<>();
                for (JsonNode row : mapper.readTree(file.toFile())) {
                    if (row.isTextual()) {
                        loaded.add(new Entry(row.asText(), null, null, null, null));
                    } else if (row.path("command").isTextual()) {
                        loaded.add(new Entry(row.path("command").asText(), row.path("folder").asText(null),
                                row.path("timestamp").asText(null), row.path("source").asText(null), row.path("client").asText(null)));
                    }
                }
                entries = List.copyOf(loaded);
            } catch (RuntimeException ignored) {
                // An unreadable history does not prevent startup.
            }
        }
    }

    synchronized List<Entry> list() {
        return entries;
    }

    /** Adds a command and writes the file at once (the console's own call). */
    void add(String command, String folder) throws IOException {
        record(command, folder, null, null);
        write();
    }

    /**
     * Enters a command that reached the server. The file is written a moment later, once for a burst of commands.
     * {@code source} is the caller, {@code client} the ID of a web console (null for any other caller).
     */
    synchronized void record(String command, String folder, String source, String client) {
        String value = command == null ? "" : command.strip();
        if (value.isEmpty() || value.length() > 2000) {
            return;
        }
        String where = folder == null ? null : folder;
        List<Entry> updated = new ArrayList<>(entries);
        // the same command of the same caller is kept once; an entry from before the callers were recorded counts as the same
        updated.removeIf(entry -> entry.command().equals(value) && Objects.equals(entry.folder(), where)
                && (Objects.equals(entry.client(), client) && Objects.equals(entry.source(), source)
                || entry.client() == null && entry.source() == null));
        updated.addFirst(new Entry(value, where, Instant.now().toString(), source, client));
        entries = List.copyOf(updated.subList(0, Math.min(LIMIT, updated.size())));
        if (!flushPending) {
            flushPending = true;
            try {
                flusher.schedule(this::flushLater, 2, TimeUnit.SECONDS);
            } catch (RejectedExecutionException stopped) {
                // shut down: stop() wrote the file, and a command must not fail because of the history
                flushPending = false;
            }
        }
    }

    void clear() throws IOException {
        synchronized (this) {
            entries = List.of();
        }
        write();
    }

    private void flushLater() {
        synchronized (this) {
            flushPending = false;
        }
        try {
            write();
        } catch (IOException ignored) {
            // The history is a convenience; the next command writes it again.
        }
    }

    @PreDestroy
    void stop() {
        synchronized (this) {
            flusher.shutdown();
        }
        try {
            write();
        } catch (IOException ignored) {
            // nothing more to do at shutdown
        }
    }

    /** Writes the current list; the disk is touched outside the lock of the list, so a slow disk does not hold up commands. */
    private void write() throws IOException {
        synchronized (fileLock) {
            Path temporary = file.resolveSibling(file.getFileName() + ".tmp");
            mapper.writeValue(temporary.toFile(), entries);
            Files.move(temporary, file, StandardCopyOption.REPLACE_EXISTING);
        }
    }
}
