# kvdb-native

Rust implementation of the kvdb-light disk store, called from Java through JNI. It holds the map, write-ahead log,
snapshots and transaction undo log. The Java class `NativeWalKeyValueMap` owns locking and transaction ownership.

It reads and writes the same files as the Java `WalKeyValueMap`, so a database can switch engines at any restart.

## Build and test

Needs `cargo` on Linux or macOS. From the repository root:

```sh
./mvnw package -Prust                 # build and bundle the library for this platform
./mvnw test -Prust                    # run the disk tests against both engines
(cd kvdb-native && cargo test)        # Rust unit tests
```

Without `-Prust`, or on a platform without a bundled library, the Java engine is used. `KVDB_NATIVE_STORE` overrides
the choice: `AUTO` (default), `OFF` or `REQUIRED`.

## Performance

Measured on a 4-core Linux x86-64 cloud VM with JDK 21: 100,000 keys, 256-byte values, median of 7 rounds.

| Operation | Java | Rust | Speedup |
| --- | ---: | ---: | ---: |
| Transaction with one write, no sync | 7,858 µs | 9 µs | 873x |
| Open from snapshot | 217 ms | 34 ms | 6.4x |
| Open from WAL | 273 ms | 49 ms | 5.6x |
| Put, no sync | 2.12 µs | 1.02 µs | 2.1x |
| Checkpoint | 157 ms | 78 ms | 2.0x |
| Put, `FULL` sync | 127 µs | 120 µs | 1.1x |
| Get | 0.16 µs | 0.55 µs | 0.3x |

- The transaction gain comes from the algorithm: Rust records an undo log, Java copies the whole map at `begin`.
- Part of the WAL gain comes from buffering: the Java engine replays the log with unbuffered reads.
- `FULL` sync writes are limited by the disk.
- `get` is slower because every call crosses JNI. Through the `Database` API the difference was about 6%
  (4.4 µs and 4.7 µs), since Java serialization takes most of the time.

To repeat it, after `./mvnw test -Prust`:

```sh
java -cp kvdb-core/target/classes:kvdb-core/target/test-classes com.nominori.persistence.io.StorageBenchmark
```
