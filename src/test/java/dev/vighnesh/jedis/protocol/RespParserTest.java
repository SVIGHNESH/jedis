package dev.vighnesh.jedis.protocol;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RespParserTest {
    private static final byte[] SET_FOO_BAR =
            "*3\r\n$3\r\nSET\r\n$3\r\nfoo\r\n$3\r\nbar\r\n".getBytes(StandardCharsets.US_ASCII);

    private static void feed(RespParser parser, byte[] bytes) {
        parser.feed(bytes, bytes.length);
    }

    private static void assertCommand(List<byte[]> command, String... expected) {
        assertNotNull(command);
        assertEquals(expected.length, command.size());
        for (int i = 0; i < expected.length; i++) {
            assertArrayEquals(expected[i].getBytes(StandardCharsets.US_ASCII), command.get(i));
        }
    }

    @Test
    void parsesCompleteCommand() {
        RespParser parser = new RespParser();
        feed(parser, SET_FOO_BAR);
        assertCommand(parser.poll(), "SET", "foo", "bar");
        assertNull(parser.poll());
    }

    @Test
    void oneByteAtATimeYieldsNothingUntilLastByte() {
        RespParser parser = new RespParser();
        for (int i = 0; i < SET_FOO_BAR.length - 1; i++) {
            parser.feed(new byte[] {SET_FOO_BAR[i]}, 1);
            assertNull(parser.poll(), "premature command at byte " + i);
        }
        parser.feed(new byte[] {SET_FOO_BAR[SET_FOO_BAR.length - 1]}, 1);
        assertCommand(parser.poll(), "SET", "foo", "bar");
    }

    @Test
    void splitAtEveryBoundaryStillParses() {
        for (int split = 1; split < SET_FOO_BAR.length; split++) {
            RespParser parser = new RespParser();
            parser.feed(SET_FOO_BAR, split);
            byte[] rest = new byte[SET_FOO_BAR.length - split];
            System.arraycopy(SET_FOO_BAR, split, rest, 0, rest.length);
            feed(parser, rest);
            assertCommand(parser.poll(), "SET", "foo", "bar");
            assertNull(parser.poll());
        }
    }

    @Test
    void twoPipelinedCommandsInOneFeed() {
        RespParser parser = new RespParser();
        byte[] two = ("*1\r\n$4\r\nPING\r\n" + "*2\r\n$4\r\nECHO\r\n$2\r\nhi\r\n")
                .getBytes(StandardCharsets.US_ASCII);
        feed(parser, two);
        assertCommand(parser.poll(), "PING");
        assertCommand(parser.poll(), "ECHO", "hi");
        assertNull(parser.poll());
    }

    @Test
    void commandSpanningThreeFeeds() {
        RespParser parser = new RespParser();
        feed(parser, "*2\r\n$4\r\nEC".getBytes(StandardCharsets.US_ASCII));
        assertNull(parser.poll());
        feed(parser, "HO\r\n$6\r\nwo".getBytes(StandardCharsets.US_ASCII));
        assertNull(parser.poll());
        feed(parser, "rld!\r\n".getBytes(StandardCharsets.US_ASCII));
        assertCommand(parser.poll(), "ECHO", "world!");
    }

    @Test
    void emptyBulkString() {
        RespParser parser = new RespParser();
        feed(parser, "*2\r\n$4\r\nECHO\r\n$0\r\n\r\n".getBytes(StandardCharsets.US_ASCII));
        List<byte[]> command = parser.poll();
        assertNotNull(command);
        assertEquals(2, command.size());
        assertEquals(0, command.get(1).length);
    }

    @Test
    void binaryPayloadContainingCrlf() {
        RespParser parser = new RespParser();
        byte[] payload = {'a', '\r', '\n', 0, (byte) 0xFF, 'b'};
        RespWriter writer = new RespWriter();
        writer.arrayHeader(2);
        writer.bulk("SET".getBytes(StandardCharsets.US_ASCII));
        writer.bulk(payload);
        feed(parser, writer.take());
        List<byte[]> command = parser.poll();
        assertNotNull(command);
        assertArrayEquals(payload, command.get(1));
    }

    @Test
    void emptyArrayIsACompleteEmptyCommand() {
        RespParser parser = new RespParser();
        feed(parser, "*0\r\n".getBytes(StandardCharsets.US_ASCII));
        List<byte[]> command = parser.poll();
        assertNotNull(command);
        assertTrue(command.isEmpty());
    }

    @Test
    void malformedInputThrows() {
        assertThrows(ProtocolException.class, () -> {
            RespParser parser = new RespParser();
            feed(parser, "*x\r\n".getBytes(StandardCharsets.US_ASCII));
            parser.poll();
        }, "non-numeric array count");

        assertThrows(ProtocolException.class, () -> {
            RespParser parser = new RespParser();
            feed(parser, "*1\r\n$-1\r\n".getBytes(StandardCharsets.US_ASCII));
            parser.poll();
        }, "negative bulk length");

        assertThrows(ProtocolException.class, () -> {
            RespParser parser = new RespParser();
            feed(parser, "*1\r\n$3\r\nfooXX".getBytes(StandardCharsets.US_ASCII));
            parser.poll();
        }, "missing CRLF after payload");

        assertThrows(ProtocolException.class, () -> {
            RespParser parser = new RespParser();
            feed(parser, "*1\r\n#3\r\nfoo\r\n".getBytes(StandardCharsets.US_ASCII));
            parser.poll();
        }, "wrong bulk prefix");
    }

    @Test
    void hugeCountRejected() {
        RespParser parser = new RespParser();
        feed(parser, "*99999999999999999999\r\n".getBytes(StandardCharsets.US_ASCII));
        assertThrows(ProtocolException.class, parser::poll);
    }

    @Test
    void inlineCommands() {
        RespParser parser = new RespParser();
        feed(parser, "PING\r\n".getBytes(StandardCharsets.US_ASCII));
        assertCommand(parser.poll(), "PING");

        feed(parser, "SET  foo   bar\n".getBytes(StandardCharsets.US_ASCII));
        assertCommand(parser.poll(), "SET", "foo", "bar");

        // Blank line: complete but empty; the dispatcher ignores it.
        feed(parser, "\r\n".getBytes(StandardCharsets.US_ASCII));
        List<byte[]> blank = parser.poll();
        assertNotNull(blank);
        assertTrue(blank.isEmpty());

        // No newline yet: incomplete.
        feed(parser, "GET fo".getBytes(StandardCharsets.US_ASCII));
        assertNull(parser.poll());
        feed(parser, "o\n".getBytes(StandardCharsets.US_ASCII));
        assertCommand(parser.poll(), "GET", "foo");
    }

    @Test
    void inlineThenRespArrayOnSameConnection() {
        RespParser parser = new RespParser();
        feed(parser, "PING\r\n*1\r\n$4\r\nPING\r\n".getBytes(StandardCharsets.US_ASCII));
        assertCommand(parser.poll(), "PING");
        assertCommand(parser.poll(), "PING");
        assertNull(parser.poll());
    }

    @Test
    void manyCommandsSurviveBufferRecycling() {
        RespParser parser = new RespParser();
        for (int i = 0; i < 10_000; i++) {
            feed(parser, SET_FOO_BAR);
            assertCommand(parser.poll(), "SET", "foo", "bar");
        }
    }
}
