package dev.vighnesh.jedis;

import java.io.IOException;

public final class Main {
    private static final int DEFAULT_PORT = 6380;

    public static void main(String[] args) throws IOException {
        int port = DEFAULT_PORT;
        for (int i = 0; i < args.length; i++) {
            if ("--port".equals(args[i]) && i + 1 < args.length) {
                port = Integer.parseInt(args[++i]);
            }
        }
        JedisServer server = new JedisServer(port);
        server.bind();
        System.out.println("jedis listening on port " + server.port());
        server.run();
    }
}
