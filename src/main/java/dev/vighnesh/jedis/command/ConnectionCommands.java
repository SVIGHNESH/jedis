package dev.vighnesh.jedis.command;

/** PING, ECHO, and the COMMAND stub that lets redis-cli connect cleanly. */
public final class ConnectionCommands {
    private ConnectionCommands() {
    }

    public static void register(CommandRegistry registry) {
        registry.register("PING", -1, (args, out, ctx) -> {
            if (args.size() == 1) {
                out.simpleString("PONG");
            } else if (args.size() == 2) {
                out.bulk(args.get(1));
            } else {
                out.error("ERR wrong number of arguments for 'ping' command");
            }
        });

        registry.register("ECHO", 2, (args, out, ctx) -> out.bulk(args.get(1)));

        // redis-cli 7.x sends COMMAND DOCS on connect; an empty array satisfies it.
        registry.register("COMMAND", -1, (args, out, ctx) -> out.emptyArray());
    }
}
