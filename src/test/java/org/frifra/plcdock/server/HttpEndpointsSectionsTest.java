package org.frifra.plcdock.server;

import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class HttpEndpointsSectionsTest {
    private static final ObjectMapper MAPPER = JsonMapper.builder().build();

    @Test
    void readsAListAndTreatsAbsenceAsAll() throws Exception {
        assertEquals(List.of("macros", "markers"), HttpEndpoints.sectionsOf(MAPPER.readTree("{\"sections\":[\"macros\",\"markers\"]}")));
        assertEquals(List.of(), HttpEndpoints.sectionsOf(MAPPER.readTree("{}")));
        assertEquals(List.of(), HttpEndpoints.sectionsOf(MAPPER.readTree("{\"sections\":null}")));
    }

    @Test
    void refusesAnythingElseInsteadOfWideningTheImport() throws Exception {
        for (String body : new String[] {"{\"sections\":\"macros\"}", "{\"sections\":{\"macros\":true}}", "{\"sections\":[1]}"}) {
            assertThrows(IllegalArgumentException.class, () -> HttpEndpoints.sectionsOf(MAPPER.readTree(body)), body);
        }
    }
}
