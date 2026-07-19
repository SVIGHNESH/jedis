package dev.vighnesh.jedis.protocol;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Incremental push-parser for RESP command arrays: {@code *N\r\n} followed by
 * N bulk strings {@code $len\r\n<len bytes>\r\n}. This is the only form
 * redis-cli and client libraries send commands in.
 *
 * <p>{@link #feed} appends raw socket bytes; {@link #poll} returns the next
 * complete command or null if the buffered bytes end mid-command. The parse
 * cursor only advances past a fully parsed command, so a command may arrive
 * split across any number of feeds at any byte boundary.
 *
 * <p>Payloads are returned as {@code byte[]} and are fully binary-safe.
 */
public final class RespParser {
    private static final int MAX_ARRAY_ELEMENTS = 1024 * 1024;
    private static final long MAX_BULK_LENGTH = 512L * 1024 * 1024;
    private static final int MAX_NUMBER_LINE = 32;
    private static final int MAX_INLINE = 64 * 1024;
    private static final int COMPACT_THRESHOLD = 64 * 1024;

    private byte[] buf = new byte[16 * 1024];
    private int len;
    private int pos;

    public void feed(byte[] data, int length) {
        if (len + length > buf.length) {
            compact();
            if (len + length > buf.length) {
                buf = Arrays.copyOf(buf, Math.max(buf.length * 2, len + length));
            }
        }
        System.arraycopy(data, 0, buf, len, length);
        len += length;
    }

    /**
     * Returns the next complete command (list of arguments, each a byte[]),
     * or null if more bytes are needed. Call repeatedly until null to drain
     * pipelined commands. Throws {@link ProtocolException} on malformed input.
     */
    public List<byte[]> poll() {
        int start = pos;
        List<byte[]> command = tryParseCommand();
        if (command == null) {
            pos = start;
            return null;
        }
        if (pos == len) {
            pos = 0;
            len = 0;
        } else if (pos > COMPACT_THRESHOLD) {
            compact();
        }
        return command;
    }

    private List<byte[]> tryParseCommand() {
        if (pos < len && buf[pos] != '*') {
            return tryParseInline();
        }
        long count = readNumberLine('*');
        if (count == INCOMPLETE) {
            return null;
        }
        if (count < 0 || count > MAX_ARRAY_ELEMENTS) {
            throw new ProtocolException("Protocol error: invalid multibulk length");
        }
        List<byte[]> args = new ArrayList<>((int) count);
        for (int i = 0; i < count; i++) {
            long bulkLen = readNumberLine('$');
            if (bulkLen == INCOMPLETE) {
                return null;
            }
            if (bulkLen < 0 || bulkLen > MAX_BULK_LENGTH) {
                throw new ProtocolException("Protocol error: invalid bulk length");
            }
            if (len - pos < bulkLen + 2) {
                return null;
            }
            args.add(Arrays.copyOfRange(buf, pos, pos + (int) bulkLen));
            pos += (int) bulkLen;
            if (buf[pos] != '\r' || buf[pos + 1] != '\n') {
                throw new ProtocolException("Protocol error: expected CRLF after bulk payload");
            }
            pos += 2;
        }
        return args;
    }

    /**
     * Inline commands: a bare line split on whitespace, the format telnet/nc
     * users type. Redis supports this alongside RESP arrays; no quote handling.
     */
    private List<byte[]> tryParseInline() {
        int newline = -1;
        for (int i = pos; i < len; i++) {
            if (buf[i] == '\n') {
                newline = i;
                break;
            }
        }
        if (newline == -1) {
            if (len - pos > MAX_INLINE) {
                throw new ProtocolException("Protocol error: too big inline request");
            }
            return null;
        }
        int end = newline > pos && buf[newline - 1] == '\r' ? newline - 1 : newline;
        List<byte[]> args = new ArrayList<>();
        int i = pos;
        while (i < end) {
            while (i < end && (buf[i] == ' ' || buf[i] == '\t')) {
                i++;
            }
            int tokenStart = i;
            while (i < end && buf[i] != ' ' && buf[i] != '\t') {
                i++;
            }
            if (i > tokenStart) {
                args.add(Arrays.copyOfRange(buf, tokenStart, i));
            }
        }
        pos = newline + 1;
        return args; // empty on a blank line; the dispatcher ignores it
    }

    private static final long INCOMPLETE = Long.MIN_VALUE;

    /** Reads {@code <prefix><integer>\r\n} and returns the integer, or INCOMPLETE if the line isn't fully buffered. */
    private long readNumberLine(char prefix) {
        if (pos >= len) {
            return INCOMPLETE;
        }
        if (buf[pos] != prefix) {
            throw new ProtocolException(
                    "Protocol error: expected '" + prefix + "', got '" + printable(buf[pos]) + "'");
        }
        int cr = -1;
        int limit = Math.min(len, pos + MAX_NUMBER_LINE);
        for (int i = pos + 1; i < limit; i++) {
            if (buf[i] == '\r') {
                cr = i;
                break;
            }
        }
        if (cr == -1) {
            if (len - pos >= MAX_NUMBER_LINE) {
                throw new ProtocolException("Protocol error: too big count string");
            }
            return INCOMPLETE;
        }
        if (cr + 1 >= len) {
            return INCOMPLETE;
        }
        if (buf[cr + 1] != '\n') {
            throw new ProtocolException("Protocol error: expected LF after CR");
        }
        long value = parseInteger(pos + 1, cr);
        pos = cr + 2;
        return value;
    }

    private long parseInteger(int from, int to) {
        boolean negative = false;
        int i = from;
        if (i < to && buf[i] == '-') {
            negative = true;
            i++;
        }
        if (i == to) {
            throw new ProtocolException("Protocol error: invalid multibulk length");
        }
        long value = 0;
        for (; i < to; i++) {
            byte b = buf[i];
            if (b < '0' || b > '9') {
                throw new ProtocolException("Protocol error: invalid multibulk length");
            }
            value = value * 10 + (b - '0');
            if (value > MAX_BULK_LENGTH * 10) {
                throw new ProtocolException("Protocol error: invalid multibulk length");
            }
        }
        return negative ? -value : value;
    }

    private void compact() {
        System.arraycopy(buf, pos, buf, 0, len - pos);
        len -= pos;
        pos = 0;
    }

    private static String printable(byte b) {
        return (b >= 32 && b < 127) ? String.valueOf((char) b) : String.format("\\x%02x", b);
    }
}
