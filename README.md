# kvdb-light

[![CI](https://github.com/nominori-dev/kvdb-light/actions/workflows/ci.yml/badge.svg)](https://github.com/nominori-dev/kvdb-light/actions/workflows/ci.yml)

A small key-value database written in Java 21 to learn how storage engines work: write-ahead logging,
snapshots, transactions and crash recovery. It runs as an interactive console or as a WebSocket server.

## Features

- In-memory store with optional TTL per key
- Opt-in disk persistence: snapshot file plus an append-only write-ahead log (WAL) with CRC32 per frame
- Crash recovery that replays the WAL and truncates torn tails
- Transactions: `begin`, `commit`, `rollback`; a commit is written as one atomic WAL frame
- Three sync modes (`FULL`, `NORMAL`, `OFF`) to trade durability for speed
- Optional Rust storage engine, called through JNI, using the same files as the Java one
- Pipelining and grouped disk syncs: commands that arrive together share one sync
- Optional port for Redis clients (a small subset of commands)
- One command layer shared by the console, the WebSocket API and the Redis port

## Quick start

Needs JDK 21.

```sh
./mvnw package
java -jar kvdb-dbms/target/quarkus-app/quarkus-run.jar          # interactive console
java -jar kvdb-dbms/target/quarkus-app/quarkus-run.jar serve    # WebSocket server on ws://127.0.0.1:8080/ws/cli
```

```text
put user_1 str:"hello world"
put session bool:true ttl 60
get user_1

begin
put account_a int:90
put account_b int:110
commit
```

To bundle the Rust storage engine, build with `./mvnw package -Prust` (needs `cargo`; Linux or macOS). See
[kvdb-native](kvdb-native/README.md) for what it speeds up.

To use Redis clients, choose a port with `KVDB_RESP_PORT`:

```sh
KVDB_RESP_PORT=6380 java -jar kvdb-dbms/target/quarkus-app/quarkus-run.jar serve
redis-cli -p 6380 set user:1 hello
```

[docs/redis.md](docs/redis.md) lists the supported commands.

Data stays in memory unless `KVDB_ENABLED=true` is set. Docker and the JSON protocol are described in
[docs/websocket.md](docs/websocket.md).

## How it works

```text
console ──┐
          ├─> command port ─> Database API ─> engine ─> storage adapter ─> in-memory map
WebSocket ┤                                                                  └─> WAL + snapshot (optional)
Redis ────┘
```

| Module | Role |
| --- | --- |
| `kvdb-core` | The database engine: API, storage, WAL, transactions. No framework dependencies. |
| `kvdb-native` | Optional Rust implementation of the disk store. |
| `kvdb-dbms` | Quarkus application with the console and the WebSocket endpoint. |

Reads are served from memory. In `FULL` mode a write is confirmed only after the WAL
has been synced; writes that arrive together share one sync.
A checkpoint writes a new snapshot atomically and starts a fresh log.

## Benchmarks

Redis is faster in every test of the [comparison with Redis](docs/benchmark/redis-vs-kvdb/README.md), which also shows
where kvdb-light spends its time. The [scripts](docs/benchmark/README.md) can be run locally.

## Limitations

- Transactions are serialized by a single lock; there is no MVCC and there are no savepoints.
- The whole dataset has to fit in memory.
- One process at a time can open a database.
- There is no authentication, so the server listens on loopback by default.

## Configuration

| Variable | Default | Meaning |
| --- | --- | --- |
| `KVDB_ENABLED` | `false` | Turn on disk persistence |
| `KVDB_DATA_DIR` | `./data` | Directory for database files |
| `KVDB_DB_NAME` | `kvdb` | Base name of the files |
| `KVDB_SYNC_MODE` | `FULL` | `FULL`, `NORMAL` or `OFF` |
| `KVDB_WAL_AUTO_CHECKPOINT` | `1000` | WAL frames before an automatic checkpoint |
| `KVDB_CHECKPOINT_ON_CLOSE` | `true` | Write a snapshot on shutdown |
| `KVDB_RESP_PORT` | not set | Port for Redis clients, on the same address as `QUARKUS_HTTP_HOST` |
| `KVDB_NATIVE_STORE` | `AUTO` | Rust engine: `AUTO` (use it if bundled), `OFF`, or `REQUIRED` (fail without it) |

## Tests and design notes

Run the tests with `./mvnw test`. They cover recovery, torn log tails, transactions and the WebSocket API.
The reasons behind the design are recorded in [docs/adr](docs/adr), for example
[WAL persistence](docs/adr/0005-wal-persistence.md) and [transactions](docs/adr/0006-transactions.md).
