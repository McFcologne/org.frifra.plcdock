package org.frifra.plcdock.server;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

import javax.crypto.AEADBadTagException;
import javax.crypto.Cipher;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.PBEKeySpec;
import javax.crypto.spec.SecretKeySpec;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.Set;

/**
 * The encrypted settings export. The file is a small JSON envelope: key derivation PBKDF2-HMAC-SHA256 with a random
 * salt, encryption AES-256-GCM with a random nonce. GCM authenticates the content and the header, so a wrong password
 * and a changed file are both rejected. Inside, the settings travel with their SHA-256 checksum, and after decrypting
 * the structure of every section is checked before anything is taken over.
 */
final class SettingsBackup {
    static final String FORMAT = "plcdock-settings";
    static final int VERSION = 1;
    static final int MIN_PASSWORD_LENGTH = 8;
    static final Set<String> SECTIONS = Set.of("adapters", "security", "markers", "markerDevices", "e60Comments",
            "netStations", "influx", "markerActions", "projectFiles", "macros", "developer");
    private static final String KDF = "PBKDF2WithHmacSHA256";
    private static final int ITERATIONS = 600_000;
    private static final int MAX_ITERATIONS = 5_000_000;
    private static final int SALT_BYTES = 16;
    private static final int NONCE_BYTES = 12;
    private static final int TAG_BITS = 128;
    private static final SecureRandom RANDOM = new SecureRandom();

    private SettingsBackup() {
    }

    /** The settings as an encrypted envelope (JSON text). */
    static String encrypt(ObjectMapper mapper, JsonNode settings, char[] password) throws IOException {
        checkPassword(password);
        validate(settings);
        byte[] salt = new byte[SALT_BYTES];
        byte[] nonce = new byte[NONCE_BYTES];
        RANDOM.nextBytes(salt);
        RANDOM.nextBytes(nonce);
        ObjectNode payload = mapper.createObjectNode();
        payload.put("sha256", checksum(mapper, settings));
        payload.set("settings", settings);
        try {
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, key(password, salt, ITERATIONS), new GCMParameterSpec(TAG_BITS, nonce));
            cipher.updateAAD(header(ITERATIONS));
            byte[] encrypted = cipher.doFinal(mapper.writeValueAsBytes(payload));
            ObjectNode envelope = mapper.createObjectNode();
            envelope.put("format", FORMAT);
            envelope.put("version", VERSION);
            envelope.put("kdf", KDF);
            envelope.put("iterations", ITERATIONS);
            envelope.put("cipher", "AES-256-GCM");
            envelope.put("salt", Base64.getEncoder().encodeToString(salt));
            envelope.put("nonce", Base64.getEncoder().encodeToString(nonce));
            envelope.put("data", Base64.getEncoder().encodeToString(encrypted));
            return mapper.writerWithDefaultPrettyPrinter().writeValueAsString(envelope);
        } catch (GeneralSecurityException failure) {
            throw new IOException("Encryption failed: " + failure.getMessage(), failure);
        }
    }

    /** The settings of an envelope. Throws IllegalArgumentException with a readable reason when it cannot be used. */
    static ObjectNode decrypt(ObjectMapper mapper, JsonNode envelope, char[] password) {
        if (!(envelope instanceof ObjectNode) || !FORMAT.equals(envelope.path("format").asText())) {
            throw new IllegalArgumentException("This is not an encrypted PlcDock settings file");
        }
        if (envelope.path("version").asInt() != VERSION) {
            throw new IllegalArgumentException("Unsupported file version " + envelope.path("version").asText());
        }
        if (!KDF.equals(envelope.path("kdf").asText()) || !"AES-256-GCM".equals(envelope.path("cipher").asText())) {
            throw new IllegalArgumentException("Unsupported encryption in this settings file");
        }
        int iterations = envelope.path("iterations").asInt();
        if (iterations < 100_000 || iterations > MAX_ITERATIONS) {
            throw new IllegalArgumentException("The key derivation of this settings file is not accepted");
        }
        byte[] salt = decode(envelope, "salt");
        byte[] nonce = decode(envelope, "nonce");
        byte[] data = decode(envelope, "data");
        if (salt.length != SALT_BYTES || nonce.length != NONCE_BYTES || data.length <= TAG_BITS / 8) {
            throw new IllegalArgumentException("The settings file is damaged");
        }
        checkPassword(password);
        byte[] plain;
        try {
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, key(password, salt, iterations), new GCMParameterSpec(TAG_BITS, nonce));
            cipher.updateAAD(header(iterations));
            plain = cipher.doFinal(data);
        } catch (AEADBadTagException failure) {
            throw new IllegalArgumentException("Wrong password, or the file has been changed or is damaged");
        } catch (GeneralSecurityException failure) {
            throw new IllegalArgumentException("The settings file cannot be decrypted: " + failure.getMessage());
        }
        try {
            JsonNode payload = mapper.readTree(plain);
            JsonNode settings = payload.path("settings");
            if (!(settings instanceof ObjectNode object)) {
                throw new IllegalArgumentException("The settings file has no settings");
            }
            if (!checksum(mapper, settings).equals(payload.path("sha256").asText())) {
                throw new IllegalArgumentException("The checksum of the settings does not match");
            }
            validate(object);
            return object;
        } catch (IOException failure) {
            throw new IllegalArgumentException("The settings file is damaged");
        }
    }

    /** Checks the structure of the settings; nothing unknown or malformed is taken over. */
    static void validate(JsonNode settings) {
        if (!(settings instanceof ObjectNode object)) {
            throw new IllegalArgumentException("The settings must be a JSON object");
        }
        if (object.isEmpty()) {
            throw new IllegalArgumentException("The settings are empty");
        }
        object.propertyNames().forEach(name -> {
            if (!SECTIONS.contains(name)) {
                throw new IllegalArgumentException("Unknown section \"" + name + "\"");
            }
        });
        JsonNode adapters = object.get("adapters");
        if (adapters != null) {
            if (!adapters.isArray()) {
                throw new IllegalArgumentException("Section adapters must be a list");
            }
            for (JsonNode entry : adapters) {
                validateAdapter(entry);
            }
        }
        JsonNode security = object.get("security");
        if (security != null) {
            validateSecurity(security);
        }
        for (String name : List.of("markers", "markerDevices", "e60Comments", "netStations", "influx", "markerActions", "projectFiles", "macros", "developer")) {
            JsonNode section = object.get(name);
            if (section != null && !section.isContainer() && !section.isNull()) {
                throw new IllegalArgumentException("Section " + name + " has the wrong type");
            }
        }
        JsonNode macros = object.get("macros");
        if (macros != null && !macros.isNull()) {
            validateMacros(macros);
        }
        JsonNode developer = object.get("developer");
        if (developer != null && !developer.isNull()) {
            validateDeveloper(developer);
        }
    }

    /** The macros of every PLC go through the same check as a macro saved in the editor. */
    private static void validateMacros(JsonNode macros) {
        if (!macros.isObject()) {
            throw new IllegalArgumentException("Section macros must be an object with a list of macros per PLC");
        }
        macros.properties().forEach(plc -> {
            if (!plc.getValue().isArray()) {
                throw new IllegalArgumentException("Section macros: the macros of " + plc.getKey() + " must be a list");
            }
            for (JsonNode macro : plc.getValue()) {
                try {
                    MacroStore.validate(macro);
                } catch (IllegalArgumentException failure) {
                    throw new IllegalArgumentException("Section macros (" + plc.getKey() + "): " + failure.getMessage());
                }
            }
        });
    }

    /** The checks of the developer page for the ports, board names and modes; an imported file must not bypass them. */
    private static void validateDeveloper(JsonNode developer) {
        if (!developer.isObject()) {
            throw new IllegalArgumentException("Section developer must be an object");
        }
        range(developer, "port", 0, 65535);
        range(developer, "basePort", 1, 65535);
        JsonNode entries = developer.get("entries");
        if (entries == null || entries.isNull()) {
            return;
        }
        if (!entries.isArray()) {
            throw new IllegalArgumentException("Section developer: entries must be a list");
        }
        Set<String> names = new java.util.HashSet<>();
        Set<Integer> ports = new java.util.HashSet<>();
        for (JsonNode entry : entries) {
            if (!entry.isObject()) {
                throw new IllegalArgumentException("Section developer: an entry is not an object");
            }
            String name = entry.path("name").asText("");
            if (!name.matches("[A-Za-z0-9_-]{1,40}")) {
                throw new IllegalArgumentException("Section developer: use letters, digits, - and _ for the name of a board");
            }
            if (!names.add(name)) {
                throw new IllegalArgumentException("Section developer: the name " + name + " is used twice");
            }
            String mode = entry.path("mode").asText("forward");
            if (!mode.equals("forward") && !mode.equals("mock")) {
                throw new IllegalArgumentException("Section developer: choose forward or mock for " + name);
            }
            range(entry, "port", 0, 65535);
            if (developer.path("enabled").asBoolean(false) && entry.path("enabled").asBoolean(true)
                    && (entry.path("port").asInt(0) < 1 || !ports.add(entry.path("port").asInt(0)))) {
                throw new IllegalArgumentException("Section developer: enter a free port between 1 and 65535 for " + name);
            }
        }
    }

    private static void validateAdapter(JsonNode entry) {
        if (!entry.isObject()) {
            throw new IllegalArgumentException("An adapter entry is not an object");
        }
        text(entry, "name", true);
        text(entry, "host", false);
        text(entry, "folder", false);
        text(entry, "mode", false);
        range(entry, "port", 0, 65535);
        range(entry, "com", 0, 255);
        range(entry, "baudRate", 0, 4_000_000);
        range(entry, "idleTimeoutSeconds", 0, 86_400);
        range(entry, "waitingTimeMs", 0, 600_000);
    }

    private static void validateSecurity(JsonNode security) {
        if (!security.isObject()) {
            throw new IllegalArgumentException("Section security must be an object");
        }
        for (String hash : new String[] {"passwordHash", "apiPasswordHash"}) {
            JsonNode value = security.get(hash);
            if (value != null && !value.isNull() && !(value.isTextual() && value.asText().matches("(\\{bcrypt\\})?\\$2.*"))) {
                throw new IllegalArgumentException("Section security: " + hash + " is not a password hash");
            }
        }
        text(security, "user", false);
        text(security, "apiUser", false);
        JsonNode ips = security.get("allowedIps");
        if (ips != null && !ips.isNull()) {
            if (!ips.isArray()) {
                throw new IllegalArgumentException("Section security: allowedIps must be a list");
            }
            for (JsonNode ip : ips) {
                if (!ip.isTextual()) {
                    throw new IllegalArgumentException("Section security: allowedIps must contain text");
                }
            }
        }
    }

    private static void text(JsonNode node, String field, boolean required) {
        JsonNode value = node.get(field);
        if (value == null || value.isNull()) {
            if (required) {
                throw new IllegalArgumentException("A required field is missing: " + field);
            }
            return;
        }
        if (!value.isTextual() || (required && value.asText().isBlank())) {
            throw new IllegalArgumentException("Field " + field + " must be text");
        }
    }

    private static void range(JsonNode node, String field, int min, int max) {
        JsonNode value = node.get(field);
        if (value == null || value.isNull()) {
            return;
        }
        if (!value.isInt() || value.asInt() < min || value.asInt() > max) {
            throw new IllegalArgumentException("Field " + field + " must be a number from " + min + " to " + max);
        }
    }

    private static void checkPassword(char[] password) {
        if (password == null || password.length < MIN_PASSWORD_LENGTH) {
            throw new IllegalArgumentException("The password needs at least " + MIN_PASSWORD_LENGTH + " characters");
        }
    }

    private static byte[] decode(JsonNode envelope, String field) {
        try {
            return Base64.getDecoder().decode(envelope.path(field).asText());
        } catch (IllegalArgumentException failure) {
            throw new IllegalArgumentException("The settings file is damaged");
        }
    }

    private static byte[] header(int iterations) {
        return (FORMAT + "|" + VERSION + "|" + KDF + "|" + iterations).getBytes(StandardCharsets.UTF_8);
    }

    private static SecretKeySpec key(char[] password, byte[] salt, int iterations) throws GeneralSecurityException {
        PBEKeySpec spec = new PBEKeySpec(password, salt, iterations, 256);
        try {
            return new SecretKeySpec(SecretKeyFactory.getInstance(KDF).generateSecret(spec).getEncoded(), "AES");
        } finally {
            spec.clearPassword();
        }
    }

    /** SHA-256 of the settings in a fixed form (compact JSON). */
    private static String checksum(ObjectMapper mapper, JsonNode settings) throws IOException {
        try {
            byte[] canonical = mapper.writeValueAsBytes(settings);
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(canonical));
        } catch (GeneralSecurityException failure) {
            throw new IOException(failure);
        }
    }
}
