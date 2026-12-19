package com.app.shared.web;

import java.util.Iterator;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.LongSupplier;

/** Counts requests per key in one-minute windows. In memory, so each application instance limits on its own. */
public final class FixedWindowLimiter {

    private static final long WINDOW_MS = 60_000;
    private static final int MAX_KEYS = 100_000;

    private record Window(long start, int count) {}

    private final int limit;
    private final LongSupplier clock;
    private final Map<String, Window> windows = new ConcurrentHashMap<>();

    public FixedWindowLimiter(int limitPerMinute, LongSupplier clockMillis) {
        this.limit = limitPerMinute;
        this.clock = clockMillis;
    }

    /** Returns 0 when the request is allowed, otherwise the seconds to wait. */
    public int tryAcquire(String key) {
        if (limit <= 0) return 0;
        long now = clock.getAsLong();
        if (windows.size() > MAX_KEYS) evict(now);
        int[] retry = {0};
        windows.compute(key, (k, w) -> {
            if (w == null || now - w.start() >= WINDOW_MS) return new Window(now, 1);
            if (w.count() >= limit) {
                retry[0] = (int) Math.max(1, (WINDOW_MS - (now - w.start()) + 999) / 1000);
                return w;
            }
            return new Window(w.start(), w.count() + 1);
        });
        return retry[0];
    }

    private void evict(long now) {
        for (Iterator<Map.Entry<String, Window>> it = windows.entrySet().iterator(); it.hasNext(); ) {
            if (now - it.next().getValue().start() >= WINDOW_MS) it.remove();
        }
    }
}
