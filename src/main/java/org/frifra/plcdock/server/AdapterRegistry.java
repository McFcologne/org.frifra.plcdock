package org.frifra.plcdock.server;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * All configured adapters. Every adapter is reachable below its own virtual folder, for example
 * {@code /keller/easy.cmd} or {@code /dach/api/v1/device/0/clock}. The adapter {@code default}
 * answers on the root paths. The setup is kept in the settings file (see {@link SettingsStore}).
 */
@Service
final class AdapterRegistry {
    private static final Logger LOG = LoggerFactory.getLogger(AdapterRegistry.class);
    static final String DEFAULT = "default";
    private static final Pattern NAME = Pattern.compile("[a-z0-9][a-z0-9_-]{0,31}");
    private static final Set<String> RESERVED = Set.of("api", "css", "js", "img", "lib", "fonts",
            "static", "error", "easy", "index", "swagger", "readme", "adapter-test", "openapi", "docs");

    /** Persisted form of one adapter. */
    record Entry(String name, int com, String host, int port, String mode, int baudRate,
                 int idleTimeoutSeconds, int waitingTimeMs, String folder, String type) {
        Entry {
            type = type == null || type.isBlank() ? TYPE_EASY_SERIAL : type.trim();
        }
    }

    /** Kind of PLC connection. Only the EASY serial protocol (easy800, MFD-Titan) exists; the field keeps room for more. */
    static final String TYPE_EASY_SERIAL = "easy-serial";
    private static final Set<String> TYPES = Set.of(TYPE_EASY_SERIAL);

    private final Map<String, AdapterSession> sessions = new LinkedHashMap<>();
    /** Simulated controllers of the capture endpoint, reachable on loopback ports. Runtime only: never saved. */
    private final Map<String, AdapterSession> mocks = new LinkedHashMap<>();
    private int readTimeoutMs = 500;
    private final ObjectMapper mapper;
    private final SettingsStore store;
    private final int connectTimeout;
    private final boolean tracing;

    AdapterRegistry(ObjectMapper mapper,
                    SettingsStore store,
                    @Value("${plcdock.adapter-host}") String host,
                    @Value("${plcdock.adapter-port}") int port,
                    @Value("${plcdock.transport-mode:auto}") String transportMode,
                    @Value("${plcdock.adapter-baud-rate}") int baudRate,
                    @Value("${plcdock.connect-timeout-ms}") int connectTimeout,
                    @Value("${plcdock.read-timeout-ms}") int readTimeout,
                    @Value("${plcdock.idle-timeout-seconds}") int idleTimeoutSeconds,
                    @Value("${plcdock.wire-trace:false}") boolean tracing) {
        this.mapper = mapper;
        this.store = store;
        this.connectTimeout = connectTimeout;
        this.tracing = tracing;
        sessions.put(DEFAULT, new AdapterSession(DEFAULT, 0, host, port, transportMode, baudRate,
                connectTimeout, readTimeout, idleTimeoutSeconds, tracing));
        load();
    }

    private void load() {
        try {
            var section = store.section("adapters");
            if (section != null) {
                for (Entry entry : mapper.treeToValue(section, Entry[].class)) {
                    apply(entry);
                }
            }
        } catch (IOException | IllegalArgumentException failure) {
            throw new IllegalStateException("Cannot read adapter setup: " + failure.getMessage(), failure);
        }
    }

    /** Takes over the adapters of the settings store, for example after an import. */
    synchronized void reload() {
        for (String name : List.copyOf(sessions.keySet())) {
            if (!name.equals(DEFAULT)) {
                try {
                    sessions.get(name).close();
                } catch (IOException ignored) {
                    // the connection is dropped anyway
                }
                sessions.remove(name);
            }
        }
        load();
        LOG.info("Adapter setup reloaded: {} folder(s)", sessions.size());
    }

    synchronized AdapterSession find(String name) {
        if (name == null || name.isEmpty()) {
            return sessions.get(DEFAULT);
        }
        AdapterSession session = sessions.get(name);
        if (session == null && mocks.containsKey(name)) {
            return mocks.get(name);
        }
        if (session == null || name.equals(DEFAULT)) {
            AdapterSession fallback = sessions.get(DEFAULT);
            return name.equals(fallback.folderName()) ? fallback : null;
        }
        return session;
    }

    /** The configured adapters and the running mocks (for the console's PLC selection). */
    synchronized List<AdapterSession.Info> list() {
        return java.util.stream.Stream.concat(sessions.values().stream(), mocks.values().stream())
                .map(AdapterSession::info).toList();
    }

    /** Only the adapters of the setup: what is saved, polled by the health check or offered to the capture endpoint. */
    synchronized List<AdapterSession.Info> listConfigured() {
        return sessions.values().stream().map(AdapterSession::info).toList();
    }

    /**
     * Makes the running mocks (folder to loopback port) selectable like a PLC. A folder that a real adapter uses
     * stays with the adapter. Earlier mock entries are dropped.
     */
    synchronized void setMocks(Map<String, Integer> ports) {
        for (AdapterSession old : mocks.values()) {
            try {
                old.close();
            } catch (IOException ignored) {
                // the connection is dropped anyway
            }
        }
        mocks.clear();
        ports.forEach((folder, port) -> {
            if (sessions.containsKey(folder) || folder.equals(sessions.get(DEFAULT).folderName())) {
                return;
            }
            AdapterSession session = new AdapterSession(folder, 0, "127.0.0.1", port, "rfc2217", 9600, connectTimeout,
                    readTimeoutMs, 30, tracing);
            session.setMock(true);
            mocks.put(folder, session);
        });
    }

    /** All connections (adapters and mocks) for the REST API, each with the clients that share it. */
    synchronized List<Map<String, Object>> connectionList() {
        return java.util.stream.Stream.concat(sessions.values().stream(), mocks.values().stream())
                .map(session -> RestShapes.connection(session.info(), session.sharedWith())).toList();
    }

    synchronized String connections() {
        return String.join("\r\n", java.util.stream.Stream.concat(sessions.values().stream(), mocks.values().stream())
                .map(AdapterSession::summary).toList());
    }

    synchronized AdapterSession.Info save(Entry entry) throws IOException {
        return save(entry, null);
    }

    /** Saves the settings and, when newName differs from the entry name, renames the folder. */
    synchronized AdapterSession.Info save(Entry entry, String newName) throws IOException {
        String target = newName == null ? "" : newName.trim().toLowerCase();
        String old = entry.name() == null ? "" : entry.name().trim();
        boolean rename = !target.isEmpty() && !target.equals(old);
        if (rename) {
            if (old.equals(DEFAULT)) {
                throw new IllegalArgumentException("The default adapter cannot be renamed; set its optional folder instead");
            }
            if (!sessions.containsKey(old)) {
                throw new IllegalArgumentException("Unknown folder: " + old);
            }
            checkFolderName(target);
            if (sessions.containsKey(target) || target.equals(sessions.get(DEFAULT).folderName())) {
                throw new IllegalArgumentException("Folder /" + target + "/ already exists");
            }
        }
        AdapterSession session = apply(entry);
        LOG.info("Folder '{}' saved{}", rename ? target : old, rename ? " (renamed from " + old + ")" : "");
        if (rename) {
            Map<String, AdapterSession> ordered = new LinkedHashMap<>();
            sessions.forEach((key, value) -> ordered.put(key.equals(old) ? target : key, value));
            session.rename(target);
            sessions.clear();
            sessions.putAll(ordered);
        }
        persist();
        return session.info();
    }

    private AdapterSession apply(Entry entry) throws IOException {
        String name = entry.name() == null ? "" : entry.name().trim();
        if (!name.equals(DEFAULT)) {
            checkFolderName(name);
        }
        if (!TYPES.contains(entry.type())) {
            throw new IllegalArgumentException("Unknown PLC type: " + entry.type());
        }
        String folder = entry.folder() == null ? "" : entry.folder().trim().toLowerCase();
        if (name.equals(DEFAULT) && !folder.isEmpty()) {
            checkFolderName(folder);
            if (sessions.containsKey(folder)) {
                throw new IllegalArgumentException("Folder /" + folder + "/ is already used by another adapter");
            }
        }
        if (mocks.containsKey(name)) {
            throw new IllegalArgumentException("Folder /" + name + "/ is used by a running mock");
        }
        if (!name.equals(DEFAULT) && name.equals(sessions.get(DEFAULT).folderName())) {
            throw new IllegalArgumentException("Folder /" + name + "/ is already used by the default adapter");
        }
        String host = entry.host() == null ? "" : entry.host().trim();
        if (name.equals(DEFAULT) && host.isEmpty()) {
            AdapterSession fallback = sessions.get(DEFAULT);
            fallback.setFolder(folder);
            fallback.setType(entry.type());
            return fallback;
        }
        for (AdapterSession other : sessions.values()) {
            AdapterSession.Info info = other.info();
            if (!other.name().equals(name) && info.host().equals(host) && info.port() == entry.port()) {
                throw new IllegalArgumentException(host + ":" + entry.port() + " is already used by "
                        + other.summary().split(" ")[0]);
            }
        }
        AdapterSession session = sessions.get(name);
        boolean created = session == null;
        if (created) {
            session = new AdapterSession(name, 0, "", entry.port(), "auto", entry.baudRate(), connectTimeout,
                    entry.waitingTimeMs() > 0 ? entry.waitingTimeMs() : 1, entry.idleTimeoutSeconds(), tracing);
        }
        session.update(entry.com(), host, entry.port(), entry.mode(), entry.baudRate(),
                entry.idleTimeoutSeconds(), entry.waitingTimeMs());
        session.setType(entry.type());
        if (name.equals(DEFAULT)) {
            session.setFolder(folder);
        }
        if (created) {
            sessions.put(name, session);
        }
        return session;
    }

    private static void checkFolderName(String name) {
        if (!NAME.matcher(name).matches() || RESERVED.contains(name) || name.equals(DEFAULT)) {
            throw new IllegalArgumentException("Folder name: 1-32 characters a-z, 0-9, - or _ (not "
                    + String.join(", ", RESERVED.stream().sorted().toList()) + ")");
        }
    }

    synchronized void remove(String name) throws IOException {
        if (name.equals(DEFAULT)) {
            throw new IllegalArgumentException("The default adapter cannot be removed");
        }
        AdapterSession session = sessions.get(name);
        if (session == null) {
            throw new IllegalArgumentException("Unknown folder: " + name);
        }
        session.close();
        sessions.remove(name);
        LOG.info("Folder /{}/ removed", name);
        persist();
    }

    synchronized void closeAll() throws IOException {
        for (AdapterSession session : sessions.values()) {
            session.close();
        }
        for (AdapterSession session : mocks.values()) {
            session.close();
        }
    }

    /** Every second. The registry lock is only held to copy the list: a session lock can be held by a running exchange. */
    @Scheduled(fixedDelay = 1000)
    void closeIdle() {
        List<AdapterSession> all;
        synchronized (this) {
            all = java.util.stream.Stream.concat(sessions.values().stream(), mocks.values().stream()).toList();
        }
        all.forEach(AdapterSession::closeIfIdle);
    }

    private void persist() throws IOException {
        List<Entry> entries = new ArrayList<>();
        for (AdapterSession.Info info : listConfigured()) {
            if (!info.host().isEmpty() || !info.name().equals(DEFAULT) || !info.folder().isEmpty()) {
                entries.add(new Entry(info.name(), info.com(), info.host(), info.port(), info.mode(),
                        info.baudRate(), info.idleTimeoutSeconds(), info.waitingTimeMs(),
                        info.name().equals(DEFAULT) ? info.folder() : null, info.type()));
            }
        }
        store.put("adapters", entries);
    }

    @PreDestroy
    void shutdown() {
        try {
            closeAll();
        } catch (IOException failure) {
            throw new UncheckedIOException(failure);
        }
    }
}
