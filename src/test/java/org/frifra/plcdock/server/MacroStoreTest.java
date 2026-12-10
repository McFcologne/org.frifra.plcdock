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
    void theIdIsAsciiKeepsWhenRenamedAndCanBeChanged(@TempDir Path directory) throws Exception {
        var macros = store(directory);
        assertEquals("gaestezimmer-an", macros.save("default", null, macro("Gästezimmer an")).path("id").asText());
        // renamed: the ID stays and the old name no longer finds it
        var renamed = macros.save("default", "gaestezimmer-an", macro("Gästezimmer ein"));
        assertEquals("gaestezimmer-an", renamed.path("id").asText());
        assertNotNull(macros.find("default", "gaestezimmer-an"));
        assertNotNull(macros.find("default", "Gästezimmer ein"));
        assertNull(macros.find("default", "Gästezimmer an"));
        // changed on purpose
        var changed = macros.save("default", "gaestezimmer-an", MAPPER.readTree("""
                {"id":"gast","name":"Gästezimmer ein","steps":[{"type":"wait","ms":1}]}"""));
        assertEquals("gast", changed.path("id").asText());
        assertNull(macros.find("default", "gaestezimmer-an"));
        assertNotNull(macros.find("default", "gast"));
        assertThrows(IllegalArgumentException.class, () -> macros.save("default", null, MAPPER.readTree("""
                {"id":"gast","name":"Other","steps":[{"type":"wait","ms":1}]}""")));
        assertThrows(IllegalArgumentException.class, () -> MacroStore.validate(MAPPER.readTree("""
                {"id":"Gäste Zimmer","name":"x","steps":[{"type":"wait","ms":1}]}""")));
    }

    @Test
    void aMacroSavedWithoutAnIdGetsOneFromItsName(@TempDir Path directory) throws Exception {
        var settings = new SettingsStore(MAPPER, directory.toString());
        settings.put(MacroStore.SECTION, MAPPER.readTree("""
                {"default":[{"name":"Flurlicht Aus","steps":[{"type":"wait","ms":1}]},{"name":"Flurlicht-aus","steps":[{"type":"wait","ms":1}]}]}"""));
        var macros = new MacroStore(settings, MAPPER);
        assertEquals("flurlicht-aus", macros.list("default").get(0).path("id").asText());
        assertEquals("flurlicht-aus-2", macros.list("default").get(1).path("id").asText());
        assertEquals("Flurlicht Aus", macros.find("default", "flurlicht-aus").path("name").asText());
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

    @Test
    void macrosFollowTheRenamedPlc(@TempDir Path directory) throws Exception {
        MacroStore store = store(directory);
        store.save("cellar", null, macro("Light on"));
        store.rename("cellar", "basement");
        assertTrue(store.list("cellar").isEmpty());
        assertEquals("light-on", store.list("basement").getFirst().path("id").asText());
        store.rename("missing", "other");
        assertTrue(store.list("other").isEmpty());
    }
}
