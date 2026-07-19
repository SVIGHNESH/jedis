package dev.vighnesh.jedis.protocol;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RespWriterTest {
    private static String taken(RespWriter writer) {
        return new String(writer.take(), StandardCharsets.US_ASCII);
    }

    @Test
    void encodesEachReplyType() {
        RespWriter writer = new RespWriter();
        writer.simpleString("OK");
        assertEquals("+OK\r\n", taken(writer));
        writer.error("ERR boom");
        assertEquals("-ERR boom\r\n", taken(writer));
        writer.integer(-42);
        assertEquals(":-42\r\n", taken(writer));
        writer.bulk("hello");
        assertEquals("$5\r\nhello\r\n", taken(writer));
        writer.nullBulk();
        assertEquals("$-1\r\n", taken(writer));
        writer.emptyArray();
        assertEquals("*0\r\n", taken(writer));
    }

    @Test
    void binaryBulkRoundTripsExactBytes() {
        RespWriter writer = new RespWriter();
        byte[] payload = {0, 1, (byte) 0xFF, '\r', '\n'};
        writer.bulk(payload);
        byte[] header = "$5\r\n".getBytes(StandardCharsets.US_ASCII);
        byte[] expected = new byte[header.length + payload.length + 2];
        System.arraycopy(header, 0, expected, 0, header.length);
        System.arraycopy(payload, 0, expected, header.length, payload.length);
        expected[expected.length - 2] = '\r';
        expected[expected.length - 1] = '\n';
        assertArrayEquals(expected, writer.take());
    }

    @Test
    void accumulatesUntilTaken() {
        RespWriter writer = new RespWriter();
        assertTrue(writer.isEmpty());
        writer.simpleString("PONG");
        writer.integer(1);
        assertEquals("+PONG\r\n:1\r\n", taken(writer));
        assertTrue(writer.isEmpty());
    }
}
