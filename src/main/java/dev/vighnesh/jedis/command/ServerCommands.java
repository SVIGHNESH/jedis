package dev.vighnesh.jedis.command;

/** FLUSHALL and DBSIZE; DBSIZE also makes redis-benchmark output more informative. */
public final class ServerCommands {
    private ServerCommands() {
    }

    public static void register(CommandRegistry registry) {
        // Accepts and ignores ASYNC/SYNC; flushing a HashMap is instant anyway.
        registry.register("FLUSHALL", -1, (args, out, ctx) -> {
            ctx.store().flushAll();
            out.simpleString("OK");
        });

        registry.register("DBSIZE", 1, (args, out, ctx) -> out.integer(ctx.store().size()));
    }
}
