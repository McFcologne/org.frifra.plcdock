package org.frifra.plcdock.server;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.web.server.ResponseStatusException;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LicenseEndpointsTest {
    @TempDir
    Path dir;

    @Test
    void withoutInventoryTheListIsEmpty() throws Exception {
        LicenseEndpoints endpoints = new LicenseEndpoints(new ObjectMapper(), dir.resolve("missing.json").toString());
        Map<String, Object> result = endpoints.components();
        assertFalse((Boolean) result.get("available"));
        assertTrue(((List<?>) result.get("components")).isEmpty());
        assertThrows(ResponseStatusException.class, () -> endpoints.component(0));
    }

    @Test
    void listsComponentsWithoutTextsAndServesTheText() throws Exception {
        Path file = dir.resolve("components.json");
        Files.writeString(file, "[{\"name\":\"System · tzdata\",\"version\":\"2025b\",\"license\":\"Public domain\",\"text\":\"No rights reserved.\"}]");
        LicenseEndpoints endpoints = new LicenseEndpoints(new ObjectMapper(), file.toString());
        Map<String, Object> result = endpoints.components();
        assertTrue((Boolean) result.get("available"));
        assertEquals(List.of(new LicenseEndpoints.Entry("System · tzdata", "2025b", "Public domain")), result.get("components"));
        assertEquals("System · tzdata 2025b\nPublic domain\n\nNo rights reserved.", endpoints.component(0));
        assertThrows(ResponseStatusException.class, () -> endpoints.component(1));
    }
}
