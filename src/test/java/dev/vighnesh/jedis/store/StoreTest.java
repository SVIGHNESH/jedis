package dev.vighnesh.jedis.store;

import dev.vighnesh.jedis.store.RObject.StringValue;
import dev.vighnesh.jedis.util.FakeClock;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class StoreTest {
    private FakeClock clock;
    private Store store;

    private static BytesKey key(String s) {
        return BytesKey.of(s.getBytes(StandardCharsets.US_ASCII));
    }

    private static StringValue value(String s) {
        return new StringValue(s.getBytes(StandardCharsets.US_ASCII));
    }

    @BeforeEach
    void setUp() {
        clock = new FakeClock();
        store = new Store(clock);
    }

    @Test
    void basicPutGetDelExists() {
        store.put(key("a"), value("1"));
        assertNotNull(store.get(key("a")));
        assertTrue(store.exists(key("a")));
        assertEquals(1, store.size());
        assertTrue(store.del(key("a")));
        assertFalse(store.del(key("a")));
        assertNull(store.get(key("a")));
    }

    @Test
    void lazyExpiryOnEveryAccessPath() {
        store.put(key("a"), value("1"));
        store.setExpire(key("a"), clock.millis() + 100);
        assertTrue(store.exists(key("a")));
        clock.advance(101);
        assertNull(store.get(key("a")));

        store.put(key("b"), value("1"));
        store.setExpire(key("b"), clock.millis() + 100);
        clock.advance(101);
        assertFalse(store.exists(key("b")));

        store.put(key("c"), value("1"));
        store.setExpire(key("c"), clock.millis() + 100);
        clock.advance(101);
        assertEquals(Store.KEY_MISSING, store.pttl(key("c")));

        store.put(key("d"), value("1"));
        store.setExpire(key("d"), clock.millis() + 100);
        clock.advance(101);
        assertFalse(store.del(key("d")), "expired key must count as already gone");
    }

    @Test
    void pttlSemantics() {
        assertEquals(Store.KEY_MISSING, store.pttl(key("nope")));
        store.put(key("a"), value("1"));
        assertEquals(Store.NO_EXPIRY, store.pttl(key("a")));
        store.setExpire(key("a"), clock.millis() + 5000);
        assertEquals(5000, store.pttl(key("a")));
        clock.advance(2000);
        assertEquals(3000, store.pttl(key("a")));
    }

    @Test
    void persistRemovesOnlyExistingTtl() {
        store.put(key("a"), value("1"));
        assertFalse(store.persist(key("a")), "no TTL to remove");
        store.setExpire(key("a"), clock.millis() + 5000);
        assertTrue(store.persist(key("a")));
        assertEquals(Store.NO_EXPIRY, store.pttl(key("a")));
        clock.advance(10_000);
        assertTrue(store.exists(key("a")), "persisted key must not expire");
    }

    @Test
    void plainPutClearsTtlButPutKeepTtlKeepsIt() {
        store.put(key("a"), value("1"));
        store.setExpire(key("a"), clock.millis() + 5000);
        store.put(key("a"), value("2"));
        assertEquals(Store.NO_EXPIRY, store.pttl(key("a")));

        store.put(key("b"), value("1"));
        store.setExpire(key("b"), clock.millis() + 5000);
        store.putKeepTtl(key("b"), value("2"));
        assertEquals(5000, store.pttl(key("b")));
    }

    @Test
    void setExpireInPastDeletesImmediately() {
        store.put(key("a"), value("1"));
        assertTrue(store.setExpire(key("a"), clock.millis() - 1));
        assertFalse(store.exists(key("a")));
        assertFalse(store.setExpire(key("missing"), clock.millis() + 1000));
    }

    @Test
    void activeExpireCycleReapsUntouchedKeys() {
        for (int i = 0; i < 100; i++) {
            store.put(key("k" + i), value("v"));
            store.setExpire(key("k" + i), clock.millis() + 100);
        }
        store.put(key("stay"), value("v"));
        clock.advance(200);
        // No key is ever accessed again; only the active cycle can reclaim them.
        for (int i = 0; i < 50 && store.size() > 1; i++) {
            store.activeExpireCycle();
        }
        assertEquals(1, store.size(), "active expiry should reap all expired keys");
        assertTrue(store.exists(key("stay")));
    }

    @Test
    void expiredButUnreapedKeysInvisibleToKeys() {
        store.put(key("a"), value("1"));
        store.put(key("b"), value("1"));
        store.setExpire(key("b"), clock.millis() + 100);
        clock.advance(200);
        var matches = store.keys("*".getBytes(StandardCharsets.US_ASCII));
        assertEquals(1, matches.size());
        assertEquals("a", new String(matches.get(0), StandardCharsets.US_ASCII));
    }

    @Test
    void flushAllClearsEverything() {
        store.put(key("a"), value("1"));
        store.setExpire(key("a"), clock.millis() + 100);
        store.flushAll();
        assertEquals(0, store.size());
        assertEquals(Store.KEY_MISSING, store.pttl(key("a")));
    }
}
