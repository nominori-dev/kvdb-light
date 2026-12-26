# WebSocket command API

Build and start the DBMS on Java 21 or later:

```sh
./mvnw package
java -jar kvdb-dbms/target/quarkus-app/quarkus-run.jar serve
```

Connect to `ws://127.0.0.1:8080/ws/cli`. `serve` stays running until shutdown and does not read stdin. Starting without `serve` opens the interactive console and exposes the same endpoint while the console runs.

Set `QUARKUS_HTTP_PORT` to change the port or `QUARKUS_HTTP_HOST` to change the loopback binding. Disk persistence is opt-in: set `KVDB_ENABLED=true`; the existing `KVDB_DATA_DIR`, `KVDB_DB_NAME`, and other persistence options apply to both adapters.

## Docker

Build from the repository root and start the WebSocket server:

```sh
docker build -t kvdb-light .
docker run --rm -p 127.0.0.1:8080:8080 kvdb-light
```

The multi-stage build uses the Maven wrapper and copies only the packaged application into a [Distroless Java 21 runtime](https://github.com/GoogleContainerTools/distroless). It runs as UID/GID `65532`, listens on all container interfaces, and defaults to `serve`. Persistence remains opt-in; enable it with a named volume:

```sh
docker run --rm -p 127.0.0.1:8080:8080 \
  -e KVDB_ENABLED=true -v kvdb-data:/data kvdb-light
```

For the interactive console, override the entrypoint to start without `serve`:

```sh
docker run --rm -it --entrypoint /usr/bin/java kvdb-light -jar /app/quarkus-run.jar
```

## Requests

Send one command in each WebSocket text message:

```text
put user_1 str:"hello world"
put counter int:42
put temporary bool:true ttl 60
get user_1
update counter int:43
delete counter
begin
commit
rollback
help
```

Keys match `[A-Za-z0-9._:-]+`. Values use `str:`, `int:`, `long:`, `double:`, or `bool:`. Double quotes group values containing spaces; an empty string is `str:""`. TTL is a non-negative integer count of seconds and is valid for put only. `exit`, `quit`, and `serve` are console lifecycle actions; close the WebSocket to end a remote session.

## Responses

Each text message produces one JSON response, in request order. A client may send further commands without waiting for the responses, which is much faster for bulk work; the server stops reading from a connection while 1,024 responses are pending. There are no unsolicited welcome messages. Example responses:

```json
{"ok":true,"code":"OK"}
{"ok":true,"code":"VALUE","key":"counter","type":"int","value":42}
{"ok":true,"code":"VALUE","key":"user_1","type":"str","value":"hello world"}
{"ok":true,"code":"DELETED","key":"counter"}
{"ok":false,"code":"NOT_FOUND","key":"missing","message":"Not found: missing"}
{"ok":false,"code":"INVALID_COMMAND","message":"Unknown command: unknown"}
```

| Code | Meaning |
| --- | --- |
| `OK` | Put, update, begin, commit, or rollback succeeded. |
| `VALUE` | Get succeeded; `key`, `type`, and native JSON `value` are present. |
| `DELETED` | Delete succeeded; `key` is present. |
| `HELP` | `message` contains command syntax. |
| `NOT_FOUND` | Get, update, or delete targeted a missing/expired record according to core semantics. |
| `INVALID_COMMAND` | Invalid syntax, key, value, or TTL; the connection remains usable. |
| `TRANSACTION_ERROR` | No transaction belongs to this session, or nested begin was attempted. |
| `TRANSACTION_BUSY` | Another session owns the active transaction; retry after it finishes. |
| `DATABASE_ERROR` | Storage/serialization failed; details are logged in the DBMS. |
| `SESSION_CLOSED` | The command session was closed during shutdown. |
| `INTERNAL_ERROR` | An unexpected application failure occurred. |

JavaScript represents numbers as IEEE-754 doubles. Use a JSON parser that preserves 64-bit integers if your application requires exact `long` values outside JavaScript's safe integer range.

## Transactions

A transaction belongs to its connection and spans messages. The owning session can read its pending changes. Other sessions, including the local console, cannot see or mutate those changes and receive `TRANSACTION_BUSY`. They cannot commit or roll back the owner's transaction. Disconnect and application shutdown roll back uncommitted changes. Reconnecting creates a new session.

```text
begin
put account_a int:90
put account_b int:110
commit
```

## Client example

Browser JavaScript:

```js
const db = new WebSocket("ws://127.0.0.1:8080/ws/cli");
db.onopen = () => db.send('put greeting str:"hello from another app"');
db.onmessage = ({ data }) => {
  const response = JSON.parse(data);
  console.log(response);
  if (response.code === "OK") db.send("get greeting");
  else db.close();
};
```

The endpoint uses the Vert.x WebSocket that Quarkus is built on. [ADR 9](adr/0009-request-batching-and-resp.md) explains why.
