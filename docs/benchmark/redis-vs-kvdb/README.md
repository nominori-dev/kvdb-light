# Redis and kvdb-light

Redis was faster in every test. With one client and small values, a kvdb-light request takes about twice as long. The
gap is widest with pipelining, where Redis is about 50 times faster.

| Test | Redis | kvdb (Java) | kvdb (Rust) |
| --- | ---: | ---: | ---: |
| GET, 64 B, median round trip | 33 µs | 75 µs | – |
| SET, 16 KB, median round trip | 40 µs | 190 µs | – |
| Mixed load, 8 clients | 79,400/s | 47,200/s | – |
| GET, 64 commands sent at once | 968,000/s | 18,200/s | – |
| Durable writes, 1 client | 6,980/s | 3,910/s | 4,920/s |
| Durable writes, 8 clients | 30,700/s | 6,140/s | 7,780/s |
| Transactions, 100,000 keys | 16,200/s | 130/s | 1,410/s |
| Memory, 100,000 keys | 51 MB | 404 MB | 306 MB |
| Restart to first read, 100,000 keys | 0.08 s | 2.9 s | 0.98 s |

The Rust engine only handles disk storage, so in-memory tests have one kvdb-light result.

Measured on 2026-12-26 at commit `eb88734` with Redis 7.0.15 and JDK 21, on a 4-core Intel Xeon 2.1 GHz Linux cloud
VM. All numbers are in [results.json](results.json). [index.html](index.html) has interactive charts and a full table;
download it and open it in a browser (it loads Plotly from a CDN).

## In memory

![Median round trip for GET and SET by value size](latency.png)

Most of the kvdb-light time is not spent on data. A command that touches no data takes 67 µs, against 75 µs for a
64-byte GET. The rest of the request path (WebSocket, parsing, the hand-off to the command thread, JSON) is what
to optimize first. The same no-data test takes 32 µs on Redis.

![Throughput with one to eight clients](clients.png)

The clients share four cores with the server, and the Python clients limit Redis: its own C tool, `redis-benchmark`,
reached 103,000 GET/s with eight clients. The real gap is therefore larger than this chart shows.

![Throughput when sending 1, 16 or 64 commands at once](pipeline.png)

Pipelining barely helps kvdb-light, because it handles the messages of one connection one after another.

## On disk

![Durable writes per second with one and eight clients](durable.png)

Redis writes the commands of many clients with a single disk sync. kvdb-light syncs once per write, so more clients
help much less.

![Transactions per second with 1,000 to 100,000 keys](transactions.png)

The Java engine copies the whole map at the start of each transaction, so it slows down as the database grows. The
Rust engine keeps an undo log and stays level: about 11 times faster than Java at 100,000 keys.

![Memory use and restart time with 100,000 keys](footprint.png)

About 0.93 s of each kvdb-light restart is starting the application: that is the time with a single key. Loading
100,000 keys adds roughly 2 s with Java and 0.04 s with Rust. Memory includes the JVM with its default settings, which
does not try to keep the heap small.

## Method

- **Data:** random text values. Keys are chosen with a Zipf distribution, so a few are used most, except in
  transactions, where they are uniform. There are 5,000 keys unless stated otherwise. The seed is fixed.
- **Load:** one Python process per client, over local TCP. Redis uses its RESP protocol and kvdb-light its WebSocket
  protocol. Requests are encoded before timing, and every reply is checked byte for byte.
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
