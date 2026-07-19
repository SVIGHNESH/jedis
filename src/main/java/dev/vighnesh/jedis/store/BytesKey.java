package dev.vighnesh.jedis.store;

import java.util.Arrays;

/**
 * Binary-safe map key: wraps the raw key bytes with a cached hash.
 * Keys are never decoded to String, so any byte sequence is a valid key.
 */
public final class BytesKey {
    private final byte[] bytes;
    private final int hash;

    private BytesKey(byte[] bytes) {
        this.bytes = bytes;
        this.hash = Arrays.hashCode(bytes);
    }

    /** Wraps without copying; callers must not mutate the array afterwards. */
    public static BytesKey of(byte[] bytes) {
        return new BytesKey(bytes);
    }

    public byte[] bytes() {
        return bytes;
    }

    @Override
    public boolean equals(Object o) {
        return o instanceof BytesKey other && Arrays.equals(bytes, other.bytes);
    }

    @Override
    public int hashCode() {
        return hash;
    }
}
