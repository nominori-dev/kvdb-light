# 5. Write-ahead log persistence (SQLite-style)

Status: Accepted

## Context

The DB is in-memory but needs optional disk durability without blocking reads.

## Decision

Add an opt-in `KeyValueMap<String, byte[]>` implementation (`WalKeyValueMap`) that mirrors SQLite's WAL design, simplified to records instead of pages: a snapshot file (`kvdb.db`), an append-only write-ahead log (`kvdb.db-wal`) with per-frame CRC32, atomic snapshot writes, and lazy checkpointing. The shared-memory file (`kvdb.db-shm`) is deferred (single-process for now).

## Consequences

Reads stay in-memory; writes append to the WAL and checkpoint into the snapshot. Recovery replays the WAL and truncates torn tails. Env-configurable via `kvdb.*`.
