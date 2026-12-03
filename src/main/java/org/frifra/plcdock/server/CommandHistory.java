package org.frifra.plcdock.server;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/** Console input history, kept on the server in {@code plcdock-history.json}, newest entry first. */
@Service
final class CommandHistory {
    private static final int LIMIT = 80;

    record Entry(String command, String folder, String timestamp) {}

    private final ObjectMapper mapper;
    private final Path file;
    private List<Entry> entries = List.of();

    CommandHistory(ObjectMapper mapper, SettingsStore settings) {
        this.mapper = mapper;
        this.file = settings.directory().resolve("plcdock-history.json");
        if (Files.isRegularFile(file)) {
            try {
                List<Entry> loaded = new ArrayList<>();
                for (JsonNode row : mapper.readTree(file.toFile())) {
                    if (row.isTextual()) {
                        loaded.add(new Entry(row.asText(), null, null));
                    } else if (row.path("command").isTextual()) {
                        loaded.add(new Entry(row.path("command").asText(), row.path("folder").asText(null),
                                row.path("timestamp").asText(null)));
                    }
                }
                entries = List.copyOf(loaded);
            } catch (IOException | RuntimeException ignored) {
                // An unreadable history does not prevent startup.
            }
        }
    }

    synchronized List<Entry> list() {
        return entries;
    }

    synchronized void add(String command, String folder) throws IOException {
        String value = command == null ? "" : command.strip();
        if (value.isEmpty() || value.length() > 2000) {
            return;
        }
        List<Entry> updated = new ArrayList<>(entries);
        updated.removeIf(entry -> entry.command().equals(value) && Objects.equals(entry.folder(), folder));
        updated.addFirst(new Entry(value, folder, Instant.now().toString()));
        store(updated.subList(0, Math.min(LIMIT, updated.size())));
    }

    synchronized void clear() throws IOException {
        store(List.of());
    }

    private void store(List<Entry> updated) throws IOException {
        Path temporary = file.resolveSibling(file.getFileName() + ".tmp");
        mapper.writeValue(temporary.toFile(), updated);
        Files.move(temporary, file, StandardCopyOption.REPLACE_EXISTING);
        entries = List.copyOf(updated);
    }
}
