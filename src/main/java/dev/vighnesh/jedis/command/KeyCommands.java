package dev.vighnesh.jedis.command;

import dev.vighnesh.jedis.protocol.RespWriter;
import dev.vighnesh.jedis.store.BytesKey;
import dev.vighnesh.jedis.store.RObject;
import dev.vighnesh.jedis.store.Store;
import dev.vighnesh.jedis.util.Bytes;

import java.util.List;

/** DEL, EXISTS, TYPE, EXPIRE/PEXPIRE/TTL/PTTL/PERSIST, KEYS, OBJECT stub. */
public final class KeyCommands {
    private KeyCommands() {
    }

    public static void register(CommandRegistry registry) {
        registry.register("DEL", -2, (args, out, ctx) -> {
            int deleted = 0;
            for (int i = 1; i < args.size(); i++) {
                if (ctx.store().del(BytesKey.of(args.get(i)))) {
                    deleted++;
                }
            }
            out.integer(deleted);
        });

        registry.register("EXISTS", -2, (args, out, ctx) -> {
            int count = 0;
            for (int i = 1; i < args.size(); i++) {
                if (ctx.store().exists(BytesKey.of(args.get(i)))) {
                    count++;
                }
            }
            out.integer(count);
        });

        registry.register("TYPE", 2, (args, out, ctx) -> {
            RObject value = ctx.store().get(BytesKey.of(args.get(1)));
            out.simpleString(value == null ? "none" : value.typeName());
        });

        registry.register("EXPIRE", 3, (args, out, ctx) ->
                expire(args, out, ctx, 1000L, "expire"));
        registry.register("PEXPIRE", 3, (args, out, ctx) ->
                expire(args, out, ctx, 1L, "pexpire"));

        registry.register("TTL", 2, (args, out, ctx) -> {
            long pttl = ctx.store().pttl(BytesKey.of(args.get(1)));
            // Same second-rounding as Redis's ttlGenericCommand.
            out.integer(pttl < 0 ? pttl : (pttl + 500) / 1000);
        });

        registry.register("PTTL", 2, (args, out, ctx) ->
                out.integer(ctx.store().pttl(BytesKey.of(args.get(1)))));

        registry.register("PERSIST", 2, (args, out, ctx) ->
                out.integer(ctx.store().persist(BytesKey.of(args.get(1))) ? 1 : 0));

        registry.register("KEYS", 2, (args, out, ctx) -> {
            List<byte[]> matches = ctx.store().keys(args.get(1));
            out.arrayHeader(matches.size());
            for (byte[] key : matches) {
                out.bulk(key);
            }
        });

        // Minimal OBJECT so inspection tooling doesn't choke; only ENCODING is meaningful.
        registry.register("OBJECT", -2, (args, out, ctx) -> {
            String sub = Bytes.asciiUpper(args.get(1));
            if ("ENCODING".equals(sub) && args.size() == 3) {
                RObject value = ctx.store().get(BytesKey.of(args.get(2)));
                if (value == null) {
                    out.error("ERR no such key");
                } else {
                    out.bulk("raw");
                }
            } else {
                out.error("ERR Unknown subcommand or wrong number of arguments for '"
                        + sub.toLowerCase(java.util.Locale.ROOT) + "'. Try OBJECT HELP.");
            }
        });
    }

    private static void expire(List<byte[]> args, RespWriter out, ServerContext ctx,
                               long unitMillis, String commandName) {
        Store store = ctx.store();
        BytesKey key = BytesKey.of(args.get(1));
        long amount;
        try {
            amount = Bytes.parseLong(args.get(2));
        } catch (NumberFormatException e) {
            throw new CommandException("ERR value is not an integer or out of range");
        }
        long atMillis;
        try {
            atMillis = Math.addExact(ctx.clock().millis(), Math.multiplyExact(amount, unitMillis));
        } catch (ArithmeticException e) {
            throw new CommandException("ERR invalid expire time in '" + commandName + "' command");
        }
        out.integer(store.setExpire(key, atMillis) ? 1 : 0);
    }
}
