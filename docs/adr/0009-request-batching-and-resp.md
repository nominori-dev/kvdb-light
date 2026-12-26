# 9. Request batching, compact values and a Redis-compatible port

Status: Accepted

## Context

The [comparison with Redis](../benchmark/redis-vs-kvdb/README.md) showed that pipelining barely helped and that durable writes did not scale with the number of clients. Each connection processed one message at a time, and each write was synced on its own.

## Decision

**Groups.** The command thread takes every waiting command, up to 1,024, and runs them inside `Database.group`. The stores skip the sync of each write and sync once at the end of the group. Results are released only after that. If the sync fails, every command of the group reports `DATABASE_ERROR`, an open transaction is abandoned, and the store refuses further use until it is reopened. A failed sync is never retried, because the operating system may already have dropped the data. The engines try to cut the unsynced frames off the log, so that failed writes do not reappear.

**Several commands in flight.** `OrderedReplies` keeps the replies of one connection in request order and writes those that are ready together. It pauses the connection while 1,024 replies are pending, and stops writing while the client is not reading.

**Vert.x WebSocket.** The endpoint no longer uses Quarkus WebSockets Next, which cannot pause a client. It also adds Netty's `FlushConsolidationHandler`, reached through an internal Vert.x class (`ConnectionBase`), because Vert.x sends every message in its own network write. Check this when upgrading Vert.x; without the handler the endpoint still works, with roughly a third of the pipelined throughput.

**Compact values.** `BinarySerializationEngine` stores the five supported types in a small binary format. Older values and unusual objects still use Java serialization, which the first byte tells apart. The log and snapshot formats are unchanged.

**Redis protocol.** An optional listener, `KVDB_RESP_PORT`, supports a [small set of Redis commands](../redis.md). `EXEC` uses the new `CommandSession.executeAtomically`, so a Redis transaction never stays open between requests. The parser refuses anything that is not a RESP array, so that a web page cannot send commands through an HTTP request. Keys may now contain `:`, which Redis keys commonly use.

## Consequences

Versions before this change can open the database files but cannot read values written after it.

A single request at a time is not faster. Handing a command to the command thread and back takes about 30 µs, nearly all of the difference to Redis; a `PING`, which is answered on the network thread, takes as long as on Redis. The type of thread makes no difference. Avoiding the handoff would mean running the database on the network threads, where a slow disk would block every connection.

A slow command delays the replies of its whole group.
