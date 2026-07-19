package dev.vighnesh.jedis.server;

import dev.vighnesh.jedis.protocol.RespParser;
import dev.vighnesh.jedis.protocol.RespWriter;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.SelectionKey;
import java.nio.channels.SocketChannel;
import java.util.ArrayDeque;

/**
 * Per-client state: the socket, its pending output, and OP_WRITE interest management.
 * Replies are queued with {@link #write} and pushed to the socket by {@link #flush};
 * a short write leaves the remainder queued and subscribes OP_WRITE until drained.
 */
public final class Connection {
    private final SocketChannel channel;
    private final SelectionKey key;
    private final ArrayDeque<ByteBuffer> output = new ArrayDeque<>();
    private final RespParser parser = new RespParser();
    private final RespWriter writer = new RespWriter();
    private boolean closeAfterFlush;
    private boolean closed;

    Connection(SocketChannel channel, SelectionKey key) {
        this.channel = channel;
        this.key = key;
    }

    /** This connection's RESP parse state; survives commands split across reads. */
    public RespParser parser() {
        return parser;
    }

    /** This connection's reply encoder; drained into the output queue once per read event. */
    public RespWriter writer() {
        return writer;
    }

    /** Queues bytes for sending. The array is not copied; callers must not mutate it afterwards. */
    public void write(byte[] bytes) {
        output.add(ByteBuffer.wrap(bytes));
    }

    /** Flushes as much queued output as the socket accepts, adjusting OP_WRITE interest. */
    public void flush() throws IOException {
        if (closed) {
            return;
        }
        while (!output.isEmpty()) {
            ByteBuffer head = output.peek();
            channel.write(head);
            if (head.hasRemaining()) {
                break;
            }
            output.poll();
        }
        if (output.isEmpty()) {
            key.interestOps(key.interestOps() & ~SelectionKey.OP_WRITE);
            if (closeAfterFlush) {
                close();
            }
        } else {
            key.interestOps(key.interestOps() | SelectionKey.OP_WRITE);
        }
    }

    /** Closes once all currently queued output has been written. */
    public void closeAfterFlush() {
        closeAfterFlush = true;
    }

    public void close() {
        if (closed) {
            return;
        }
        closed = true;
        key.cancel();
        try {
            channel.close();
        } catch (IOException ignored) {
            // Nothing sensible to do with a failed close.
        }
    }

    public boolean isClosed() {
        return closed;
    }
}
