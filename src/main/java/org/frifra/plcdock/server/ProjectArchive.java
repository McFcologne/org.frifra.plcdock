package org.frifra.plcdock.server;

import tools.jackson.databind.JsonNode;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Instant;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;

/**
 * Keeps the imported easySoft project file of each PLC unchanged next to the settings, so it can be downloaded
 * again. The bytes live in {@code projects/} below the settings directory; the settings section
 * {@code projectFiles} holds the original file name and the import time.
 */
@Service
final class ProjectArchive {
    static final int MAX_BYTES = 16 * 1024 * 1024;
    private static final byte[] MAGIC = {(byte) 0xff, (byte) 0xff, 1, 0, 16, 0,
            'C', 'E', 'a', 's', 'y', 's', 'o', 'f', 't', 'E', 'A', 'S', 'I', 'n', 'f', 'o'};

    record Meta(String name, long size, String importedAt) {}
    record Stored(Meta meta, byte[] bytes) {}

    private final SettingsStore store;
    private final Path directory;

    ProjectArchive(SettingsStore store) {
        this.store = store;
        this.directory = store.directory().resolve("projects");
    }

    private static String key(String folder) {
        return folder == null || folder.isEmpty() ? "/" : folder;
    }

    private Path path(String folder) {
        String plain = key(folder).replaceAll("[^A-Za-z0-9_-]", "_");
        return inside(directory.resolve((plain.isBlank() ? "_" : plain) + ".e60"));
    }

    /** The file itself when it lies in the archive directory; nothing outside it is ever read or written. */
    private Path inside(Path file) {
        Path normalized = file.toAbsolutePath().normalize();
        if (!normalized.startsWith(directory.toAbsolutePath().normalize())) {
            throw new IllegalArgumentException("Invalid folder name");
        }
        return normalized;
    }

    private Map<String, Meta> all() {
        Map<String, Meta> result = new TreeMap<>();
        JsonNode section = store.section("projectFiles");
        if (section != null) {
            section.properties().forEach(e -> result.put(e.getKey(), new Meta(e.getValue().path("name").asText(""),
                    e.getValue().path("size").asLong(), e.getValue().path("importedAt").asText(""))));
        }
        return result;
    }

    private static String cleanName(String name) {
        String base = name == null ? "" : name.replace('\\', '/');
        base = base.substring(base.lastIndexOf('/') + 1).replaceAll("[\\p{Cntrl}\"]", "").strip();
        if (base.length() > 120) base = base.substring(base.length() - 120);
        if (base.isEmpty()) base = "project.e60";
        return base.toLowerCase().endsWith(".e60") ? base : base + ".e60";
    }

    synchronized Optional<Meta> meta(String folder) {
        Meta meta = all().get(key(folder));
        return meta != null && Files.isRegularFile(path(folder)) ? Optional.of(meta) : Optional.empty();
    }

    synchronized Meta save(String folder, String name, byte[] bytes) throws IOException {
        if (bytes == null || bytes.length == 0 || bytes.length > MAX_BYTES) {
            throw new IllegalArgumentException("Project file must be between 1 byte and 16 MB");
        }
        if (bytes.length < MAGIC.length || !Arrays.equals(Arrays.copyOf(bytes, MAGIC.length), MAGIC)) {
            throw new IllegalArgumentException("Not an easySoft project file");
        }
        Files.createDirectories(directory);
        Path target = path(folder);
        Path temporary = target.resolveSibling(target.getFileName() + ".tmp");
        Files.write(temporary, bytes);
        Files.move(temporary, target, StandardCopyOption.REPLACE_EXISTING);
        Files.deleteIfExists(mirrorPath(folder)); // the console derives a new model from the new file
        Map<String, Meta> all = all();
        Meta meta = new Meta(cleanName(name), bytes.length, Instant.now().toString());
        all.put(key(folder), meta);
        write(all);
        return meta;
    }

    private Path mirrorPath(String folder) {
        String name = path(folder).getFileName().toString();
        return inside(directory.resolve(name.substring(0, name.length() - ".e60".length()) + ".mirror.json"));
    }

    /** The simplified circuit model that the console derived from the project (see {@link MockModel}); the file is {"sum":...,"model":{...}}. */
    synchronized Optional<tools.jackson.databind.JsonNode> mirror(String folder, tools.jackson.databind.ObjectMapper mapper) throws IOException {
        Path file = mirrorPath(folder);
        return Files.isRegularFile(file) ? Optional.of(mapper.readTree(Files.readAllBytes(file))) : Optional.empty();
    }

    synchronized void saveMirror(String folder, byte[] bytes) throws IOException {
        if (bytes == null || bytes.length == 0 || bytes.length > MAX_BYTES) {
            throw new IllegalArgumentException("Mirror model must be between 1 byte and 16 MB");
        }
        Files.createDirectories(directory);
        Path target = mirrorPath(folder);
        Path temporary = target.resolveSibling(target.getFileName() + ".tmp");
        Files.write(temporary, bytes);
        Files.move(temporary, target, StandardCopyOption.REPLACE_EXISTING);
    }

    synchronized Optional<Stored> read(String folder) throws IOException {
        Optional<Meta> meta = meta(folder);
        return meta.isPresent() ? Optional.of(new Stored(meta.get(), Files.readAllBytes(path(folder)))) : Optional.empty();
    }

    synchronized boolean remove(String folder) throws IOException {
        Map<String, Meta> all = all();
        boolean known = all.remove(key(folder)) != null;
        boolean deleted = Files.deleteIfExists(path(folder));
        Files.deleteIfExists(mirrorPath(folder));
        if (known) write(all);
        return known || deleted;
    }

    synchronized void rename(String from, String to) throws IOException {
        Map<String, Meta> all = all();
        Meta meta = all.remove(key(from));
        if (meta == null) return;
        Files.createDirectories(directory);
        Files.move(path(from), path(to), StandardCopyOption.REPLACE_EXISTING);
        if (Files.isRegularFile(mirrorPath(from))) {
            Files.move(mirrorPath(from), mirrorPath(to), StandardCopyOption.REPLACE_EXISTING);
        }
        all.put(key(to), meta);
        write(all);
    }

    private void write(Map<String, Meta> all) throws IOException {
        Map<String, Object> section = new LinkedHashMap<>();
        all.forEach((plc, meta) -> section.put(plc, Map.of("name", meta.name(), "size", meta.size(),
                "importedAt", meta.importedAt())));
        store.putSections(Map.of("projectFiles", section));
    }

    static String contentDisposition(String name) {
        String ascii = name.replaceAll("[^\\x20-\\x7e]", "_");
        return "attachment; filename=\"" + ascii + "\"; filename*=UTF-8''"
                + URLEncoder.encode(name, StandardCharsets.UTF_8).replace("+", "%20");
    }
}
