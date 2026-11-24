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

The Maven build targets Java 25; use JDK 25 or newer.
Maven is managed through [mise](https://mise.jdx.dev) (`mise.toml` is checked in).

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

### Local measurements reported on 25 November 2026

These results were collected by the project author and transcribed from terminal output.
The warm-up is excluded; each reported result is the median of three measured runs.
Latency values below are medians of the three per-run p50 values, not percentiles computed from pooled requests.

- Commit: `2e11b1c27a691105b14d9335a4a2fe6729c17c6b`.
- CPU: AMD Ryzen 5 5500U with Radeon Graphics; system memory: 14 GiB reported by `free -h`.
- Reported runtime: OpenJDK Temurin `27.0.1.1+4`, from `mise exec -- java -version`.
  This command reports the shell runtime; the running server JVM was not independently inspected.
- Client: `redis-benchmark` resolves to `valkey-benchmark 9.1.2 (git:7f1dffed-dirty)`.
- Target: `127.0.0.1:6380`, a single-threaded Jedis event loop, 50 concurrent clients and a 3-byte payload.
- Requests per command per run: 100,000 without pipelining; 200,000 at pipeline depth 16.

| Mode | Command | Median requests/sec | Median per-run p50 (ms) |
| --- | --- | ---: | ---: |
| No pipelining | SET | 36,010.08 | 0.711 |
| No pipelining | GET | 42,698.55 | 0.607 |
| No pipelining | INCR | 53,561.86 | 0.479 |
| Pipeline 16 | SET | 524,934.38 | 0.791 |
| Pipeline 16 | GET | 526,315.81 | 0.791 |

#### Commands

With Jedis running on port 6380, run one warm-up:

```sh
redis-benchmark -h 127.0.0.1 -p 6380 -t set,get -n 100000 -c 50 -d 3 -q
```

Then run each command three times:

```sh
redis-benchmark -h 127.0.0.1 -p 6380 -t set,get,incr -n 100000 -c 50 -d 3 -q
redis-benchmark -h 127.0.0.1 -p 6380 -t set,get -n 200000 -c 50 -d 3 -P 16 -q
```

#### Individual runs

Each cell contains requests/sec followed by p50 latency in milliseconds.

| Mode / command | Run 1 | Run 2 | Run 3 |
| --- | ---: | ---: | ---: |
| SET | 35,410.77 / 0.711 | 36,010.08 / 0.711 | 43,535.05 / 0.599 |
| GET | 35,778.18 / 0.711 | 42,698.55 / 0.607 | 52,631.58 / 0.479 |
| INCR | 35,765.38 / 0.711 | 53,879.31 / 0.479 | 53,561.86 / 0.479 |
| SET P16 | 524,934.38 / 0.791 | 523,560.22 / 0.783 | 524,934.38 / 0.791 |
| GET P16 | 526,315.81 / 0.791 | 530,504.00 / 0.783 | 514,138.81 / 0.791 |

Warm-up: SET 34,758.43 requests/sec, GET 35,149.38 requests/sec; both reported p50 0.711 ms.

Every benchmark command printed `WARNING: Could not fetch server CONFIG`.
Jedis does not register a `CONFIG` handler, so the client cannot retrieve server configuration; the reported SET, GET and INCR workloads still completed.
The connection check returned `PONG`.

These are local small-payload measurements, not a production-capacity estimate or a Redis/Valkey server comparison.
The non-pipelined runs increased substantially across repetitions; three runs and one warm-up do not establish steady-state performance.
No throughput ratio to Redis or a controlled before/after speedup is claimed.

### Earlier development-machine measurements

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

Pipelining produced higher throughput in this earlier run.
The runtime and benchmark conditions differ from the measurements above, so these figures do not establish a version-to-version improvement.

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
