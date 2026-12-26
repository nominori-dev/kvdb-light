# 7. DBMS command port with console and WebSocket adapters

Status: Accepted. [ADR 9](0009-request-batching-and-resp.md) replaces the one-message-at-a-time processing described below.

## Decision

`kvdb-dbms.api` defines the inbound application port: `CommandPort` opens client sessions, `CommandSession` executes typed `DbmsCommand` records, and `CommandResult` describes success, values, and failures. These types and the shared value/parser classes have no transport dependencies.

`DatabaseCommandService` implements the port and translates commands into the core `Database` API. Validation, CRUD behavior, TTL handling, error mapping, and transaction ownership live here. The core remains framework-free.

The picocli classes translate arguments into commands and format results through `CliAdapter`. They do not access the core API or its models. `CommandWebSocket` translates text messages using `CommandParser`, invokes the same port, and formats JSON responses. The typed-value converter is a picocli adapter in the `cli` package.

```mermaid
flowchart LR
    Console[Console / picocli] --> Port[CommandPort / CommandSession]
    WebSocket[WebSocket /ws/cli] --> Port
    Port --> Service[DatabaseCommandService]
    Service --> Database[Core Database API]
```

## Sessions and transactions

All commands run sequentially on one persistent virtual thread. This preserves the core's thread-owned transaction lock across asynchronous callbacks and avoids blocking the WebSocket event loop on database I/O.

Each console or WebSocket connection owns a command session. A session's transaction can only be committed or rolled back by that session. While a transaction is active, other sessions receive `TRANSACTION_BUSY` for CRUD/begin and `TRANSACTION_ERROR` for commit/rollback. They can retry after the owner finishes. Help remains available. Closing a session rolls back its active transaction, including on disconnect and console exit. The application's shutdown hook closes every session before CDI destroys disk storage.

## Protocol and lifecycle

The WebSocket endpoint accepts one console command per text message and replies with one JSON result. Messages are processed serially per connection. Typed values remain native JSON values in successful get responses. Validation errors are returned as normal responses and do not close the connection. See the [WebSocket protocol](../websocket.md).

The `serve` command waits for application shutdown without reading stdin; interactive console mode also exposes the endpoint while running. The HTTP listener defaults to loopback and can be configured through the standard Quarkus HTTP settings.

## Consequences

Future adapters can invoke the port without reimplementing database behavior or transaction ownership. DBMS command execution is currently serialized, and only one transaction can be active across all sessions. The endpoint is intended for local applications and does not add authentication.
