# Redis and kvdb-light

Redis was faster in every test. With one client and small values, a kvdb-light request takes about twice as long. The
gap narrows with eight clients or with 64 commands sent at once, where kvdb-light over the Redis protocol (RESP) reaches
about 60% to 70% of the throughput of Redis.

In memory, kvdb-light is measured with both of its protocols:

| Test | Redis | kvdb (WebSocket) | kvdb (RESP) |
| --- | ---: | ---: | ---: |
| GET, 64 B, median round trip | 34 µs | 65 µs | 64 µs |
| SET, 16 KB, median round trip | 39 µs | 100 µs | 87 µs |
| Mixed load, 8 clients | 88,000/s | 71,700/s | 62,200/s |
| GET, 64 commands sent at once | 1,010,000/s | 323,000/s | 600,000/s |

On disk, it is measured with both of its storage engines, over WebSocket:

| Test | Redis | kvdb (Java) | kvdb (Rust) |
| --- | ---: | ---: | ---: |
| Durable writes, 1 client | 6,740/s | 4,190/s | 5,590/s |
| Durable writes, 8 clients | 29,000/s | 15,000/s | 21,200/s |
| Transactions, 100,000 keys | 16,600/s | 154/s | 6,220/s |
| Memory, 100,000 keys | 51 MB | 420 MB | 270 MB |
| Restart to first read, 100,000 keys | 0.09 s | 2.5 s | 0.82 s |

Measured on 2026-12-26 at commit `5e1e677` with Redis 7.0.15 and JDK 21, on a 4-core Intel Xeon 2.1 GHz Linux cloud
VM. All numbers are in [results.json](results.json). [index.html](index.html) has interactive charts and a full table;
download it and open it in a browser (it loads Plotly from a CDN).

## What request batching changed

The previous run, earlier the same day at commit `eb88734`, was made before kvdb-light grouped commands and their disk
syncs ([ADR 9](../../adr/0009-request-batching-and-resp.md)). All of these are over WebSocket:

| Test | Before | After |
| --- | ---: | ---: |
| GET, 64 commands sent at once | 18,200/s | 323,000/s |
| Mixed load, 8 clients | 47,200/s | 71,700/s |
| SET, 16 KB, median round trip | 190 µs | 100 µs |
| GET, 64 B, median round trip | 75 µs | 65 µs |
| Durable writes, 8 clients, Java | 6,140/s | 15,000/s |
| Durable writes, 8 clients, Rust | 7,780/s | 21,200/s |
| Transactions, 100,000 keys, Java | 130/s | 154/s |
| Transactions, 100,000 keys, Rust | 1,410/s | 6,220/s |

Redis itself differed by up to 11% between the two runs, so ignore differences of that size.

## In memory

![Median round trip for GET and SET by value size](latency.png)

Most of the kvdb-light time is not spent on data. A command that finds no data takes 62 µs, against 65 µs for a 64-byte
GET. The same test takes 33 µs on Redis. The difference is mainly the hand-off to the command thread and back, which
Redis does not have, so the protocol makes little difference for small values.

![Throughput with one to eight clients](clients.png)

The clients share four cores with the server, and the Python clients are part of the limit. With `redis-benchmark`, a
C tool, and eight clients, Redis reached 101,000 GET/s and kvdb-light over RESP 90,000 GET/s.

![Throughput when sending 1, 16 or 64 commands at once](pipeline.png)

Commands that arrive together are handled together, which makes pipelining effective. RESP is ahead of WebSocket with
64 commands because it has no message frames or JSON.

## On disk

![Durable writes per second with one and eight clients](durable.png)

Like Redis, kvdb-light writes the commands of several clients with a single disk sync.

![Transactions per second with 1,000 to 100,000 keys](transactions.png)

The Java engine copies the whole map at the start of each transaction, so it slows down as the database grows. The Rust
engine keeps an undo log: it is about 40 times faster than Java at 100,000 keys, but it also slows down somewhat.

![Memory use and restart time with 100,000 keys](footprint.png)

About 0.75 s of each kvdb-light restart is starting the application: that is the time with a single key. Loading
100,000 keys adds roughly 1.7 s with Java and 0.07 s with Rust. Memory includes the JVM with its default settings, which
does not try to keep the heap small.

## Method

- **Data:** random text values. Keys are chosen with a Zipf distribution, so a few are used most, except in
  transactions, where they are uniform. There are 5,000 keys unless stated otherwise. The seed is fixed.
- **Load:** one Python process per client, over local TCP. Redis uses its RESP protocol and kvdb-light the
  protocol named in the results. Requests are encoded before timing, and every reply is checked byte for byte.
- **Repeats:** three rounds of one second per data point, after a warm-up, with fresh servers in a different order each
  round. Values are medians of the rounds.
- **Durable writes:** Redis `appendfsync always`; kvdb-light `FULL`.
- **Transactions:** 10 writes sent together, with Redis `appendfsync no` and kvdb-light `OFF`.
- **Restart:** both load a snapshot. Time runs from starting the process to the first correct GET.
- **Settings:** otherwise defaults. kvdb-light therefore writes a checkpoint every 1,000 log entries, which is included
  in its disk results.

## Limits

- One machine and one run. Compare the ratios, not the absolute numbers.
- This measures the two servers as a client sees them, not kvdb-light embedded as a Java library, where there is no
  network cost.
- Redis `appendfsync always` uses `fdatasync` on Linux and kvdb-light uses `fsync`, which can do slightly more work.
