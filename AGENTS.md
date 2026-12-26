# AGENTS.md

Lightweight in-memory key-value database. Java 21, Maven multi-module.

## Modules

- `kvdb-core` — DB engine library (no framework deps). Layers: `api` → `engine` → `persistence` (`StorageAdapter` + `KeyValueMap`) with a `serialization` engine. Domain types in `model`, errors in `exception`. Optional disk persistence in `persistence/io` (`WalKeyValueMap`: snapshot + WAL, `-shm` deferred).
- `kvdb-native` — optional Rust disk store behind `NativeWalKeyValueMap` (JNI). Must stay file-compatible with `WalKeyValueMap`; change both together.
- `kvdb-dbms` — Quarkus (picocli) console TUI, WebSocket endpoint and optional Redis-compatible (RESP) listener wrapping the core. Commands run in groups on one thread; no reply may be sent before its group is synced. Future REST API goes here.

## Build & run

- `./mvnw test` — run all tests
- `./mvnw test -Prust` — also build the Rust engine (needs cargo) and run the disk tests against it
- `cd kvdb-native && cargo test` — Rust unit tests
- `./mvnw package -pl kvdb-dbms` — build runnable jar
- `java -jar kvdb-dbms/target/quarkus-app/quarkus-run.jar` — interactive TUI (reads stdin)

## Conventions

- Conventional commits.
- API throws `DatabaseException` subclasses; `Optional`/boolean only in persistence layer.
- Core stays framework-free; Quarkus/CDI wiring lives only in `kvdb-dbms`.
- TUI typed values use `type:literal` (str, int, long, double, bool); keys match `[A-Za-z0-9._:-]+`.
- Disk persistence is opt-in via `kvdb.*` env (`enabled`, `data-dir`, `db-name`, `sync-mode`, `wal-autocheckpoint`, `checkpoint-on-close`, `native-store`). `resp-port` opens the Redis-compatible listener.
