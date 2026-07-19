package dev.vighnesh.jedis.protocol;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;

/**
 * Encodes RESP2 replies into an internal growable buffer. One writer lives per
 * connection: handlers append replies for each dispatched command, and the
 * server drains the accumulated bytes with {@link #take()} once per read event,
 * so pipelined commands produce a single socket write.
 */
public final class RespWriter {
    private final ByteArrayOutputStream out = new ByteArrayOutputStream(256);

    public void simpleString(String s) {
        out.write('+');
        ascii(s);
        crlf();
    }

    public void error(String message) {
        out.write('-');
        ascii(message);
        crlf();
    }

    public void integer(long value) {
        out.write(':');
        ascii(Long.toString(value));
        crlf();
    }

    public void bulk(byte[] payload) {
        out.write('$');
        ascii(Integer.toString(payload.length));
        crlf();
        out.write(payload, 0, payload.length);
        crlf();
    }

    public void bulk(String s) {
        bulk(s.getBytes(StandardCharsets.UTF_8));
    }

    public void nullBulk() {
        ascii("$-1");
        crlf();
    }

    public void arrayHeader(int count) {
        out.write('*');
        ascii(Integer.toString(count));
        crlf();
    }

    public void emptyArray() {
        arrayHeader(0);
    }

    /** Returns everything written since the last take and resets the buffer. */
    public byte[] take() {
        byte[] bytes = out.toByteArray();
        out.reset();
        return bytes;
    }

    public boolean isEmpty() {
        return out.size() == 0;
    }

    private void ascii(String s) {
        for (int i = 0; i < s.length(); i++) {
            out.write(s.charAt(i));
        }
    }

    private void crlf() {
        out.write('\r');
        out.write('\n');
    }
}
