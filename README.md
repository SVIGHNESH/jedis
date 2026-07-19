# jedis

A Redis-compatible key-value store written from scratch in Java, as a learning project about Redis internals.
Real `redis-cli` and `redis-benchmark` work against it unmodified.

No runtime dependencies.
The RESP protocol parser, the event loop, and the expiry machinery are all hand-built; the only library in the project is JUnit for tests.

## Architecture

Exactly like real Redis: a single-threaded event loop owns every connection and the entire keyspace, so the data structures need no locks.

```
            ┌───────────────────────────────────────┐
            │        Event loop (1 thread)          │
 conn A ──▶ │  Selector.select(100ms)               │
 conn B ──▶ │   ├─ readable → RespParser.feed/poll  │
 conn C ──▶ │   ├─ dispatch → CommandRegistry       │
            │   ├─ writable → flush output buffer   │
            │   └─ serverCron → activeExpireCycle   │
            │                                       │
            │  HashMap<BytesKey, RObject>  data     │
            │  HashMap<BytesKey, Long>     expires  │
            └───────────────────────────────────────┘
```

- `server/EventLoop` - NIO `Selector` loop: accept, read, dispatch, write.
  OP_WRITE interest is subscribed only while a reply is partially unwritten, and removed once drained.
- `protocol/RespParser` - incremental push-parser for RESP command arrays.
  A command may arrive split across any number of TCP reads at any byte boundary; the cursor only advances past complete commands.
  Inline commands (`PING\r\n` typed into netcat) are also supported.
- `protocol/RespWriter` - RESP2 reply encoder.
  Replies for all commands in one read event are batched into a single socket write, which is what makes pipelining fast.
- `command/CommandRegistry` - name to handler dispatch with Redis-style arity checking; each command group registers lambdas.
- `store/Store` - Redis's two-dict design: one map for values, one for absolute expiry times.
  Expiration is lazy (checked on every access) plus active (the cron samples keys with TTLs and reaps expired ones, repeating while more than 25% of a sample was expired, capped at ~1ms).
- `util/Clock` - monotonic millisecond clock, so TTLs are immune to wall-clock jumps.
  Tests use a manually advanced `FakeClock`, so every expiry test is deterministic and sleep-free.

Keys and values are `byte[]` end to end (`BytesKey` wraps keys for map lookup).
Nothing is ever decoded to `String` except command and option names, so any binary data round-trips exactly.

## Running

Java 25 and Maven are managed through [mise](https://mise.jdx.dev) (`mise.toml` is checked in).

```sh
mise install
mvn -q package
java -jar target/jedis-0.1.0.jar --port 6380
```

Then, from another terminal:

```sh
redis-cli -p 6380 set greeting hello
redis-cli -p 6380 get greeting
redis-cli -p 6380 set session:1 x px 500
redis-cli -p 6380 ttl session:1
```

## Supported commands

| Group | Commands |
|-------|----------|
| Connection | PING, ECHO, COMMAND (stub) |
| Strings | SET (EX, PX, NX, XX), GET, INCR, DECR, INCRBY, DECRBY |
| Keys | DEL, EXISTS, TYPE, KEYS (glob), EXPIRE, PEXPIRE, TTL, PTTL, PERSIST, OBJECT ENCODING (stub) |
| Server | FLUSHALL, DBSIZE |

Error messages match real Redis where practical (WRONGTYPE, arity errors, integer overflow, invalid expire times, protocol errors).

## Benchmarks

Measured with `redis-benchmark` on the development machine (single event-loop thread, GraalVM CE 25):

```
redis-benchmark -p 6380 -t set,get,incr -n 100000 -q
  SET:  19853 requests/sec, p50=1.18ms
  GET:  17421 requests/sec, p50=1.29ms
  INCR: 20370 requests/sec, p50=1.09ms

redis-benchmark -p 6380 -t set,get -n 200000 -P 16 -q   (pipelined)
  SET: 314960 requests/sec, p50=1.46ms
  GET: 280898 requests/sec, p50=1.44ms
```

The 15x jump under pipelining shows where the unpipelined ceiling comes from: per-command syscall round-trips, not command execution.

## Testing

```sh
mvn -q test
```

- `RespParserTest` - the important one: feeds commands one byte at a time, splits at every possible boundary, pipelines multiple commands per feed, and pushes binary payloads containing CRLFs.
- `StoreTest` - full expiry semantics driven by `FakeClock`, including proof that the active cycle reaps keys that are never touched again.
- `CommandsTest` - command semantics through the real dispatch path (SET option matrix, INCR edge cases, TTL flows), no sockets.
- `ServerE2ETest` - real TCP sockets against an in-process server: pipelined bursts, deliberately split partial sends, a 1MB binary value, protocol-error handling.

## What I learned building this

- The classic NIO trap: leave OP_WRITE interest on with nothing to write and the selector spins at 100% CPU.
  Subscribe on short write, unsubscribe when drained.
- A protocol parser must never assume read boundaries align with protocol boundaries.
  The byte-at-a-time test catches an entire class of bugs.
- Redis's expiry is two cooperating mechanisms: lazy checks on access keep reads correct, and the sampling cron keeps memory bounded for keys nobody reads again.
- Binary safety means `byte[]` everywhere; every convenience `new String(...)` is a latent corruption bug.

## Not implemented (yet)

Lists, hashes, sets (the `RObject` sealed interface is the extension point), persistence (RDB/AOF), pub/sub, transactions, RESP3.
