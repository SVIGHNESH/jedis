package dev.vighnesh.jedis.util;

/** Manually advanced clock so expiry tests are deterministic and sleep-free. */
public final class FakeClock implements Clock {
    private long now = 1_000_000;

    @Override
    public long millis() {
        return now;
    }

    public void advance(long ms) {
        now += ms;
    }
}
