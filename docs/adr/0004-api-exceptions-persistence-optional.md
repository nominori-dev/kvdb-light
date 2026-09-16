# 4. Exceptions at the API boundary, Optional in persistence

Status: Accepted

## Context

Callers of the API need a clear signal for missing/expired records; internal lookups favor `Optional`.

## Decision

API methods throw `DatabaseException` subclasses (e.g. `RecordNotFoundException`); `Optional`/`boolean` returns are confined to the persistence layer.

## Consequences

Clients (TUI, future REST) handle exceptions; persistence stays composable without exception noise.
