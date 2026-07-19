package dev.vighnesh.jedis.util;

/**
 * Redis-style glob matching over raw bytes: {@code *}, {@code ?},
 * {@code [abc]}, {@code [a-z]}, {@code [^abc]}, and backslash escapes.
 * Ported from Redis's stringmatchlen, iterative backtracking on {@code *}.
 */
public final class Glob {
    private Glob() {
    }

    public static boolean matches(byte[] pattern, byte[] string) {
        int p = 0;
        int s = 0;
        int starP = -1;
        int starS = -1;
        while (s < string.length) {
            boolean matched = false;
            if (p < pattern.length) {
                byte pc = pattern[p];
                if (pc == '*') {
                    // Record backtrack point; try matching zero characters first.
                    starP = p++;
                    starS = s;
                    continue;
                } else if (pc == '?') {
                    matched = true;
                } else if (pc == '[') {
                    int end = findClassEnd(pattern, p);
                    if (end != -1) {
                        matched = matchClass(pattern, p + 1, end, string[s]);
                        p = end; // land on ']'; incremented below on match
                    } else {
                        matched = pc == string[s]; // unterminated class: literal '['
                    }
                } else {
                    if (pc == '\\' && p + 1 < pattern.length) {
                        pc = pattern[++p];
                    }
                    matched = pc == string[s];
                }
            }
            if (matched) {
                p++;
                s++;
            } else if (starP != -1) {
                // Backtrack: let the last * absorb one more character.
                p = starP + 1;
                s = ++starS;
            } else {
                return false;
            }
        }
        while (p < pattern.length && pattern[p] == '*') {
            p++;
        }
        return p == pattern.length;
    }

    /** Index of the closing ']', or -1 if the class is empty or unterminated. */
    private static int findClassEnd(byte[] pattern, int open) {
        for (int i = open + 1; i < pattern.length; i++) {
            if (pattern[i] == '\\') {
                i++;
            } else if (pattern[i] == ']') {
                return i > open + 1 ? i : -1;
            }
        }
        return -1;
    }

    private static boolean matchClass(byte[] pattern, int from, int end, byte c) {
        boolean negate = false;
        int i = from;
        if (i < end && pattern[i] == '^') {
            negate = true;
            i++;
        }
        boolean found = false;
        while (i < end) {
            byte pc = pattern[i];
            if (pc == '\\' && i + 1 < end) {
                pc = pattern[++i];
                if (pc == c) {
                    found = true;
                }
            } else if (i + 2 < end && pattern[i + 1] == '-') {
                byte lo = pc;
                byte hi = pattern[i + 2];
                if (lo > hi) {
                    byte tmp = lo;
                    lo = hi;
                    hi = tmp;
                }
                if (c >= lo && c <= hi) {
                    found = true;
                }
                i += 2;
            } else if (pc == c) {
                found = true;
            }
            i++;
        }
        return negate != found;
    }
}
