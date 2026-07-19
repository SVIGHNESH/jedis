package dev.vighnesh.jedis.store;

import dev.vighnesh.jedis.util.Clock;
import dev.vighnesh.jedis.util.Glob;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;

/**
 * The keyspace: Redis's two-dict design. {@code data} holds values,
 * {@code expires} holds absolute expiration times (ms) for the subset of
 * keys with a TTL. Only the event-loop thread touches this, so no locks.
 *
 * <p>Expiration is lazy (every access first reaps the key if its TTL passed)
 * plus active (the event loop's cron calls {@link #activeExpireCycle()}).
 */
public final class Store {
    /** PTTL/TTL reply when the key does not exist. */
    public static final long KEY_MISSING = -2;
    /** PTTL/TTL reply when the key exists but has no TTL. */
    public static final long NO_EXPIRY = -1;

    private static final int ACTIVE_EXPIRE_SAMPLE = 20;
    private static final long ACTIVE_EXPIRE_TIME_CAP_NANOS = 1_000_000; // ~1ms per cycle

    private final Clock clock;
    private final Map<BytesKey, RObject> data = new HashMap<>();
    private final Map<BytesKey, Long> expires = new HashMap<>();

    public Store(Clock clock) {
        this.clock = clock;
    }

    /** Returns the live value for the key, or null if absent or expired. */
    public RObject get(BytesKey key) {
        expireIfNeeded(key);
        return data.get(key);
    }

    /** Stores a value and drops any existing TTL (Redis's plain-SET semantics). */
    public void put(BytesKey key, RObject value) {
        data.put(key, value);
        expires.remove(key);
    }

    /** Stores a value keeping the key's current TTL (used by INCR/DECR). */
    public void putKeepTtl(BytesKey key, RObject value) {
        data.put(key, value);
    }

    public boolean del(BytesKey key) {
        expireIfNeeded(key);
        expires.remove(key);
        return data.remove(key) != null;
    }

    public boolean exists(BytesKey key) {
        expireIfNeeded(key);
        return data.containsKey(key);
    }

    /**
     * Sets an absolute expiration time. Returns false if the key does not exist.
     * A time at or before now deletes the key immediately, like EXPIRE with a
     * non-positive TTL.
     */
    public boolean setExpire(BytesKey key, long atMillis) {
        expireIfNeeded(key);
        if (!data.containsKey(key)) {
            return false;
        }
        if (atMillis <= clock.millis()) {
            data.remove(key);
            expires.remove(key);
        } else {
            expires.put(key, atMillis);
        }
        return true;
    }

    /** Remaining TTL in ms, or {@link #KEY_MISSING} / {@link #NO_EXPIRY}. */
    public long pttl(BytesKey key) {
        expireIfNeeded(key);
        if (!data.containsKey(key)) {
            return KEY_MISSING;
        }
        Long at = expires.get(key);
        return at == null ? NO_EXPIRY : at - clock.millis();
    }

    /** Removes the TTL. Returns true only if the key existed and had one. */
    public boolean persist(BytesKey key) {
        expireIfNeeded(key);
        return data.containsKey(key) && expires.remove(key) != null;
    }

    /** All live keys matching the glob pattern (KEYS). */
    public List<byte[]> keys(byte[] pattern) {
        List<byte[]> matches = new ArrayList<>();
        long now = clock.millis();
        for (Map.Entry<BytesKey, RObject> entry : data.entrySet()) {
            Long at = expires.get(entry.getKey());
            if (at != null && at <= now) {
                continue; // expired but not yet reaped; must not be visible
            }
            byte[] keyBytes = entry.getKey().bytes();
            if (Glob.matches(pattern, keyBytes)) {
                matches.add(keyBytes);
            }
        }
        return matches;
    }

    public int size() {
        return data.size();
    }

    public void flushAll() {
        data.clear();
        expires.clear();
    }

    private void expireIfNeeded(BytesKey key) {
        Long at = expires.get(key);
        if (at != null && at <= clock.millis()) {
            expires.remove(key);
            data.remove(key);
        }
    }

    /**
     * Active expiry, modeled on Redis: sample up to 20 keys with a TTL, reap
     * the expired ones, and repeat while more than 25% of the sample was
     * expired - capped at ~1ms so the event loop stays responsive.
     */
    public void activeExpireCycle() {
        if (expires.isEmpty()) {
            return;
        }
        long deadline = System.nanoTime() + ACTIVE_EXPIRE_TIME_CAP_NANOS;
        boolean keepGoing = true;
        while (keepGoing && System.nanoTime() < deadline) {
            long now = clock.millis();
            int sampled = 0;
            int reaped = 0;
            Iterator<Map.Entry<BytesKey, Long>> it = expires.entrySet().iterator();
            while (it.hasNext() && sampled < ACTIVE_EXPIRE_SAMPLE) {
                Map.Entry<BytesKey, Long> entry = it.next();
                sampled++;
                if (entry.getValue() <= now) {
                    data.remove(entry.getKey());
                    it.remove();
                    reaped++;
                }
            }
            keepGoing = sampled > 0 && reaped * 4 > sampled;
        }
    }
}
