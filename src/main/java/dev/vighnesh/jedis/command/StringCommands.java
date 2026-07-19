package dev.vighnesh.jedis.command;

import dev.vighnesh.jedis.protocol.RespWriter;
import dev.vighnesh.jedis.store.BytesKey;
import dev.vighnesh.jedis.store.RObject;
import dev.vighnesh.jedis.store.RObject.StringValue;
import dev.vighnesh.jedis.util.Bytes;

import java.util.List;

/** SET (with EX/PX/NX/XX), GET, INCR/DECR/INCRBY/DECRBY. */
public final class StringCommands {
    static final String WRONGTYPE =
            "WRONGTYPE Operation against a key holding the wrong kind of value";
    private static final String NOT_INTEGER = "ERR value is not an integer or out of range";

    private StringCommands() {
    }

    public static void register(CommandRegistry registry) {
        registry.register("SET", -3, StringCommands::set);
        registry.register("GET", 2, StringCommands::get);
        registry.register("INCR", 2, (args, out, ctx) -> incr(args.get(1), 1, out, ctx));
        registry.register("DECR", 2, (args, out, ctx) -> incr(args.get(1), -1, out, ctx));
        registry.register("INCRBY", 3, (args, out, ctx) ->
                incr(args.get(1), parseLongArg(args.get(2)), out, ctx));
        registry.register("DECRBY", 3, (args, out, ctx) ->
                incr(args.get(1), negate(parseLongArg(args.get(2))), out, ctx));
    }

    private static void set(List<byte[]> args, RespWriter out, ServerContext ctx) {
        BytesKey key = BytesKey.of(args.get(1));
        byte[] value = args.get(2);
        Long expireAt = null;
        boolean nx = false;
        boolean xx = false;
        for (int i = 3; i < args.size(); i++) {
            String option = Bytes.asciiUpper(args.get(i));
            switch (option) {
                case "EX", "PX" -> {
                    boolean seconds = option.equals("EX");
                    if (expireAt != null || i + 1 == args.size()) {
                        throw new CommandException("ERR syntax error");
                    }
                    long amount = parseLongArg(args.get(++i));
                    if (amount <= 0) {
                        throw new CommandException("ERR invalid expire time in 'set' command");
                    }
                    try {
                        long millis = seconds ? Math.multiplyExact(amount, 1000L) : amount;
                        expireAt = Math.addExact(ctx.clock().millis(), millis);
                    } catch (ArithmeticException e) {
                        throw new CommandException("ERR invalid expire time in 'set' command");
                    }
                }
                case "NX" -> {
                    if (xx) {
                        throw new CommandException("ERR syntax error");
                    }
                    nx = true;
                }
                case "XX" -> {
                    if (nx) {
                        throw new CommandException("ERR syntax error");
                    }
                    xx = true;
                }
                default -> throw new CommandException("ERR syntax error");
            }
        }
        boolean exists = ctx.store().exists(key);
        if ((nx && exists) || (xx && !exists)) {
            out.nullBulk();
            return;
        }
        ctx.store().put(key, new StringValue(value));
        if (expireAt != null) {
            ctx.store().setExpire(key, expireAt);
        }
        out.simpleString("OK");
    }

    private static void get(List<byte[]> args, RespWriter out, ServerContext ctx) {
        RObject value = ctx.store().get(BytesKey.of(args.get(1)));
        switch (value) {
            case null -> out.nullBulk();
            case StringValue s -> out.bulk(s.bytes());
            default -> throw new CommandException(WRONGTYPE);
        }
    }

    /** INCR family: parse current value (missing key counts as 0), add, store keeping the TTL. */
    private static void incr(byte[] keyBytes, long delta, RespWriter out, ServerContext ctx) {
        BytesKey key = BytesKey.of(keyBytes);
        RObject current = ctx.store().get(key);
        long value = switch (current) {
            case null -> 0;
            case StringValue s -> parseLongArg(s.bytes());
        };
        long next;
        try {
            next = Math.addExact(value, delta);
        } catch (ArithmeticException e) {
            throw new CommandException("ERR increment or decrement would overflow");
        }
        ctx.store().putKeepTtl(key, new StringValue(Bytes.fromLong(next)));
        out.integer(next);
    }

    private static long parseLongArg(byte[] bytes) {
        try {
            return Bytes.parseLong(bytes);
        } catch (NumberFormatException e) {
            throw new CommandException(NOT_INTEGER);
        }
    }

    private static long negate(long v) {
        if (v == Long.MIN_VALUE) {
            throw new CommandException("ERR decrement would overflow");
        }
        return -v;
    }
}
