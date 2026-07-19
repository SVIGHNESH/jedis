package dev.vighnesh.jedis.server;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.ByteBuffer;
import java.nio.channels.SelectionKey;
import java.nio.channels.Selector;
import java.nio.channels.ServerSocketChannel;
import java.nio.channels.SocketChannel;
import java.util.Iterator;

/**
 * Single-threaded NIO event loop, mirroring Redis's architecture:
 * one Selector handles accept/read/write for every client, and a periodic
 * serverCron hook runs housekeeping (active expiry) between select rounds.
 */
public final class EventLoop {
    private static final int SELECT_TIMEOUT_MS = 100;
    private static final int CRON_INTERVAL_MS = 100;
    private static final int SCRATCH_SIZE = 64 * 1024;

    private final int requestedPort;
    private final DataHandler handler;
    private final Runnable serverCron;
    private final ByteBuffer scratch = ByteBuffer.allocate(SCRATCH_SIZE);

    private volatile boolean running;
    private Selector selector;
    private ServerSocketChannel serverChannel;
    private int actualPort = -1;

    public EventLoop(int port, DataHandler handler, Runnable serverCron) {
        this.requestedPort = port;
        this.handler = handler;
        this.serverCron = serverCron;
    }

    /** Binds the listen socket. Separate from {@link #run()} so tests can bind port 0 and read the real port first. */
    public void bind() throws IOException {
        selector = Selector.open();
        serverChannel = ServerSocketChannel.open();
        serverChannel.configureBlocking(false);
        serverChannel.bind(new InetSocketAddress(requestedPort));
        serverChannel.register(selector, SelectionKey.OP_ACCEPT);
        actualPort = ((InetSocketAddress) serverChannel.getLocalAddress()).getPort();
    }

    /** The port actually bound; meaningful after {@link #bind()}, needed when binding port 0. */
    public int port() {
        return actualPort;
    }

    /** Runs the loop on the calling thread until {@link #stop()}. */
    public void run() throws IOException {
        if (selector == null) {
            bind();
        }
        running = true;
        long lastCronMillis = 0;
        while (running) {
            selector.select(SELECT_TIMEOUT_MS);
            Iterator<SelectionKey> it = selector.selectedKeys().iterator();
            while (it.hasNext()) {
                SelectionKey key = it.next();
                it.remove();
                if (!key.isValid()) {
                    continue;
                }
                if (key.isAcceptable()) {
                    accept();
                } else {
                    handleClient(key);
                }
            }
            long now = System.nanoTime() / 1_000_000;
            if (now - lastCronMillis >= CRON_INTERVAL_MS) {
                lastCronMillis = now;
                serverCron.run();
            }
        }
        closeAll();
    }

    public void stop() {
        running = false;
        if (selector != null) {
            selector.wakeup();
        }
    }

    private void accept() {
        try {
            SocketChannel client = serverChannel.accept();
            if (client == null) {
                return;
            }
            client.configureBlocking(false);
            client.setOption(java.net.StandardSocketOptions.TCP_NODELAY, true);
            SelectionKey clientKey = client.register(selector, SelectionKey.OP_READ);
            clientKey.attach(new Connection(client, clientKey));
        } catch (IOException ignored) {
            // A failed accept affects no existing client; keep the loop alive.
        }
    }

    /** Errors here are scoped to one client: close its connection, never kill the loop. */
    private void handleClient(SelectionKey key) {
        Connection conn = (Connection) key.attachment();
        try {
            if (key.isReadable()) {
                read(key, conn);
            }
            if (key.isValid() && key.isWritable()) {
                conn.flush();
            }
        } catch (IOException | RuntimeException e) {
            conn.close();
        }
    }

    private void read(SelectionKey key, Connection conn) throws IOException {
        SocketChannel channel = (SocketChannel) key.channel();
        scratch.clear();
        int n = channel.read(scratch);
        if (n == -1) {
            conn.close();
            return;
        }
        if (n == 0) {
            return;
        }
        byte[] data = new byte[n];
        scratch.flip();
        scratch.get(data);
        handler.onData(conn, data, n);
        conn.flush();
    }

    private void closeAll() throws IOException {
        for (SelectionKey key : selector.keys()) {
            if (key.attachment() instanceof Connection conn) {
                conn.close();
            }
        }
        serverChannel.close();
        selector.close();
    }
}
