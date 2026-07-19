package dev.vighnesh.jedis.util;

/**
 * Millisecond time source for TTLs. The production implementation is
 * monotonic (nanoTime-based) so expirations are immune to wall-clock jumps;
 * tests substitute a fake clock and advance it explicitly.
 */
@FunctionalInterface
public interface Clock {
    long millis();

    static Clock monotonic() {
        long originNanos = System.nanoTime();
        long originMillis = System.currentTimeMillis();
        return () -> originMillis + (System.nanoTime() - originNanos) / 1_000_000;
    }
}
