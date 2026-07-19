package dev.vighnesh.jedis;

import dev.vighnesh.jedis.command.CommandRegistry;
import dev.vighnesh.jedis.command.ConnectionCommands;
import dev.vighnesh.jedis.command.ServerContext;
import dev.vighnesh.jedis.protocol.ProtocolException;
import dev.vighnesh.jedis.server.Connection;
import dev.vighnesh.jedis.server.EventLoop;

import java.io.IOException;
import java.util.List;

/**
 * Wires the event loop, RESP protocol, and command registry into a runnable server.
 */
public final class JedisServer {
    private final EventLoop loop;

    public JedisServer(int port) {
        CommandRegistry registry = new CommandRegistry();
        ConnectionCommands.register(registry);
        ServerContext ctx = new ServerContext();
        this.loop = new EventLoop(port, (conn, data, len) -> onData(registry, ctx, conn, data, len), () -> { });
    }

    /**
     * Feeds incoming bytes to the connection's parser, dispatches every complete
     * command it yields (pipelining), and queues the accumulated replies as one write.
     * A protocol error gets an error reply and closes the connection, like Redis.
     */
    private static void onData(CommandRegistry registry, ServerContext ctx, Connection conn, byte[] data, int len) {
        try {
            conn.parser().feed(data, len);
            List<byte[]> command;
            while ((command = conn.parser().poll()) != null) {
                registry.dispatch(command, conn.writer(), ctx);
            }
        } catch (ProtocolException e) {
            conn.writer().error("ERR " + e.getMessage());
            conn.closeAfterFlush();
        } finally {
            if (!conn.writer().isEmpty()) {
                conn.write(conn.writer().take());
            }
        }
    }

    public void bind() throws IOException {
        loop.bind();
    }

    public int port() {
        return loop.port();
    }

    /** Blocks running the event loop until {@link #stop()}. */
    public void run() throws IOException {
        loop.run();
    }

    public void stop() {
        loop.stop();
    }
}
