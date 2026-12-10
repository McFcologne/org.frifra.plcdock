package org.frifra.plcdock.server;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.security.crypto.factory.PasswordEncoderFactories;
import tools.jackson.databind.json.JsonMapper;

import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AccessControlLoginTest {
    private static AccessControl access(Path directory, String adminPassword) {
        var mapper = JsonMapper.builder().build();
        return new AccessControl(mapper, PasswordEncoderFactories.createDelegatingPasswordEncoder(),
                new SettingsStore(mapper, directory.toString()), "admin", adminPassword);
    }

    @Test
    void theAdministratorAndTheApiAccountCanLogIn(@TempDir Path directory) throws Exception {
        AccessControl access = access(directory, "admin-password");
        access.saveApiCredentials("api", "api-password");
        assertTrue(access.authenticate("admin", "admin-password"));
        assertTrue(access.authenticate("api", "api-password"));
        assertFalse(access.authenticate("admin", "api-password"));
        assertFalse(access.authenticate("api", "admin-password"));
    }

    @Test
    void anUnknownNameAndEmptyInputAreRefused(@TempDir Path directory) {
        AccessControl access = access(directory, "admin-password");
        assertFalse(access.authenticate("nobody", "admin-password"));
        assertFalse(access.authenticate(null, "admin-password"));
        assertFalse(access.authenticate("admin", null));
        assertFalse(access.authenticate("admin", ""));
    }

    @Test
    void nobodyCanLogInWithoutAnAccount(@TempDir Path directory) {
        AccessControl access = access(directory, "");
        assertFalse(access.authenticate("admin", ""));
        assertFalse(access.authenticate("admin", "admin"));
    }
}
