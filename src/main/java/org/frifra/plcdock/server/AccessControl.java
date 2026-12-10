package org.frifra.plcdock.server;

import tools.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;

import java.io.IOException;

/**
 * The administrator account and the switch for Basic Auth on the API. The accounts are kept in the
 * {@code security} section of the settings file (see {@link SettingsStore}) with bcrypt hashes.
 */
@Service
final class AccessControl {
    private record Stored(String user, String passwordHash, boolean apiAuth, java.util.List<String> allowedIps,
                          String apiUser, String apiPasswordHash) {
        Stored {
            allowedIps = allowedIps == null ? java.util.List.of() : java.util.List.copyOf(allowedIps);
        }
    }

    private static final Logger LOG = LoggerFactory.getLogger(AccessControl.class);

    private final ObjectMapper mapper;
    private final PasswordEncoder encoder;
    private final SettingsStore store;
    private Stored stored = new Stored(null, null, false, null, null, null);

    /**
     * With {@code plcdock.admin-password} (environment PLCDOCK_ADMIN_PASSWORD, for containers) and no administrator
     * yet, that account is created at startup; an existing administrator is never changed.
     */
    AccessControl(ObjectMapper mapper, PasswordEncoder encoder, SettingsStore store,
                  @Value("${plcdock.admin-user:admin}") String initialUser,
                  @Value("${plcdock.admin-password:}") String initialPassword) {
        this.mapper = mapper;
        this.encoder = encoder;
        this.store = store;
        try {
            reload();
            if (!adminConfigured() && !initialPassword.isEmpty()) {
                save(initialUser.isBlank() ? "admin" : initialUser, initialPassword, false);
            }
        } catch (IOException failure) {
            throw new IllegalStateException("Cannot read security settings: " + failure.getMessage(), failure);
        }
    }

    /** Takes over the security section of the settings store, for example after an import. */
    synchronized void reload() throws IOException {
        var section = store.section("security");
        stored = section == null ? new Stored(null, null, false, null, null, null)
                : mapper.treeToValue(section, Stored.class);
    }

    synchronized boolean adminConfigured() {
        return stored.user() != null && stored.passwordHash() != null;
    }

    synchronized String user() {
        return stored.user();
    }

    synchronized String passwordHash() {
        return stored.passwordHash();
    }

    /** Version of the administrator's credentials; changes with the name or the password. Null without administrator. */
    synchronized String loginIdentity() {
        return adminConfigured() ? LoginTokens.hash(stored.user() + "\0" + stored.passwordHash()) : null;
    }

    synchronized boolean apiAuth() {
        return (adminConfigured() || apiUserConfigured()) && stored.apiAuth();
    }

    /** The stored switch, independent of whether an account exists. */
    synchronized boolean apiAuthSetting() {
        return stored.apiAuth();
    }

    synchronized void saveApiAuth(boolean enabled) throws IOException {
        if (enabled && !adminConfigured() && !apiUserConfigured()) {
            throw new IllegalArgumentException("Set an administrator or an API account first");
        }
        LOG.info("API Basic Auth {}", enabled ? "on" : "off");
        write(new Stored(stored.user(), stored.passwordHash(), enabled, stored.allowedIps(),
                stored.apiUser(), stored.apiPasswordHash()));
    }

    /**
     * Checks a name and password against the accounts the API accepts: the administrator and the separate API account.
     * Nothing matches while no account is set up. An unknown name costs as much time as a wrong password.
     */
    boolean authenticate(String name, String password) {
        String hash = null;
        synchronized (this) {
            if (name != null && adminConfigured() && stored.user().equals(name)) {
                hash = stored.passwordHash();
            } else if (name != null && apiUserConfigured() && stored.apiUser().equals(name)) {
                hash = stored.apiPasswordHash();
            }
        }
        boolean matches = encoder.matches(password == null ? "" : password, hash == null ? unknownAccountHash() : hash);
        return hash != null && matches;
    }

    private volatile String unknownHash;

    private String unknownAccountHash() {
        String hash = unknownHash;
        if (hash == null) {
            hash = encoder.encode("no such account");
            unknownHash = hash;
        }
        return hash;
    }

    synchronized boolean apiUserConfigured() {
        return stored.apiUser() != null && stored.apiPasswordHash() != null;
    }

    synchronized String apiUser() {
        return stored.apiUser();
    }

    synchronized String apiPasswordHash() {
        return stored.apiPasswordHash();
    }

    /** Separate API account; an empty name removes it (the API then uses the administrator's credentials). */
    synchronized void saveApiCredentials(String user, String password) throws IOException {
        String name = user == null ? "" : user.trim();
        if (name.isEmpty()) {
            LOG.info("Separate API account removed");
            write(new Stored(stored.user(), stored.passwordHash(), stored.apiAuth() && adminConfigured(),
                    stored.allowedIps(), null, null));
            return;
        }
        if (name.length() > 64 || name.contains(":")) {
            throw new IllegalArgumentException("API user name: 1-64 characters without colon");
        }
        if (name.equals(stored.user())) {
            throw new IllegalArgumentException("The API user name must differ from the administrator's");
        }
        String hash = stored.apiPasswordHash();
        if (password != null && !password.isEmpty()) {
            if (password.length() < 8) {
                throw new IllegalArgumentException("Password needs at least 8 characters");
            }
            hash = encoder.encode(password);
        } else if (!apiUserConfigured()) {
            throw new IllegalArgumentException("Set a password for the API user");
        }
        LOG.info("API account '{}' saved", name);
        write(new Stored(stored.user(), stored.passwordHash(), stored.apiAuth(), stored.allowedIps(),
                name, hash));
    }

    synchronized void save(String user, String password, boolean apiAuth) throws IOException {
        String name = user == null ? "" : user.trim();
        if (name.isEmpty() || name.length() > 64 || name.contains(":")) {
            throw new IllegalArgumentException("Administrator name: 1-64 characters without colon");
        }
        if (name.equals(stored.apiUser())) {
            throw new IllegalArgumentException("The administrator name must differ from the API user name");
        }
        String hash = stored.passwordHash();
        if (password != null && !password.isEmpty()) {
            if (password.length() < 8) {
                throw new IllegalArgumentException("Password needs at least 8 characters");
            }
            hash = encoder.encode(password);
        } else if (!adminConfigured()) {
            throw new IllegalArgumentException("Set a password for the administrator");
        }
        LOG.info("Administrator '{}' saved, API Basic Auth {}", name, apiAuth ? "on" : "off");
        write(new Stored(name, hash, apiAuth, stored.allowedIps(),
                stored.apiUser(), stored.apiPasswordHash()));
    }

    synchronized void remove() throws IOException {
        LOG.warn("Administrator removed");
        write(new Stored(null, null, apiUserConfigured() && stored.apiAuth(), stored.allowedIps(),
                stored.apiUser(), stored.apiPasswordHash()));
    }

    // ── IP whitelist for API calls ──────────────────────────────────────────────

    synchronized java.util.List<String> allowedIps() {
        return stored.allowedIps();
    }

    /** Saves the whitelist; entries are single addresses, CIDR ranges (10.0.0.0/24) or from-to ranges (10.0.0.1-10.0.0.9). */
    synchronized void saveNetwork(java.util.List<String> allowed) throws IOException {
        LOG.info("API IP whitelist saved: {}", allowed);
        write(new Stored(stored.user(), stored.passwordHash(), stored.apiAuth(), clean(allowed),
                stored.apiUser(), stored.apiPasswordHash()));
    }

    /** Checks and trims a list of whitelist entries (also used for the capture endpoint). */
    static java.util.List<String> clean(java.util.List<String> entries) {
        java.util.List<String> result = new java.util.ArrayList<>();
        for (String entry : entries == null ? java.util.List.<String>of() : entries) {
            String value = entry == null ? "" : entry.trim();
            if (!value.isEmpty()) {
                matcher(value); // validates
                result.add(value);
            }
        }
        return result;
    }

    private static java.util.function.Predicate<java.net.InetAddress> matcher(String entry) {
        try {
            int dash = entry.indexOf('-');
            if (dash > 0) {
                byte[] from = java.net.InetAddress.getByName(entry.substring(0, dash).trim()).getAddress();
                byte[] to = java.net.InetAddress.getByName(entry.substring(dash + 1).trim()).getAddress();
                if (from.length != to.length || compare(from, to) > 0) {
                    throw new IllegalArgumentException("Invalid range: " + entry);
                }
                return address -> {
                    byte[] value = address.getAddress();
                    return value.length == from.length && compare(value, from) >= 0 && compare(value, to) <= 0;
                };
            }
            if (!entry.matches("[0-9a-fA-F:.]+(/\\d{1,3})?")) {
                throw new IllegalArgumentException("Invalid address: " + entry);
            }
            var cidr = new org.springframework.security.web.util.matcher.IpAddressMatcher(entry);
            return address -> cidr.matches(address.getHostAddress());
        } catch (java.net.UnknownHostException | IllegalArgumentException invalid) {
            throw new IllegalArgumentException("Invalid IP entry: " + entry);
        }
    }

    private static int compare(byte[] a, byte[] b) {
        for (int i = 0; i < a.length; i++) {
            int difference = (a[i] & 0xff) - (b[i] & 0xff);
            if (difference != 0) {
                return difference;
            }
        }
        return 0;
    }

    static boolean matches(java.util.List<String> entries, java.net.InetAddress address) {
        return entries.stream().anyMatch(entry -> matcher(entry).test(address));
    }

    /**
     * True if no whitelist is set or the caller is on it. The direct peer must be listed, and so must every
     * address in an X-Forwarded-For header: a reverse proxy has to be listed itself, and a client cannot get in
     * by forging the header.
     */
    synchronized boolean ipAllowed(java.net.InetAddress address) {
        return stored.allowedIps().isEmpty() || matches(stored.allowedIps(), address);
    }

    /**
     * True if no whitelist is set. Otherwise two independent layers: the peer itself must always be on the
     * whitelist (the entrance), and, whenever the caller sends an X-Forwarded-For or X-Real-IP, that address
     * must be on it too (an added check, not a substitute for the peer one: a direct client cannot talk its
     * way past the whitelist just by sending either header).
     */
    synchronized boolean ipAllowed(jakarta.servlet.http.HttpServletRequest request) {
        if (stored.allowedIps().isEmpty()) {
            return true;
        }
        try {
            if (!matches(stored.allowedIps(), java.net.InetAddress.getByName(request.getRemoteAddr()))) {
                return false;
            }
            String forwarded = forwardedBy(request);
            return forwarded == null || matches(stored.allowedIps(), java.net.InetAddress.getByName(forwarded));
        } catch (java.net.UnknownHostException invalid) {
            return false;
        }
    }

    /**
     * The address to treat as the caller's, for the live log's source label: the peer, unless it is itself
     * whitelisted and sent an X-Forwarded-For (or X-Real-IP) that is also whitelisted, in which case that
     * forwarded address is used instead. This mirrors the two layers {@link #ipAllowed} enforces, so the log
     * never shows a forwarded address that was not itself vetted against the whitelist.
     */
    synchronized String effectiveAddress(jakarta.servlet.http.HttpServletRequest request) {
        String peer = request.getRemoteAddr();
        if (stored.allowedIps().isEmpty()) {
            return peer;
        }
        try {
            if (!matches(stored.allowedIps(), java.net.InetAddress.getByName(peer))) {
                return peer;
            }
            String forwarded = forwardedBy(request);
            if (forwarded != null && matches(stored.allowedIps(), java.net.InetAddress.getByName(forwarded))) {
                return forwarded;
            }
        } catch (java.net.UnknownHostException invalid) {
            return peer;
        }
        return peer;
    }

    private static String forwardedBy(jakarta.servlet.http.HttpServletRequest request) {
        String forwarded = request.getHeader("X-Forwarded-For");
        if (forwarded != null && !forwarded.isBlank()) {
            String first = forwarded.split(",")[0].strip();
            return first.length() > 100 ? first.substring(0, 100) : first;
        }
        String realIp = request.getHeader("X-Real-IP");
        return realIp != null && !realIp.isBlank() ? realIp.strip() : null;
    }

    private void write(Stored value) throws IOException {
        store.put("security", value);
        stored = value;
    }
}
