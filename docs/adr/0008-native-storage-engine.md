# 8. Optional Rust storage engine

Status: Accepted

## Context

Opening, checkpointing and transactions on the disk store slow down as the dataset grows.

## Decision

Add `kvdb-native`, a Rust implementation of the disk store, behind the same `KeyValueMap` contract. The whole store lives in Rust, so bulk work (replay, snapshots, commit) crosses the language boundary once. Moving only small functions such as CRC32 would not help: Java already runs them as CPU intrinsics, and each call would pay for the crossing.

Use JNI. The Foreign Function & Memory API is still a preview feature in Java 21.

Both engines use the file format of [ADR 5](0005-wal-persistence.md) and [ADR 6](0006-transactions.md) and the same lock file. The library is built by the `rust` Maven profile and bundled in the jar. Without it, the Java engine is used, so building the project does not require Rust.

Transactions record an undo log instead of copying the map at `begin`.

## Consequences

Two engines must be kept compatible; `EngineCompatibilityTest` compares their files and their recovery from damaged logs. Data is held outside the Java heap, so `-Xmx` does not limit it. A memory-safety bug in the native code could crash the JVM; `unsafe` is limited to the JNI layer in `lib.rs`. Single `get` calls are slower because of the JNI crossing. Measurements are in the [kvdb-native README](../../kvdb-native/README.md).
