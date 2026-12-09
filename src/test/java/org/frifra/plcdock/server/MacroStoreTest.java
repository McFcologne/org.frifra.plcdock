package org.frifra.plcdock.server;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

class MacroStoreTest {
    private static final ObjectMapper MAPPER = JsonMapper.builder().build();

    private static JsonNode macro(String name) throws Exception {
        return MAPPER.readTree("""
                {"name":"%s","steps":[{"type":"then","actions":[{"net":1,"object":4,"index":5,"mode":"pulse","ms":10}]}]}"""
                .formatted(name));
    }

    private static MacroStore store(Path directory) {
        return new MacroStore(new SettingsStore(MAPPER, directory.toString()), MAPPER);
    }

    @Test
    void savesFindsByNameOrSlugAndSurvivesARestart(@TempDir Path directory) throws Exception {
        store(directory).save("default", null, macro("Gästezimmer an"));
        var reopened = store(directory);
        assertNotNull(reopened.find("default", "Gästezimmer an"));
        assertNotNull(reopened.find("default", "gästezimmer-an"));
        assertNotNull(reopened.find("default", "GÄSTEZIMMER AN"));
        assertNull(reopened.find("other", "Gästezimmer an"));
        assertEquals(1, reopened.list("default").size());
    }

    @Test
    void renamingReplacesAndADuplicateNameIsRefused(@TempDir Path directory) throws Exception {
        var macros = store(directory);
        macros.save("default", null, macro("Light on"));
        macros.save("default", null, macro("Light off"));
        macros.save("default", "Light on", macro("Lamp on"));
        assertEquals(2, macros.list("default").size());
        assertNull(macros.find("default", "Light on"));
        assertThrows(IllegalArgumentException.class, () -> macros.save("default", "Lamp on", macro("Light off")));
    }

    @Test
    void deletes(@TempDir Path directory) throws Exception {
        var macros = store(directory);
        macros.save("default", null, macro("Light on"));
        assertTrue(macros.delete("default", "light-on"));
        assertTrue(macros.list("default").isEmpty());
        assertEquals(false, macros.delete("default", "light-on"));
    }

    @Test
    void refusesMalformedMacros() throws Exception {
        assertThrows(IllegalArgumentException.class, () -> MacroStore.validate(MAPPER.readTree("{\"name\":\"\",\"steps\":[]}")));
        assertThrows(IllegalArgumentException.class, () -> MacroStore.validate(MAPPER.readTree("""
                {"name":"x","steps":[{"type":"if","conditions":[{"net":1,"object":1,"index":1,"op":"~","value":1}]}]}""")));
        assertThrows(IllegalArgumentException.class, () -> MacroStore.validate(MAPPER.readTree("""
                {"name":"x","steps":[{"type":"wait","ms":999999}]}""")));
        assertThrows(IllegalArgumentException.class, () -> MacroStore.validate(MAPPER.readTree("""
                {"name":"x","steps":[{"type":"then","actions":[{"net":1,"object":4,"index":1,"mode":"toggle"}]}]}""")));
    }
}
