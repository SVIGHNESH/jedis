package dev.vighnesh.jedis.server;

/**
 * Callback invoked by the event loop when bytes arrive on a connection.
 * Implementations must not block; they run on the event-loop thread.
 */
@FunctionalInterface
public interface DataHandler {
    void onData(Connection connection, byte[] data, int length);
}
