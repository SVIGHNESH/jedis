package dev.vighnesh.jedis.command;

/**
 * A command-level error whose message is sent verbatim as a RESP error reply
 * (e.g. "ERR value is not an integer or out of range", "WRONGTYPE ...").
 * Unlike ProtocolException, the connection stays open.
 */
public final class CommandException extends RuntimeException {
    public CommandException(String message) {
        super(message);
    }
}
