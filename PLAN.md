# Plan: jedis - a Redis-compatible key-value store in Java

## Context

Build a Redis-like key-value store from scratch as a learning project focused on Redis internals: event loops, the RESP wire protocol, and expiry mechanics.
Confirmed decisions: Java (GraalVM OpenJDK 25 installed), RESP2-compatible so real `redis-cli`/`redis-benchmark` work against it, single-threaded NIO event loop exactly like real Redis, and a scope of core string commands plus key expiry.
Everything is hand-built (parser, event loop); the only dependency is JUnit 5 for tests.

Environment facts verified: `mise` is available (no Maven/Gradle on PATH; install Maven via mise), `redis-cli` and `redis-benchmark` exist at `/usr/bin`.
Default port **6380** to avoid clashing with any system redis on 6379.

## Scaffolding

- Build: Maven via `mise use maven@3.9` (writes `mise.toml`; java already managed by mise).
- `pom.xml`: `maven.compiler.release=25`, JUnit 5 (test scope, only dep), surefire, jar plugin with `Main-Class`, exec plugin.
- Run: `mvn -q package && java -jar target/jedis-0.1.0.jar --port 6380` (or `mvn exec:java`).
- `git init`, `.gitignore` (target/, .idea/), package `dev.vighnesh.jedis`.

## File layout

```
src/main/java/dev/vighnesh/jedis/
├── Main.java                     # arg parsing (--port), wires Store + Registry + EventLoop
├── server/
│   ├── EventLoop.java            # Selector loop, accept/read/write, serverCron
│   └── Connection.java           # per-client state: parser, output buffer, interest ops
├── protocol/
│   ├── RespParser.java           # incremental push-parser -> List<byte[]> commands
│   ├── RespWriter.java           # reply encoders into growable output buffer
│   └── ProtocolException.java    # malformed input -> error reply + close
├── command/
│   ├── CommandHandler.java       # @FunctionalInterface execute(args, out, ctx)
│   ├── CommandRegistry.java      # name -> handler + arity check, dispatch()
│   ├── ConnectionCommands.java   # PING, ECHO, COMMAND (stub)
│   ├── StringCommands.java       # SET (EX/PX/NX/XX), GET, INCR, DECR
│   ├── KeyCommands.java          # DEL, EXISTS, EXPIRE, PEXPIRE, TTL, PTTL, PERSIST, KEYS, TYPE
│   └── ServerCommands.java       # FLUSHALL, DBSIZE
├── store/
│   ├── Store.java                # HashMap keyspace + expires map, lazy + active expiry
│   ├── BytesKey.java             # byte[] wrapper: equals/hashCode/cached hash (binary-safe keys)
│   └── RObject.java              # sealed interface; StringValue record now, lists/hashes later
└── util/
    ├── Clock.java                # interface { long millis(); }, monotonic impl + FakeClock for tests
    └── Glob.java                 # *, ?, [..] matcher for KEYS

src/test/java/dev/vighnesh/jedis/
├── protocol/RespParserTest.java, RespWriterTest.java
├── store/StoreTest.java          # FakeClock-driven expiry tests
├── util/GlobTest.java
├── command/CommandsTest.java     # dispatch-level, no sockets
└── e2e/ServerE2ETest.java        # real sockets against in-process server on port 0
```

## Core design

**Event loop** (`server/EventLoop`): one thread, one `Selector`.
`selector.select(100ms)` then process keys, then run `serverCron()` at most every 100ms (active expiry lives here).
Supports binding port 0 and exposing the actual port (needed by E2E tests), plus `stop()` via volatile flag + `selector.wakeup()`.
Read path: shared 64KB scratch buffer -> `conn.feed(bytes)` -> parser yields **zero or more** complete commands (pipelining) -> dispatch each -> flush.
Write path: attempt immediate write; if short, add `OP_WRITE` interest; remove it once drained (leaving it on busy-loops the selector - the classic NIO bug).
Per-connection `IOException`/`ProtocolException` closes that connection only, never the loop.

**RESP parser** (`protocol/RespParser`): hand-written incremental push-parser.
`feed(bytes)` appends to an internal buffer; `poll()` returns the next complete command as `List<byte[]>` or null if incomplete (parse position resets to command start on partial data; buffer compacts after each command).
Accepts RESP arrays of bulk strings (`*N\r\n` + N x `$len\r\n<bytes>\r\n`), which is all redis-cli/redis-benchmark send.
Strict validation (prefixes, digits, exact CRLF, length caps) -> `ProtocolException`.
Payloads stay `byte[]` end to end; only command names are ASCII-decoded and uppercased for lookup.
Inline commands (for nc/telnet) are optional M5 sugar.

**Command registry**: `register(name, arity, handler)` with Redis-style arity (negative = minimum, e.g. SET is -3).
Unknown command / arity failure produce the exact Redis error strings.
Handlers are lambdas registered from grouped classes (`StringCommands.register(registry)`), the extension seam for future `ListCommands` etc.
`COMMAND` and `COMMAND DOCS` reply `*0\r\n` so redis-cli 7.x connects cleanly.

**Store**: `HashMap<BytesKey, RObject> data` + separate `HashMap<BytesKey, Long> expires` (absolute ms), mirroring Redis's two-dict design.
No locks; only the loop thread touches it.
Lazy expiry: every access path calls `expireIfNeeded(key)` first.
Active expiry: `activeExpireCycle()` from serverCron samples up to 20 keys from `expires` per cycle, deletes expired ones, repeats while >25% were expired, capped at ~1ms.
`incrBy` throws on non-integer values -> `-ERR value is not an integer or out of range`.
SET without KEEPTTL clears any existing TTL (Redis default behavior).

**Clock**: monotonic (`System.nanoTime()`-based) so TTLs survive wall-clock jumps; `FakeClock.advance(ms)` makes all expiry tests deterministic with zero sleeps.

## Milestones (each independently runnable)

1. **M1 - Scaffold + raw echo server**: git init, mise.toml, pom.xml, Main, EventLoop, Connection echoing bytes (exercises the full read/OP_WRITE path). Verify: `printf 'hi\n' | nc localhost 6380`.
2. **M2 - RESP + dispatch + PING/ECHO/COMMAND**: parser, writer, registry; `RespParserTest` written now. Verify: `redis-cli -p 6380 ping` -> PONG; unknown commands -> proper `-ERR`.
3. **M3 - Store + string commands**: SET/GET/INCR/DECR/DEL/EXISTS/TYPE/FLUSHALL/DBSIZE. Verify: redis-cli round-trips; first `redis-benchmark -p 6380 -t set,get -n 100000 -q` run.
4. **M4 - Expiry**: Clock, expires map, SET EX/PX/NX/XX, EXPIRE/PEXPIRE/TTL/PTTL/PERSIST, lazy + active expiry. Verify: `set k v px 100` -> nil after 100ms; FakeClock tests prove the active cycle reclaims untouched keys.
5. **M5 - Polish**: Glob + KEYS, OBJECT stub, optional inline commands, error-message parity pass vs real redis-cli, `ServerE2ETest`, README (architecture, benchmarks, learnings), final pipelined `redis-benchmark -P 16` run.

## Testing strategy

- `RespParserTest` (most important): feed `SET foo bar` one byte at a time asserting no command until the last byte; splits at every boundary; two pipelined commands in one feed -> two polls; binary payload containing `\r\n`; malformed input -> `ProtocolException`.
- `StoreTest`: full expiry semantics via FakeClock (ttl -2/-1, persist, SET clearing TTL, active cycle).
- `CommandsTest`: SET option matrix, arity errors, unknown command, captured reply bytes.
- `ServerE2ETest`: in-process server on port 0, raw `java.net.Socket`: PING, SET/GET, 100 pipelined SETs in one write, deliberately split partial send, 1MB value (exercises partial writes).
- Manual: interactive `redis-cli -p 6380`; `redis-benchmark -t set,get -n 100000 -q` and with `-P 16` (pipelining is the best smoke test for parser and write-buffer paths).

## Pitfalls to enforce during implementation

1. OP_WRITE: subscribe only on short write, unsubscribe when drained.
2. Pipelining: drain **all** complete commands after each read, not just one.
3. Parser never assumes feed() boundaries align with protocol boundaries.
4. Binary safety: `byte[]` keys/values everywhere; String only for command names and deliberate integer parsing.
5. No `Thread.sleep` in unit tests; FakeClock everywhere except the two deliberate E2E timing checks.
