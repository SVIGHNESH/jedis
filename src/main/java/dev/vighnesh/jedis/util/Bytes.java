package dev.vighnesh.jedis.util;

import java.nio.charset.StandardCharsets;

/** Byte-level helpers so keys and values never take an accidental String detour. */
public final class Bytes {
    private Bytes() {
    }

    /**
     * Parses a long from ASCII bytes, Redis-strict: optional leading '-',
     * then digits only. Throws NumberFormatException on anything else,
     * including overflow, "+5", whitespace, or empty input.
     */
    public static long parseLong(byte[] bytes) {
        if (bytes.length == 0) {
            throw new NumberFormatException("empty");
        }
        int start = bytes[0] == '-' ? 1 : 0;
        if (start == bytes.length) {
            throw new NumberFormatException("no digits");
        }
        for (int i = start; i < bytes.length; i++) {
            if (bytes[i] < '0' || bytes[i] > '9') {
                throw new NumberFormatException("non-digit");
            }
        }
        // Delegate to Long.parseLong for correct overflow detection.
        return Long.parseLong(new String(bytes, StandardCharsets.US_ASCII));
    }

    public static byte[] fromLong(long value) {
        return Long.toString(value).getBytes(StandardCharsets.US_ASCII);
    }

    /** ASCII-uppercases into a String; used only for command and option names. */
    public static String asciiUpper(byte[] bytes) {
        StringBuilder sb = new StringBuilder(bytes.length);
        for (byte b : bytes) {
            char c = (char) (b & 0xFF);
            sb.append(c >= 'a' && c <= 'z' ? (char) (c - 32) : c);
        }
        return sb.toString();
    }
}
