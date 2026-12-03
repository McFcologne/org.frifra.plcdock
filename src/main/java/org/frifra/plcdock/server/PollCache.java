package org.frifra.plcdock.server;

import java.io.IOException;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * Server-side polling for the live views: the first client that asks for a source (display, object image) starts
 * a poll at a fixed interval, every client is served from the last result, and the poll stops by itself when no
 * client has asked for it for {@link #IDLE_MILLIS}. The load on the serial line is the same for one or ten browsers.
 */
final class PollCache {
    /** How long a source is polled after the last client asked for it. */
    static final long IDLE_MILLIS = 10_000;

    private record Key(AdapterSession adapter, String kind, int net, int object) {
    }

    private static final class Entry {
        final Key key;
        volatile Callable<?> loader;
        volatile long interval;
        volatile Object value;
        volatile Exception error;
        volatile long loadedAt;
        volatile long interestAt;

        Entry(Key key) {
            this.key = key;
        }
    }

    private final Map<Key, Entry> entries = new ConcurrentHashMap<>();
    private final ScheduledExecutorService executor = Executors.newScheduledThreadPool(4, task -> {
        Thread thread = new Thread(task, "plcdock-poll");
        thread.setDaemon(true);
        return thread;
    });

    /** Result of the last poll of the source; the first call waits for the first read. A failed poll is reported until the next one works. */
    @SuppressWarnings("unchecked")
    <T> T get(AdapterSession adapter, String kind, int net, int object, long intervalMillis, Callable<T> loader)
            throws IOException {
        Entry entry = entries.computeIfAbsent(new Key(adapter, kind, net, object), Entry::new);
        entry.interestAt = System.currentTimeMillis();
        entry.loader = loader;
        entry.interval = intervalMillis;
        if (entry.loadedAt == 0) {
            synchronized (entry) {
                if (entry.loadedAt == 0) {
                    refresh(entry);
                    executor.schedule(() -> tick(entry), entry.interval, TimeUnit.MILLISECONDS);
                }
            }
        }
        Exception failure = entry.error;
        if (failure != null) {
            if (failure instanceof IOException io) {
                throw io;
            }
            if (failure instanceof RuntimeException runtime) {
                throw runtime;
            }
            throw new IOException(failure.getMessage(), failure);
        }
        return (T) entry.value;
    }

    /** After a key press or a write the sources of that adapter are read again at once. */
    void invalidate(AdapterSession adapter) {
        for (Entry entry : entries.values()) {
            if (entry.key.adapter() == adapter && entry.loadedAt != 0) {
                executor.execute(() -> refresh(entry));
            }
        }
    }

    private void tick(Entry entry) {
        if (System.currentTimeMillis() - entry.interestAt > IDLE_MILLIS) {
            entries.remove(entry.key, entry);
            return;
        }
        refresh(entry);
        executor.schedule(() -> tick(entry), entry.interval, TimeUnit.MILLISECONDS);
    }

    private void refresh(Entry entry) {
        try {
            entry.value = entry.loader.call();
            entry.error = null;
        } catch (Exception failure) {
            entry.error = failure;
        }
        entry.loadedAt = System.currentTimeMillis();
    }
}
