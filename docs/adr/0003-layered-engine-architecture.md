# 3. Layered engine architecture

Status: Accepted

## Context

The engine must separate the public API from storage and serialization so each can be swapped later.

## Decision

`api` (`Database`) → `engine` (`DatabaseEngine`) → `persistence` (`StorageAdapter` + `KeyValueMap`) with a `serialization` engine. `HashMapKeyValueMap` and `JavaSerializationEngine` are temporary defaults, to be replaced by custom implementations.

## Consequences

I/O persistence can be added behind `StorageAdapter` later without touching the API.
