package dev.vighnesh.jedis.command;

import dev.vighnesh.jedis.protocol.RespWriter;
import dev.vighnesh.jedis.store.Store;
import dev.vighnesh.jedis.util.FakeClock;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Dispatch-level tests: full command paths through the registry, no sockets. */
class CommandsTest {
    private FakeClock clock;
    private CommandRegistry registry;
    private ServerContext ctx;

    @BeforeEach
    void setUp() {
        clock = new FakeClock();
        Store store = new Store(clock);
        registry = new CommandRegistry();
        ConnectionCommands.register(registry);
        StringCommands.register(registry);
        KeyCommands.register(registry);
        ServerCommands.register(registry);
        ctx = new ServerContext(store, clock);
    }

    /** Runs one command line (args split on spaces) and returns the raw reply. */
    private String run(String commandLine) {
        List<byte[]> args = new ArrayList<>();
        for (String part : commandLine.split(" ")) {
            args.add(part.getBytes(StandardCharsets.US_ASCII));
        }
        RespWriter out = new RespWriter();
        registry.dispatch(args, out, ctx);
        return new String(out.take(), StandardCharsets.US_ASCII);
    }

    @Test
    void pingAndEcho() {
        assertEquals("+PONG\r\n", run("PING"));
        assertEquals("$2\r\nhi\r\n", run("ping hi"));
        assertEquals("$5\r\nworld\r\n", run("ECHO world"));
    }

    @Test
    void unknownCommandAndArity() {
        assertEquals("-ERR unknown command 'WAT', with args beginning with: \r\n", run("WAT"));
        assertEquals("-ERR unknown command 'WAT', with args beginning with: 'a', 'b', \r\n",
                run("WAT a b"));
        assertEquals("-ERR wrong number of arguments for 'get' command\r\n", run("GET"));
        assertEquals("-ERR wrong number of arguments for 'echo' command\r\n", run("ECHO a b"));
    }

    @Test
    void setGetDel() {
        assertEquals("+OK\r\n", run("SET k v"));
        assertEquals("$1\r\nv\r\n", run("GET k"));
        assertEquals(":1\r\n", run("DEL k"));
        assertEquals("$-1\r\n", run("GET k"));
        assertEquals(":0\r\n", run("DEL k"));
    }

    @Test
    void setNxXx() {
        assertEquals("+OK\r\n", run("SET k v NX"));
        assertEquals("$-1\r\n", run("SET k w NX"));
        assertEquals("$1\r\nv\r\n", run("GET k"));
        assertEquals("+OK\r\n", run("SET k w XX"));
        assertEquals("$-1\r\n", run("SET other w XX"));
        assertEquals("-ERR syntax error\r\n", run("SET k v NX XX"));
        assertEquals("-ERR syntax error\r\n", run("SET k v BOGUS"));
    }

    @Test
    void setWithExpiryOptions() {
        assertEquals("+OK\r\n", run("SET k v EX 10"));
        assertEquals(":10\r\n", run("TTL k"));
        assertEquals("+OK\r\n", run("SET k2 v PX 5000"));
        assertEquals(":5000\r\n", run("PTTL k2"));
        assertEquals("-ERR invalid expire time in 'set' command\r\n", run("SET k v EX 0"));
        assertEquals("-ERR invalid expire time in 'set' command\r\n", run("SET k v EX -5"));
        assertEquals("-ERR syntax error\r\n", run("SET k v EX"));
        assertEquals("-ERR value is not an integer or out of range\r\n", run("SET k v EX abc"));
        assertEquals("-ERR syntax error\r\n", run("SET k v EX 10 PX 100"));
    }

    @Test
    void plainSetClearsTtl() {
        run("SET k v EX 100");
        run("SET k w");
        assertEquals(":-1\r\n", run("TTL k"));
    }

    @Test
    void incrDecrFamily() {
        assertEquals(":1\r\n", run("INCR n"));
        assertEquals(":2\r\n", run("INCR n"));
        assertEquals(":1\r\n", run("DECR n"));
        assertEquals(":11\r\n", run("INCRBY n 10"));
        assertEquals(":6\r\n", run("DECRBY n 5"));
        run("SET s abc");
        assertEquals("-ERR value is not an integer or out of range\r\n", run("INCR s"));
        run("SET big 9223372036854775807");
        assertEquals("-ERR increment or decrement would overflow\r\n", run("INCR big"));
    }

    @Test
    void incrPreservesTtl() {
        run("SET n 5 EX 100");
        run("INCR n");
        assertEquals(":100\r\n", run("TTL n"));
    }

    @Test
    void expireTtlPersistFlow() {
        assertEquals(":0\r\n", run("EXPIRE missing 10"));
        run("SET k v");
        assertEquals(":-1\r\n", run("TTL k"));
        assertEquals(":1\r\n", run("EXPIRE k 10"));
        assertEquals(":10\r\n", run("TTL k"));
        assertEquals(":10000\r\n", run("PTTL k"));
        assertEquals(":1\r\n", run("PERSIST k"));
        assertEquals(":0\r\n", run("PERSIST k"));
        assertEquals(":-1\r\n", run("TTL k"));
        assertEquals(":-2\r\n", run("TTL missing"));
    }

    @Test
    void expiredKeyBehavesAsMissing() {
        run("SET k v PX 100");
        clock.advance(101);
        assertEquals("$-1\r\n", run("GET k"));
        assertEquals(":0\r\n", run("EXISTS k"));
        assertEquals("+none\r\n", run("TYPE k"));
    }

    @Test
    void existsCountsDuplicates() {
        run("SET a 1");
        run("SET b 1");
        assertEquals(":3\r\n", run("EXISTS a a b nope"));
        assertEquals(":2\r\n", run("DEL a b nope"));
    }

    @Test
    void typeAndKeysAndDbsize() {
        run("SET user:1 x");
        run("SET user:2 x");
        run("SET session:1 x");
        assertEquals("+string\r\n", run("TYPE user:1"));
        assertEquals(":3\r\n", run("DBSIZE"));
        String keys = run("KEYS user:*");
        assertTrue(keys.startsWith("*2\r\n"), "expected 2 matches, got: " + keys);
        assertTrue(keys.contains("user:1") && keys.contains("user:2"));
        assertEquals("+OK\r\n", run("FLUSHALL"));
        assertEquals(":0\r\n", run("DBSIZE"));
    }

    @Test
    void caseInsensitiveCommandNames() {
        assertEquals("+OK\r\n", run("set k v"));
        assertEquals("$1\r\nv\r\n", run("GeT k"));
    }
}
