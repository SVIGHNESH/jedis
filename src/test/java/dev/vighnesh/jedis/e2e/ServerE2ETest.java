package dev.vighnesh.jedis.e2e;

import dev.vighnesh.jedis.JedisServer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * End-to-end tests over real TCP sockets against an in-process server,
 * exercising exactly what redis-cli would: RESP arrays, pipelining,
 * partial sends, and large values that force partial writes.
 */
class ServerE2ETest {
    private static JedisServer server;
    private static Thread serverThread;
    private static int port;

    @BeforeAll
    static void startServer() throws IOException {
        server = new JedisServer(0);
        server.bind();
        port = server.port();
        serverThread = new Thread(() -> {
            try {
                server.run();
            } catch (IOException e) {
                throw new RuntimeException(e);
            }
        }, "jedis-e2e-server");
        serverThread.start();
    }

    @AfterAll
    static void stopServer() throws InterruptedException {
        server.stop();
        serverThread.join(5000);
    }

    private static Socket connect() throws IOException {
        Socket socket = new Socket("localhost", port);
        socket.setSoTimeout(5000);
        return socket;
    }

    private static byte[] respCommand(String... args) {
        StringBuilder sb = new StringBuilder("*").append(args.length).append("\r\n");
        for (String arg : args) {
            sb.append('$').append(arg.getBytes(StandardCharsets.UTF_8).length).append("\r\n")
                    .append(arg).append("\r\n");
        }
        return sb.toString().getBytes(StandardCharsets.UTF_8);
    }

    /** Reads one CRLF-terminated line (without the CRLF). */
    private static String readLine(InputStream in) throws IOException {
        StringBuilder sb = new StringBuilder();
        int b;
        while ((b = in.read()) != -1) {
            if (b == '\r') {
                assertEquals('\n', in.read());
                return sb.toString();
            }
            sb.append((char) b);
        }
        throw new IOException("connection closed mid-line: " + sb);
    }

    private static byte[] readExactly(InputStream in, int n) throws IOException {
        byte[] buf = new byte[n];
        int off = 0;
        while (off < n) {
            int r = in.read(buf, off, n - off);
            if (r == -1) {
                throw new IOException("connection closed early");
            }
            off += r;
        }
        return buf;
    }

    @Test
    void pingPong() throws IOException {
        try (Socket socket = connect()) {
            socket.getOutputStream().write(respCommand("PING"));
            assertEquals("+PONG", readLine(socket.getInputStream()));
        }
    }

    @Test
    void setGetRoundTrip() throws IOException {
        try (Socket socket = connect()) {
            OutputStream out = socket.getOutputStream();
            InputStream in = socket.getInputStream();
            out.write(respCommand("SET", "e2e:key", "hello"));
            assertEquals("+OK", readLine(in));
            out.write(respCommand("GET", "e2e:key"));
            assertEquals("$5", readLine(in));
            assertEquals("hello", readLine(in));
        }
    }

    @Test
    void hundredPipelinedSetsInOneWrite() throws IOException {
        try (Socket socket = connect()) {
            OutputStream out = socket.getOutputStream();
            java.io.ByteArrayOutputStream batch = new java.io.ByteArrayOutputStream();
            for (int i = 0; i < 100; i++) {
                batch.write(respCommand("SET", "pipe:" + i, "v" + i));
            }
            out.write(batch.toByteArray());
            out.flush();
            InputStream in = socket.getInputStream();
            for (int i = 0; i < 100; i++) {
                assertEquals("+OK", readLine(in), "reply " + i);
            }
        }
    }

    @Test
    void partialSendAcrossPacketsStillOneReply() throws IOException, InterruptedException {
        try (Socket socket = connect()) {
            socket.setTcpNoDelay(true);
            OutputStream out = socket.getOutputStream();
            byte[] command = respCommand("SET", "partial:key", "partial-value");
            int half = command.length / 2;
            out.write(command, 0, half);
            out.flush();
            Thread.sleep(50);
            out.write(command, half, command.length - half);
            out.flush();
            assertEquals("+OK", readLine(socket.getInputStream()));
        }
    }

    @Test
    void oneMegabyteValueExercisesPartialWrites() throws IOException {
        byte[] value = new byte[1024 * 1024];
        new Random(42).nextBytes(value); // random bytes include CRLFs; they must survive as-is
        try (Socket socket = connect()) {
            OutputStream out = socket.getOutputStream();
            InputStream in = socket.getInputStream();
            java.io.ByteArrayOutputStream cmd = new java.io.ByteArrayOutputStream();
            cmd.write(("*3\r\n$3\r\nSET\r\n$7\r\nbig:key\r\n$" + value.length + "\r\n")
                    .getBytes(StandardCharsets.US_ASCII));
            cmd.write(value);
            cmd.write('\r');
            cmd.write('\n');
            out.write(cmd.toByteArray());
            out.flush();
            assertEquals("+OK", readLine(in));

            out.write(respCommand("GET", "big:key"));
            out.flush();
            assertEquals("$" + value.length, readLine(in));
            byte[] echoed = readExactly(in, value.length);
            assertArrayEquals(value, echoed);
            assertEquals("", readLine(in), "trailing CRLF after bulk payload");
        }
    }

    @Test
    void inlineCommandOverSocket() throws IOException {
        try (Socket socket = connect()) {
            socket.getOutputStream().write("PING\r\n".getBytes(StandardCharsets.US_ASCII));
            assertEquals("+PONG", readLine(socket.getInputStream()));
        }
    }

    @Test
    void protocolErrorGetsReplyThenClose() throws IOException {
        try (Socket socket = connect()) {
            socket.getOutputStream().write("*abc\r\n".getBytes(StandardCharsets.US_ASCII));
            InputStream in = socket.getInputStream();
            String reply = readLine(in);
            assertTrue(reply.startsWith("-ERR Protocol error"), reply);
            assertEquals(-1, in.read(), "server should close after protocol error");
        }
    }

    @Test
    void expiryVisibleOverSocket() throws IOException, InterruptedException {
        try (Socket socket = connect()) {
            OutputStream out = socket.getOutputStream();
            InputStream in = socket.getInputStream();
            out.write(respCommand("SET", "ttl:key", "v", "PX", "100"));
            assertEquals("+OK", readLine(in));
            Thread.sleep(150);
            out.write(respCommand("GET", "ttl:key"));
            assertEquals("$-1", readLine(in));
        }
    }
}
