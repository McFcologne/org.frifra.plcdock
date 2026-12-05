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
}
