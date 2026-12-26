# Redis-compatible port

kvdb-light can listen for Redis clients next to its [WebSocket API](websocket.md). It is off by default:

```sh
KVDB_RESP_PORT=6380 java -jar kvdb-dbms/target/quarkus-app/quarkus-run.jar serve
redis-cli -p 6380 set user:1 hello
redis-cli -p 6380 get user:1
```

It listens on the address in `QUARKUS_HTTP_HOST`, which is loopback by default. **There is no password**, so do not
expose it to a network you do not trust. In Docker, publish the port with `-p 127.0.0.1:6380:6380`.

## Commands

| Command | Notes |
| --- | --- |
| `GET key` | Numbers and booleans stored through other interfaces are returned as text. |
| `SET key value [EX seconds]` | Always stores a string. Other options are refused. |
| `DEL key [key ...]` | |
| `MULTI`, `EXEC`, `DISCARD` | Queued commands run together. `WATCH` is not supported. |
| `PING`, `ECHO`, `QUIT` | |
| `SELECT 0`, `HELLO 2`, `CLIENT SETNAME`, `CLIENT SETINFO`, `COMMAND` | Enough for clients to connect. |

## Differences from Redis

- Keys match `[A-Za-z0-9._:-]+`. Keys and values must be valid UTF-8, so binary values are refused.
- One command can be at most 16 MiB.
- Only RESP2 is supported, and not the plain-text form of commands. `redis-benchmark` therefore needs `-t set,get`.
- While a console or WebSocket client has a transaction open, commands fail with `TRYAGAIN`.
- If the disk fails during `EXEC`, nothing is applied.

Tested with redis-cli and redis-benchmark 7.0 and redis-py 8.2.
