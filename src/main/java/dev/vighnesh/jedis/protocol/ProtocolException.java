package dev.vighnesh.jedis.protocol;

/**
 * Malformed RESP input. The server replies with the message as an error
 * and closes the connection, matching Redis's handling of protocol errors.
 */
public final class ProtocolException extends RuntimeException {
    public ProtocolException(String message) {
        super(message);
    }
}
