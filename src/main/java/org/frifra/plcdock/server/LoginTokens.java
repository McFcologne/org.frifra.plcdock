package org.frifra.plcdock.server;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Tokens of the persistent browser sign-in ("Stay signed in"). Only SHA-256 hashes are stored, in their own file
 * ({@code plcdock-logins.json} in the config directory, so settings exports never carry them). A token belongs to
 * the credential version (the identity) it was issued for: a new password or a removed administrator makes every
 * token invalid.
 */
@Component
final class LoginTokens {
    static final int DAYS = 30;
    static final int MAX_AGE = (int) Duration.ofDays(DAYS).toSeconds();
    /** At most one write per browser per hour, however often the page polls. */
    static final long RENEW_AFTER = Duration.ofHours(1).toSeconds();

    record Entry(String hash, String identity, long renewed, long expires) {
    }

    record State(List<Entry> logins) {
    }

    private final Path file;
    private final ObjectMapper json;
    private final Clock clock;
    private final Map<String, Entry> entries = new LinkedHashMap<>();
    private final SecureRandom random = new SecureRandom();

    @Autowired
    LoginTokens(SettingsStore settings, ObjectMapper json) throws IOException {
        this(settings.directory(), json, Clock.systemUTC());
    }

    LoginTokens(Path directory, ObjectMapper json, Clock clock) throws IOException {
        this.file = directory.resolve("plcdock-logins.json");
        this.json = json;
        this.clock = clock;
        if (Files.exists(file, LinkOption.NOFOLLOW_LINKS)) {
            if (Files.isSymbolicLink(file) || Files.size(file) > 1_048_576) {
                throw new IOException("Invalid browser login store");
            }
            for (Entry entry : json.readValue(Files.readAllBytes(file), State.class).logins()) {
                entries.put(entry.hash(), entry);
            }
            if (entries.values().removeIf(entry -> entry.expires() <= now())) {
                persist();
            }
        }
    }

    static String hash(String value) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    private long now() {
        return clock.instant().getEpochSecond();
    }

    synchronized String issue(String identity) throws IOException {
        byte[] bytes = new byte[32];
        random.nextBytes(bytes);
        String token = HexFormat.of().formatHex(bytes);
        var before = new LinkedHashMap<>(entries);
        long now = now();
        entries.values().removeIf(entry -> entry.expires() <= now);
        entries.put(hash(token), new Entry(hash(token), identity, now, now + MAX_AGE));
        saveOrRestore(before);
        return token;
    }

    synchronized boolean valid(String token, String identity) throws IOException {
        if (token == null || identity == null || !token.matches("[a-f0-9]{64}")) {
            return false;
        }
        Entry entry = entries.get(hash(token));
        if (entry == null) {
            return false;
        }
        if (entry.expires() > now() && entry.identity().equals(identity)) {
            return true;
        }
        revoke(token);
        return false;
    }

    /** Extends a valid token by 30 days; false when nothing changed (invalid, or renewed within the last hour). */
    synchronized boolean renew(String token, String identity) throws IOException {
        if (!valid(token, identity)) {
            return false;
        }
        Entry entry = entries.get(hash(token));
        long now = now();
        if (now - entry.renewed() < RENEW_AFTER) {
            return false;
        }
        var before = new LinkedHashMap<>(entries);
        entries.put(entry.hash(), new Entry(entry.hash(), identity, now, now + MAX_AGE));
        saveOrRestore(before);
        return true;
    }

    synchronized void revoke(String token) throws IOException {
        if (token == null) {
            return;
        }
        var before = new LinkedHashMap<>(entries);
        if (entries.remove(hash(token)) != null) {
            saveOrRestore(before);
        }
    }

    private void saveOrRestore(Map<String, Entry> before) throws IOException {
        try {
            persist();
        } catch (IOException failure) {
            entries.clear();
            entries.putAll(before);
            throw failure;
        }
    }

    private void persist() throws IOException {
        Files.createDirectories(file.getParent());
        Path temporary = file.resolveSibling(file.getFileName() + ".tmp");
        Files.deleteIfExists(temporary);
        try {
            Files.createFile(temporary, PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------")));
        } catch (UnsupportedOperationException notPosix) {
            Files.createFile(temporary);
        }
        Files.write(temporary, json.writeValueAsBytes(new State(List.copyOf(entries.values()))));
        Files.move(temporary, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
    }
}
