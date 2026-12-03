package org.frifra.plcdock.server;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/**
 * Notices of what is installed in the Docker image, written at image build time (scripts/license-inventory.mjs).
 * Without the file (local run) the list is empty. No runtime network calls.
 */
@RestController
final class LicenseEndpoints {
    record Notice(String name, String version, String license, String text) {
    }

    record Entry(String name, String version, String license) {
    }

    private final ObjectMapper json;
    private final Path inventory;

    LicenseEndpoints(ObjectMapper json, @Value("${plcdock.license-inventory:/app/legal/components.json}") String inventory) {
        this.json = json;
        this.inventory = Path.of(inventory);
    }

    /** The component list without the texts; {@code available} tells a local run from an image. */
    @GetMapping("/legal/components.json")
    java.util.Map<String, Object> components() throws IOException {
        List<Entry> entries = notices().stream().map(n -> new Entry(n.name(), n.version(), n.license())).toList();
        return java.util.Map.of("available", Files.isRegularFile(inventory), "components", entries);
    }

    @GetMapping(value = "/legal/components/{index}.txt", produces = "text/plain;charset=UTF-8")
    String component(@PathVariable int index) throws IOException {
        List<Notice> entries = notices();
        if (index < 0 || index >= entries.size()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        }
        Notice entry = entries.get(index);
        return entry.name() + " " + entry.version() + "\n" + entry.license() + "\n\n" + entry.text();
    }

    private List<Notice> notices() throws IOException {
        return Files.isRegularFile(inventory)
                ? json.readValue(inventory.toFile(), new TypeReference<List<Notice>>() { })
                : List.of();
    }
}
