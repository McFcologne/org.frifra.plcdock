package org.frifra.plcdock.server;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Map;

/**
 * All settings in one JSON file, {@code plcdock-settings.json}, inside the settings folder. The folder is set
 * with the VM option {@code -Dplcdock.config-dir=/path} (default: the working directory). The file holds the
 * sections {@code adapters} and {@code security} (administrator, API account and IP whitelist; passwords only
 * as bcrypt hashes), so it can be exported, copied to another machine and imported again.
 * Files of earlier versions ({@code plcdock-adapters.json}, {@code plcdock-security.json}) are migrated once.
 */
@Service
final class SettingsStore {
    static final String FILE_NAME = "plcdock-settings.json";
    private static final Logger LOG = LoggerFactory.getLogger(SettingsStore.class);

    private final ObjectMapper mapper;
    private final Path directory;
    private final Path file;
    private ObjectNode root;

    SettingsStore(ObjectMapper mapper, @Value("${plcdock.config-dir:.}") String directory) {
        this.mapper = mapper;
        this.directory = Path.of(directory).toAbsolutePath().normalize();
        this.file = this.directory.resolve(FILE_NAME);
        try {
            Files.createDirectories(this.directory);
            if (Files.isRegularFile(file)) {
                JsonNode loaded = mapper.readTree(file.toFile());
                root = loaded instanceof ObjectNode object ? object : mapper.createObjectNode();
            } else {
                root = migrate();
            }
        } catch (IOException failure) {
            throw new IllegalStateException("Cannot read settings " + file + ": " + failure.getMessage(), failure);
        }
        LOG.info("Settings file: {}", file);
    }

    private ObjectNode migrate() throws IOException {
        ObjectNode migrated = mapper.createObjectNode();
        Path adapters = directory.resolve("plcdock-adapters.json");
        Path security = directory.resolve("plcdock-security.json");
        if (Files.isRegularFile(adapters)) {
            JsonNode old = mapper.readTree(adapters.toFile());
            if (old.has("adapters")) {
                migrated.set("adapters", old.get("adapters"));
            }
        }
        if (Files.isRegularFile(security)) {
            migrated.set("security", mapper.readTree(security.toFile()));
        }
        if (!migrated.isEmpty()) {
            write(migrated);
            LOG.info("Migrated settings of earlier version into {}", file);
        }
        return migrated;
    }

    Path directory() {
        return directory;
    }

    synchronized JsonNode section(String name) {
        JsonNode node = root.get(name);
        return node == null || node.isNull() ? null : node.deepCopy();
    }

    synchronized void put(String name, Object value) throws IOException {
        putSections(Map.of(name, value));
    }

    synchronized void putSections(Map<String, ?> sections) throws IOException {
        ObjectNode copy = root.deepCopy();
        sections.forEach((name, value) -> copy.set(name, mapper.valueToTree(value)));
        write(copy);
    }

    /** The chosen sections (null or empty: all) as an encrypted envelope, for the export. */
    synchronized String exportEncrypted(char[] password, java.util.Collection<String> sections) throws IOException {
        if (sections != null) {
            for (String section : sections) {
                if (!SettingsBackup.SECTIONS.contains(section)) {
                    throw new IllegalArgumentException("Unknown section \"" + section + "\"");
                }
            }
        }
        boolean all = sections == null || sections.isEmpty();
        ObjectNode exported = mapper.createObjectNode();
        for (String section : SettingsBackup.SECTIONS) {
            if (root.has(section) && (all || sections.contains(section))) {
                exported.set(section, root.get(section));
            }
        }
        if (exported.isEmpty()) {
            throw new IllegalArgumentException("There is nothing to export in the chosen areas");
        }
        return SettingsBackup.encrypt(mapper, exported, password);
    }

    /**
     * Takes over the sections of an encrypted export; sections the file does not contain stay as they are. With
     * {@code only}, other sections of the file are ignored. Returns the names of the sections that were taken over.
     */
    synchronized java.util.Set<String> importEncrypted(JsonNode envelope, char[] password, java.util.Collection<String> only) throws IOException {
        ObjectNode imported = SettingsBackup.decrypt(mapper, envelope, password);
        if (only != null && !only.isEmpty()) {
            ObjectNode limited = mapper.createObjectNode();
            only.forEach(section -> {
                if (imported.has(section)) {
                    limited.set(section, imported.get(section));
                }
            });
            if (limited.isEmpty()) {
                throw new IllegalArgumentException("The file does not contain " + String.join(", ", only));
            }
            return replace(limited);
        }
        return replace(imported);
    }

    synchronized java.util.Set<String> replace(JsonNode imported) throws IOException {
        SettingsBackup.validate(imported);
        ObjectNode copy = root.deepCopy();
        java.util.Set<String> taken = new java.util.LinkedHashSet<>();
        for (String section : SettingsBackup.SECTIONS) {
            if (imported.has(section)) {
                copy.set(section, imported.get(section));
                taken.add(section);
            }
        }
        write(copy);
        return taken;
    }

    private void write(ObjectNode value) throws IOException {
        Path temporary = file.resolveSibling(FILE_NAME + ".tmp");
        mapper.writerWithDefaultPrettyPrinter().writeValue(temporary.toFile(), value);
        Files.move(temporary, file, StandardCopyOption.REPLACE_EXISTING);
        root = value;
    }
}
