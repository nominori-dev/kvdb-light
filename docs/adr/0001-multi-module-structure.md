# 1. Multi-module Maven structure

Status: Accepted

## Context

The engine (library) and the DBMS (runnable app) have different dependencies and lifecycles.

## Decision

Split into `kvdb-core` (engine, no framework deps) and `kvdb-dbms` (Quarkus app), aggregated by a parent `pom`.

## Consequences

Core remains reusable and framework-free; Quarkus deps stay isolated to `kvdb-dbms`.
