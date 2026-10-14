# 6. Transactions and durable atomic batches

Status: Accepted

## Decision

Expose `begin()`, `commit()`, and `rollback()` on `Database`, with matching interactive console commands. Both storage implementations support transactions. A transaction belongs to the thread that began it and holds the store lock until completion. Other threads block, providing serializable access. Nested transactions and completion from another thread are rejected with `TransactionException`.

Changes are visible to the owning thread immediately. Rollback restores the previous state. Disk commits encode all operations in one checksummed batch WAL frame; recovery applies the entire batch or discards it. Closing disk storage rolls back an active transaction owned by the closing thread. Callers must finish transactions in a `finally` block; a thread abandoning a transaction will block other users.

## Durability

Ordinary writes append before changing memory. Failed WAL writes poison the store so it cannot checkpoint unlogged state; callers must close and reopen. Failed transaction commits restore memory and end the transaction. If an I/O failure also prevents truncating a partially written frame, the caller must inspect recovered state after reopening: the durable outcome can be uncertain.

`FULL` syncs each ordinary write or committed transaction. `NORMAL` syncs at checkpoints; `OFF` skips per-write sync. Checkpoint metadata replacements are still synced in every mode. `NORMAL` and `OFF` can lose recent changes after power loss.

Snapshots are synced and atomically renamed, and the parent directory is synced before the WAL is replaced with a complete, synced header. Filesystems must support atomic replacement and directory syncing; unsupported operations fail rather than falling back to unsafe replacement. A stable `.db-lock` file prevents concurrent store instances from using the same database. The lock file remains on disk; the OS lock is released on close or process exit.

WAL version 2 adds batch frames. Existing version 1 WALs are atomically upgraded on open without changing their records. Older binaries cannot read version 2 WALs. Individual fields and encoded transaction batches are limited to 64 MiB. Auto-checkpoint runs before the next write once the configured frame threshold is reached; a committed batch counts as one frame.

## Usage

Enable disk persistence with `KVDB_ENABLED=true`, then use the interactive console:

```text
begin
put account_a int:90
put account_b int:110
commit

begin
update account_a int:0
rollback
```

Transactions currently copy the in-memory map at begin and serialize access with a single lock. Savepoints, MVCC, concurrent transactions, and cross-process readers are deferred.

The DBMS now owns transaction threads through a shared command port; console and WebSocket clients use session ownership as described in [ADR 7](0007-dbms-command-port.md). The thread-affinity requirement above still applies to direct core API callers.
