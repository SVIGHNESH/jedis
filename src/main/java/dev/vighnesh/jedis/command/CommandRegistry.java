package dev.vighnesh.jedis.command;

import dev.vighnesh.jedis.protocol.RespWriter;
import dev.vighnesh.jedis.util.Bytes;

import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Name-to-handler dispatch table with Redis-style arity checking:
 * positive arity means exactly that many args (command name included),
 * negative means at least that many (SET is -3).
 */
public final class CommandRegistry {
    private record Entry(String name, int arity, CommandHandler handler) {
    }

    private final Map<String, Entry> commands = new HashMap<>();

    public void register(String name, int arity, CommandHandler handler) {
        commands.put(name.toUpperCase(Locale.ROOT), new Entry(name.toLowerCase(Locale.ROOT), arity, handler));
    }

    public void dispatch(List<byte[]> args, RespWriter out, ServerContext ctx) {
        if (args.isEmpty()) {
            return;
        }
        String name = Bytes.asciiUpper(args.get(0));
        Entry entry = commands.get(name);
        if (entry == null) {
            out.error(unknownCommand(args));
            return;
        }
        int arity = entry.arity();
        boolean arityOk = arity >= 0 ? args.size() == arity : args.size() >= -arity;
        if (!arityOk) {
            out.error("ERR wrong number of arguments for '" + entry.name() + "' command");
            return;
        }
        try {
            entry.handler().execute(args, out, ctx);
        } catch (CommandException e) {
            out.error(e.getMessage());
        }
    }

    /** Redis's exact unknown-command shape: echoes the name and the first args back. */
    private static String unknownCommand(List<byte[]> args) {
        StringBuilder msg = new StringBuilder("ERR unknown command '")
                .append(ascii(args.get(0)))
                .append("', with args beginning with: ");
        for (int i = 1; i < Math.min(args.size(), 20); i++) {
            msg.append('\'').append(ascii(args.get(i))).append("', ");
        }
        return msg.toString();
    }

    private static String ascii(byte[] bytes) {
        StringBuilder sb = new StringBuilder(bytes.length);
        for (byte b : bytes) {
            char c = (char) (b & 0xFF);
            sb.append(c >= 32 && c < 127 ? c : '?');
        }
        return sb.toString();
    }
}
