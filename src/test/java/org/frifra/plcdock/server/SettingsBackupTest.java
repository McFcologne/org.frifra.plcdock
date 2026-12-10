package org.frifra.plcdock.server;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;

import java.util.Base64;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SettingsBackupTest {
    private static final ObjectMapper MAPPER = JsonMapper.builder()
            .disable(DeserializationFeature.FAIL_ON_NULL_FOR_PRIMITIVES).build();
    private static final char[] PASSWORD = "correct horse".toCharArray();

    private static ObjectNode settings() throws Exception {
        return (ObjectNode) MAPPER.readTree("""
                {"adapters":[{"name":"cellar","com":1,"host":"10.0.0.2","port":100,"baudRate":9600,"folder":"cellar"}],
                 "security":{"user":"admin","passwordHash":"$2a$10$abcdefghijklmnopqrstuv","allowedIps":["10.0.0.0/24"]},
                 "markers":{"1.4.1":"Pump"}}""");
    }

    private static ObjectNode envelope(ObjectNode settings) throws Exception {
        return (ObjectNode) MAPPER.readTree(SettingsBackup.encrypt(MAPPER, settings, PASSWORD));
    }

    @Test
    void roundTrip() throws Exception {
        ObjectNode original = settings();
        String text = SettingsBackup.encrypt(MAPPER, original, PASSWORD);
        assertFalse(text.contains("cellar"), "the settings must not be readable in the file");
        assertFalse(text.contains("Pump"));
        assertEquals(original, SettingsBackup.decrypt(MAPPER, MAPPER.readTree(text), PASSWORD));
    }

    @Test
    void wrongPasswordIsRejected() throws Exception {
        ObjectNode file = envelope(settings());
        IllegalArgumentException failure = assertThrows(IllegalArgumentException.class,
                () -> SettingsBackup.decrypt(MAPPER, file, "another password".toCharArray()));
        assertTrue(failure.getMessage().contains("Wrong password"));
    }

    @Test
    void changedDataIsRejected() throws Exception {
        ObjectNode file = envelope(settings());
        byte[] data = Base64.getDecoder().decode(file.get("data").asText());
        data[data.length / 2] ^= 1;
        file.put("data", Base64.getEncoder().encodeToString(data));
        assertThrows(IllegalArgumentException.class, () -> SettingsBackup.decrypt(MAPPER, file, PASSWORD));
    }

    @Test
    void changedHeaderIsRejected() throws Exception {
        ObjectNode file = envelope(settings());
        file.put("iterations", file.get("iterations").asInt() + 1);
        assertThrows(IllegalArgumentException.class, () -> SettingsBackup.decrypt(MAPPER, file, PASSWORD));
    }

    @Test
    void foreignOrPlainFilesAreRejected() throws Exception {
        assertThrows(IllegalArgumentException.class, () -> SettingsBackup.decrypt(MAPPER, settings(), PASSWORD));
        ObjectNode file = envelope(settings());
        file.put("version", 2);
        assertThrows(IllegalArgumentException.class, () -> SettingsBackup.decrypt(MAPPER, file, PASSWORD));
        file.put("version", 1);
        file.put("data", "not base64 !");
        assertThrows(IllegalArgumentException.class, () -> SettingsBackup.decrypt(MAPPER, file, PASSWORD));
    }

    @Test
    void shortPasswordIsRejected() {
        assertThrows(IllegalArgumentException.class, () -> SettingsBackup.encrypt(MAPPER, settings(), "short".toCharArray()));
    }

    @Test
    void malformedSettingsAreRejected() throws Exception {
        for (String json : new String[] {
                "{}", "[]", "{\"unknown\":{}}", "{\"adapters\":{}}", "{\"adapters\":[{\"host\":\"x\"}]}",
                "{\"adapters\":[{\"name\":\"a\",\"port\":70000}]}", "{\"adapters\":[{\"name\":\"a\",\"port\":\"100\"}]}",
                "{\"security\":{\"passwordHash\":\"plain\"}}", "{\"security\":{\"allowedIps\":[1]}}", "{\"markers\":5}"}) {
            JsonNode node = MAPPER.readTree(json);
            assertThrows(IllegalArgumentException.class, () -> SettingsBackup.validate(node), json);
        }
        SettingsBackup.validate(settings());
    }

    @Test
    void exportsTheChosenAreasAndImportKeepsTheOthers(@org.junit.jupiter.api.io.TempDir java.nio.file.Path directory) throws Exception {
        var store = new SettingsStore(MAPPER, directory.toString());
        store.put("macros", MAPPER.readTree("{\"a\":[]}"));
        store.put("markers", MAPPER.readTree("{\"1.4.1\":\"Pump\"}"));
        store.put("developer", MAPPER.readTree("{\"enabled\":true}"));
        ObjectNode all = SettingsBackup.decrypt(MAPPER, MAPPER.readTree(store.exportEncrypted(PASSWORD, null)), PASSWORD);
        assertTrue(all.has("developer") && all.has("macros") && all.has("markers"));
        String text = store.exportEncrypted(PASSWORD, java.util.List.of("macros"));
        ObjectNode part = SettingsBackup.decrypt(MAPPER, MAPPER.readTree(text), PASSWORD);
        assertEquals(java.util.Set.of("macros"), java.util.Set.copyOf(part.propertyNames()));
        store.put("macros", MAPPER.readTree("{}"));
        store.importEncrypted(MAPPER.readTree(text), PASSWORD, null);
        assertTrue(store.section("macros").has("a"));
        assertTrue(store.section("developer").path("enabled").asBoolean());
        assertEquals("Pump", store.section("markers").path("1.4.1").asText());
        String everything = store.exportEncrypted(PASSWORD, null);
        store.put("markers", MAPPER.readTree("{}"));
        store.put("macros", MAPPER.readTree("{}"));
        store.importEncrypted(MAPPER.readTree(everything), PASSWORD, java.util.List.of("macros"));
        assertTrue(store.section("macros").has("a"));
        assertFalse(store.section("markers").has("1.4.1"), "only the macros are taken from the file");
        assertThrows(IllegalArgumentException.class, () -> store.importEncrypted(MAPPER.readTree(text), PASSWORD, java.util.List.of("markers")));
        assertThrows(IllegalArgumentException.class, () -> store.exportEncrypted(PASSWORD, java.util.List.of("nope")));
        assertThrows(IllegalArgumentException.class, () -> store.exportEncrypted(PASSWORD, java.util.List.of("influx")));
    }

    @Test
    void acceptsTheBcryptHashWithTheDelegatingPrefix() throws Exception {
        ObjectNode withPrefix = settings();
        ((ObjectNode) withPrefix.get("security")).put("passwordHash", "{bcrypt}$2a$10$abcdefghijklmnopqrstuv");
        SettingsBackup.validate(withPrefix);
        ((ObjectNode) withPrefix.get("security")).put("passwordHash", "{noop}secret");
        assertThrows(IllegalArgumentException.class, () -> SettingsBackup.validate(withPrefix));
    }

    @Test
    void importedMacrosAreCheckedLikeSavedOnes() throws Exception {
        String valid = "{\"name\":\"Light\",\"steps\":[{\"type\":\"then\",\"actions\":[{\"net\":1,\"object\":4,\"index\":5,\"mode\":\"pulse\",\"ms\":10}]}]}";
        SettingsBackup.validate(MAPPER.readTree("{\"macros\":{\"cellar\":[" + valid + "]}}"));
        for (String broken : new String[] {"{\"macros\":[]}", "{\"macros\":{\"cellar\":{}}}",
                "{\"macros\":{\"cellar\":[{\"name\":\"x\",\"steps\":[{\"type\":\"then\",\"actions\":[{\"net\":1,\"object\":4,\"index\":5,\"mode\":\"toggle\"}]}]}]}}"}) {
            assertThrows(IllegalArgumentException.class, () -> SettingsBackup.validate(MAPPER.readTree(broken)), broken);
        }
    }

    @Test
    void importedDeveloperSettingsAreCheckedLikeSavedOnes() throws Exception {
        SettingsBackup.validate(MAPPER.readTree("{\"developer\":{\"enabled\":true,\"basePort\":9100,"
                + "\"entries\":[{\"name\":\"board-1\",\"mode\":\"forward\",\"port\":9101},{\"name\":\"board-2\",\"mode\":\"mock\",\"port\":9102}]}}"));
        for (String broken : new String[] {
                "{\"developer\":{\"enabled\":true,\"basePort\":0}}",
                "{\"developer\":{\"port\":70000}}",
                "{\"developer\":{\"entries\":[{\"name\":\"bad name\",\"mode\":\"forward\"}]}}",
                "{\"developer\":{\"entries\":[{\"name\":\"a\",\"mode\":\"raw\"}]}}",
                "{\"developer\":{\"enabled\":true,\"entries\":[{\"name\":\"a\",\"port\":9101},{\"name\":\"b\",\"port\":9101}]}}",
                "{\"developer\":{\"entries\":[{\"name\":\"a\"},{\"name\":\"a\"}]}}"}) {
            assertThrows(IllegalArgumentException.class, () -> SettingsBackup.validate(MAPPER.readTree(broken)), broken);
        }
    }

    @Test
    void importReportsWhatItTookOver(@org.junit.jupiter.api.io.TempDir java.nio.file.Path directory) throws Exception {
        var store = new SettingsStore(MAPPER, directory.toString());
        store.put("macros", MAPPER.readTree("{}"));
        store.put("markers", MAPPER.readTree("{\"1.4.1\":\"Pump\"}"));
        String text = store.exportEncrypted(PASSWORD, null);
        assertEquals(java.util.Set.of("macros", "markers"),
                store.importEncrypted(MAPPER.readTree(text), PASSWORD, java.util.List.of("macros", "markers", "security")));
        assertEquals(java.util.Set.of("macros"), store.importEncrypted(MAPPER.readTree(text), PASSWORD, java.util.List.of("macros")));
    }
}
