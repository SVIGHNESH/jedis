package dev.vighnesh.jedis.command;

import dev.vighnesh.jedis.protocol.RespWriter;

import java.util.List;

/**
 * A single command implementation. Args include the command name at index 0;
 * arity has already been validated by the registry. Replies go through the writer.
 */
@FunctionalInterface
public interface CommandHandler {
    void execute(List<byte[]> args, RespWriter out, ServerContext ctx);
}
