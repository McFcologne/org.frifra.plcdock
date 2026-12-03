package org.frifra.plcdock.server;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SecurityPathsTest {
    @Test
    void setupAndToolsBelowInternalNeedTheAdministrator() {
        assertTrue(SecurityConfig.managementPath("/internal/developer"));
        assertTrue(SecurityConfig.managementPath("/internal/influx"));
        assertTrue(SecurityConfig.managementPath("/internal/adapters/keller"));
        assertFalse(SecurityConfig.managementPath("/internal/session"));
        assertFalse(SecurityConfig.managementPath("/settings.html"));
    }

    @Test
    void theApiOfAPlcNamedInternalFollowsTheApiRule() {
        assertFalse(SecurityConfig.managementPath("/internal/api/v1/instances"));
        assertFalse(SecurityConfig.managementPath("/internal/easy.cmd"));
    }
}
