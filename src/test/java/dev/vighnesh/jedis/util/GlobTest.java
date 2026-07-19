package dev.vighnesh.jedis.util;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class GlobTest {
    private static boolean match(String pattern, String s) {
        return Glob.matches(pattern.getBytes(StandardCharsets.US_ASCII),
                s.getBytes(StandardCharsets.US_ASCII));
    }

    @Test
    void literals() {
        assertTrue(match("foo", "foo"));
        assertFalse(match("foo", "bar"));
        assertFalse(match("foo", "fooo"));
    }

    @Test
    void star() {
        assertTrue(match("*", ""));
        assertTrue(match("*", "anything"));
        assertTrue(match("user:*", "user:42"));
        assertFalse(match("user:*", "session:42"));
        assertTrue(match("*:42", "user:42"));
        assertTrue(match("a*b*c", "aXXbYYc"));
        assertFalse(match("a*b*c", "aXXbYY"));
        assertTrue(match("a**b", "ab"));
    }

    @Test
    void questionMark() {
        assertTrue(match("h?llo", "hello"));
        assertTrue(match("h?llo", "hallo"));
        assertFalse(match("h?llo", "hllo"));
    }

    @Test
    void characterClasses() {
        assertTrue(match("h[ae]llo", "hello"));
        assertTrue(match("h[ae]llo", "hallo"));
        assertFalse(match("h[ae]llo", "hillo"));
        assertTrue(match("k[0-9]", "k5"));
        assertFalse(match("k[0-9]", "kx"));
        assertTrue(match("h[^e]llo", "hallo"));
        assertFalse(match("h[^e]llo", "hello"));
    }

    @Test
    void escapes() {
        assertTrue(match("a\\*b", "a*b"));
        assertFalse(match("a\\*b", "aXb"));
        assertTrue(match("a\\?b", "a?b"));
    }

    @Test
    void backtracking() {
        assertTrue(match("*needle*", "haystack needle haystack"));
        assertTrue(match("*a*a*a*", "aaa"));
        assertFalse(match("*a*a*a*a*", "aaa"));
    }
}
