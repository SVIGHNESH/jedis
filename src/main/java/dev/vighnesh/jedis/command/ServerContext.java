package dev.vighnesh.jedis.command;

import dev.vighnesh.jedis.store.Store;
import dev.vighnesh.jedis.util.Clock;

/** Shared server state handed to every command handler. */
public final class ServerContext {
    private final Store store;
    private final Clock clock;

    public ServerContext(Store store, Clock clock) {
        this.store = store;
        this.clock = clock;
    }

    public Store store() {
        return store;
    }

    public Clock clock() {
        return clock;
    }
}
