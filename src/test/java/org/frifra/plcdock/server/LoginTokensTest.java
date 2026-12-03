package org.frifra.plcdock.server;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LoginTokensTest {
    @TempDir
    Path dir;

    /** Clock the test can move forward. */
    private static final class Moving extends Clock {
        Instant now = Instant.parse("2026-01-01T00:00:00Z");

        @Override
        public java.time.ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(java.time.ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    }

    @Test
    void tokenIsValidOnlyForItsCredentialsAndOnlyThirtyDays() throws Exception {
        var clock = new Moving();
        var tokens = new LoginTokens(dir, new ObjectMapper(), clock);
        String token = tokens.issue("identity-1");
        assertTrue(tokens.valid(token, "identity-1"));
        assertFalse(tokens.valid(token, "identity-2"), "a new password invalidates the token");
        // the wrong identity removed it
        assertFalse(tokens.valid(token, "identity-1"));

        String second = tokens.issue("identity-1");
        clock.now = clock.now.plus(Duration.ofDays(29));
        assertTrue(tokens.valid(second, "identity-1"));
        clock.now = clock.now.plus(Duration.ofDays(2));
        assertFalse(tokens.valid(second, "identity-1"), "expired after 30 days");
    }

    @Test
    void renewalExtendsOncePerHourAndSurvivesARestart() throws Exception {
        var clock = new Moving();
        var tokens = new LoginTokens(dir, new ObjectMapper(), clock);
        String token = tokens.issue("id");
        assertFalse(tokens.renew(token, "id"), "not within the first hour");
        clock.now = clock.now.plus(Duration.ofDays(20));
        assertTrue(tokens.renew(token, "id"));
        clock.now = clock.now.plus(Duration.ofDays(20));
        // 40 days after issue, but renewed after 20: still valid, also in a new instance reading the file
        var restarted = new LoginTokens(dir, new ObjectMapper(), clock);
        assertTrue(restarted.valid(token, "id"));
        restarted.revoke(token);
        assertFalse(restarted.valid(token, "id"));
    }

    @Test
    void fileHoldsOnlyHashes() throws Exception {
        var tokens = new LoginTokens(dir, new ObjectMapper(), new Moving());
        String token = tokens.issue("id");
        assertFalse(Files.readString(dir.resolve("plcdock-logins.json")).contains(token));
    }
}
