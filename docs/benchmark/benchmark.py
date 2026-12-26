#!/usr/bin/env python3
"""Compare kvdb-light with a real Redis server on synthetic data.

Both servers run locally and are driven over TCP by the same load generator: Redis with its
RESP protocol, kvdb-light with its WebSocket protocol and with RESP. Requests are encoded before timing
starts, and every reply is compared byte for byte with the expected one.

Uses only the standard library. See README.md for how to run it.
"""

import argparse
import base64
import json
import multiprocessing as mp
import os
import platform
import random
import shutil
import socket
import statistics
import subprocess
import tempfile
import time
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
JAR = ROOT / "kvdb-dbms/target/quarkus-app/quarkus-run.jar"
SEED = 20261226
KEYS = 5_000
VALUE_SIZE = 256
VALUE_SIZES = [64, 1024, 16384]
CLIENTS = [1, 2, 4, 8]
PIPELINES = [1, 16, 64]
TX_WRITES = 10
TX_KEYS = [1_000, 10_000, 100_000]
BIG = 100_000
REQUESTS = 4_096  # Distinct pre-encoded requests per client, replayed in a loop.
ALPHABET = "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789"
TEXT = "".join(random.Random(SEED).choices(ALPHABET, k=1_000_003))

REDIS = "Redis"
# In memory, the protocol differs. On disk, the storage engine does, and clients use WebSocket.
WEBSOCKET, RESP = "kvdb (WebSocket)", "kvdb (RESP)"
JAVA, RUST = "kvdb (Java)", "kvdb (Rust)"


# --- Synthetic data -------------------------------------------------------------------------

def key(size, i):
    return f"user.{size}.{i}"


def value(size, i):
    """Random text that depends only on the key, so every GET has one correct answer."""
    start = (i * 7919 + size) % (len(TEXT) - size)
    return TEXT[start:start + size]


def zipf_indexes(rng, count, keys=KEYS, skew=0.99):
    """A few keys get most of the traffic, as in the YCSB benchmark."""
    return rng.choices(range(keys), weights=[1 / (i + 1) ** skew for i in range(keys)], k=count)


# --- Protocols: each command becomes (request bytes, expected reply bytes) -------------------

class Resp:
    @staticmethod
    def request(*parts):
        out = b"*%d\r\n" % len(parts)
        for part in parts:
            data = part.encode()
            out += b"$%d\r\n%s\r\n" % (len(data), data)
        return out

    def set(self, k, v):
        return self.request("SET", k, v), b"+OK\r\n"

    def get(self, k, v):
        return self.request("GET", k), b"$%d\r\n%s\r\n" % (len(v), v.encode())

    def noop(self):
        return self.request("PING"), b"+PONG\r\n"

    def transaction(self, pairs):
        request = self.request("MULTI") + b"".join(self.set(k, v)[0] for k, v in pairs)
        reply = b"+OK\r\n" + b"+QUEUED\r\n" * len(pairs) + b"*%d\r\n" % len(pairs)
        return request + self.request("EXEC"), reply + b"+OK\r\n" * len(pairs)

    @staticmethod
    def handshake(sock, port):
        pass


class KvdbResp(Resp):
    def noop(self):
        # PING is answered on the network thread; this also reaches the command thread.
        return self.request("DEL", "missing"), b":0\r\n"


class WebSocket:
    OK = '{"ok":true,"code":"OK"}'

    @staticmethod
    def header(length, mask_bit):
        if length < 126:
            return bytes([0x81, mask_bit | length])
        if length < 65536:
            return bytes([0x81, mask_bit | 126]) + length.to_bytes(2, "big")
        return bytes([0x81, mask_bit | 127]) + length.to_bytes(8, "big")

    def request(self, text):
        data, mask = text.encode(), os.urandom(4)
        stream = (mask * (len(data) // 4 + 1))[:len(data)]
        masked = (int.from_bytes(data, "big") ^ int.from_bytes(stream, "big")).to_bytes(len(data), "big")
        return self.header(len(data), 0x80) + mask + masked

    def reply(self, text):
        return self.header(len(text), 0) + text.encode()

    def set(self, k, v):
        return self.request(f"put {k} str:{v}"), self.reply(self.OK)

    def get(self, k, v):
        reply = f'{{"ok":true,"code":"VALUE","key":"{k}","type":"str","value":"{v}"}}'
        return self.request(f"get {k}"), self.reply(reply)

    def noop(self):
        # Reaches the command thread but no data, like PING.
        reply = '{"ok":false,"code":"TRANSACTION_ERROR","message":"No transaction active in this session"}'
        return self.request("rollback"), self.reply(reply)

    def transaction(self, pairs):
        parts = [self.request("begin"), *(self.set(k, v)[0] for k, v in pairs), self.request("commit")]
        return b"".join(parts), self.reply(self.OK) * len(parts)

    @staticmethod
    def handshake(sock, port):
        token = base64.b64encode(os.urandom(16)).decode()
        sock.sendall((f"GET /ws/cli HTTP/1.1\r\nHost: 127.0.0.1:{port}\r\nUpgrade: websocket\r\n"
                      f"Connection: Upgrade\r\nSec-WebSocket-Key: {token}\r\n"
                      "Sec-WebSocket-Version: 13\r\n\r\n").encode())
        response = b""
        while b"\r\n\r\n" not in response:
            chunk = sock.recv(1)
            if not chunk:
                raise ConnectionError("closed during handshake")
            response += chunk
        if not response.startswith(b"HTTP/1.1 101"):
            raise ConnectionError(response.decode(errors="replace"))


# --- Servers --------------------------------------------------------------------------------

def free_port():
    with socket.socket() as sock:
        sock.bind(("127.0.0.1", 0))
        return sock.getsockname()[1]


class Server:
    """A database in its own directory.

    `storage` is "memory", "sync" (log synced on every write), "nosync" (log never synced per
    write) or "snapshot" (data saved when the server stops).
    """

    def __init__(self, name, storage, workdir):
        self.name, self.storage = name, storage
        self.protocol = Resp() if name == REDIS else KvdbResp() if name == RESP else WebSocket()
        self.directory = Path(tempfile.mkdtemp(prefix="bench-", dir=workdir))
        self.process = None

    def start(self):
        self.port, http_port = free_port(), None
        env = {k: v for k, v in os.environ.items() if k not in ("JAVA_TOOL_OPTIONS", "_JAVA_OPTIONS")}
        if self.name == REDIS:
            command = ["redis-server", "--port", str(self.port), "--bind", "127.0.0.1",
                       "--dir", str(self.directory), "--save", ""]
            if self.storage == "memory":
                command += ["--appendonly", "no"]
            elif self.storage != "snapshot":
                command += ["--appendonly", "yes", "--appendfsync",
                            "always" if self.storage == "sync" else "no"]
        else:
            command = ["java", "-jar", str(JAR), "serve"]
            if self.name == RESP:
                env["KVDB_RESP_PORT"] = str(self.port)
                http_port = free_port()
            env |= {"QUARKUS_HTTP_PORT": str(http_port or self.port), "KVDB_DATA_DIR": str(self.directory),
                    "KVDB_ENABLED": str(self.storage != "memory").lower(),
                    "KVDB_SYNC_MODE": "FULL" if self.storage == "sync" else "OFF",
                    "KVDB_NATIVE_STORE": "REQUIRED" if self.name == RUST else "OFF"}
        self.log = open(self.directory / "server.log", "ab")
        self.process = subprocess.Popen(command, env=env, stdin=subprocess.DEVNULL,
                                        stdout=self.log, stderr=subprocess.STDOUT)
        return self

    def connect(self):
        sock = socket.create_connection(("127.0.0.1", self.port), timeout=60)
        sock.setsockopt(socket.IPPROTO_TCP, socket.TCP_NODELAY, 1)
        self.protocol.handshake(sock, self.port)
        return sock

    def wait_for(self, command, timeout=60):
        """Retries until `command` gets its expected reply."""
        request, expected = command
        deadline = time.monotonic() + timeout
        while True:
            try:
                with self.connect() as sock:
                    exchange(sock, request, expected)
                    return self
            except (OSError, ValueError):
                if self.process.poll() is not None or time.monotonic() > deadline:
                    raise RuntimeError(f"{self.name} did not start; see {self.directory}/server.log")
                time.sleep(0.002)

    def load(self, size, count):
        """Loads in transactions of 1,000 writes."""
        with self.connect() as sock:
            for start in range(0, count, 1000):
                pairs = [(key(size, i), value(size, i)) for i in range(start, min(start + 1000, count))]
                exchange(sock, *self.protocol.transaction(pairs))

    def rss_mb(self):
        out = subprocess.check_output(["ps", "-o", "rss=", "-p", str(self.process.pid)])
        return int(out) / 1024

    def stop(self):
        if self.process:
            self.process.terminate()
            self.process.wait(60)
            self.log.close()
            self.process = None

    def __enter__(self):
        return self.start().wait_for(self.protocol.noop())

    def __exit__(self, *_):
        self.stop()
        shutil.rmtree(self.directory)


# --- Load generator -------------------------------------------------------------------------

def exchange(sock, request, expected):
    sock.sendall(request)
    received = sock.recv(1 << 18)
    if len(received) < len(expected):
        parts, size = [received], len(received)
        # Stop at the first wrong chunk: an error reply is shorter, so waiting for the rest would hang.
        while parts[-1] and size < len(expected) and expected.startswith(parts[-1], size - len(parts[-1])):
            parts.append(sock.recv(1 << 18))
            size += len(parts[-1])
        received = b"".join(parts)
        if not parts[-1]:
            raise ConnectionError("server closed the connection")
    if received != expected:
        raise ValueError(f"unexpected reply {received[:120]!r}, wanted {expected[:120]!r}")


def client(server, work, warmup, duration, barrier, results):
    try:
        with server.connect() as sock:
            barrier.wait()
            clock, latencies = time.perf_counter, []
            end_warmup = clock() + warmup
            i = 0
            while clock() < end_warmup:
                exchange(sock, *work[i % len(work)])
                i += 1
            start = now = clock()
            while now - start < duration:
                request, expected = work[i % len(work)]
                before = clock()
                exchange(sock, request, expected)
                now = clock()
                latencies.append(now - before)
                i += 1
            results.put((latencies, now - start))
    except Exception as e:  # Reported by the parent, which would otherwise wait forever.
        results.put(e)


def measure(server, make_work, options, clients=1, operations=1, warmup=None):
    """Runs one process per client. `operations` is how many commands one exchange counts as."""
    context = mp.get_context("fork")
    barrier, results = context.Barrier(clients), context.Queue()
    workers = [context.Process(target=client, args=(server, make_work(random.Random(SEED + n)),
                                                    options.warmup if warmup is None else warmup,
                                                    options.duration, barrier, results))
               for n in range(clients)]
    for worker in workers:
        worker.start()
    outcomes = [results.get(timeout=120) for _ in workers]
    for worker in workers:
        worker.join()
    for outcome in outcomes:
        if isinstance(outcome, Exception):
            raise outcome
    latencies = sorted(x for values, _ in outcomes for x in values)
    percentile = lambda p: latencies[min(len(latencies) - 1, int(len(latencies) * p))] * 1e6
    return {"ops_per_s": sum(len(values) * operations / elapsed for values, elapsed in outcomes),
            "p50_us": percentile(0.50), "p95_us": percentile(0.95), "p99_us": percentile(0.99)}


def single(protocol, operation, size):
    def make(rng):
        cache = {}
        work = []
        for i in zipf_indexes(rng, REQUESTS):
            if i not in cache:
                cache[i] = getattr(protocol, operation)(key(size, i), value(size, i))
            work.append(cache[i])
        return work
    return make


def mixed(protocol, size, read_share=0.8):
    def make(rng):
        reads, writes = single(protocol, "get", size)(rng), single(protocol, "set", size)(rng)
        return [read if rng.random() < read_share else write for read, write in zip(reads, writes)]
    return make


def pipelined(make_single, depth):
    def make(rng):
        work = make_single(rng)
        batches = [work[i:i + depth] for i in range(0, len(work), depth)]
        return [(b"".join(r for r, _ in batch), b"".join(e for _, e in batch)) for batch in batches]
    return make


def transactions(protocol, keys):
    def make(rng):
        work = []
        for _ in range(256):
            chosen = [rng.randrange(keys) for _ in range(TX_WRITES)]
            work.append(protocol.transaction([(key(VALUE_SIZE, i), value(VALUE_SIZE, i)) for i in chosen]))
        return work
    return make


# --- Scenarios ------------------------------------------------------------------------------

def memory_scenarios(name, options, record):
    with Server(name, "memory", options.workdir) as server:
        p = server.protocol
        for size in {VALUE_SIZE, *VALUE_SIZES}:
            server.load(size, KEYS)
        measure(server, mixed(p, VALUE_SIZE), options, clients=2, warmup=options.jit_warmup)
        record("noop", name, "no-op", measure(server, lambda _: [p.noop()], options))
        for size in VALUE_SIZES:
            for operation in ("get", "set"):
                record(f"latency_{operation}", name, size, measure(server, single(p, operation, size), options))
        for clients in CLIENTS:
            record("clients", name, clients, measure(server, mixed(p, VALUE_SIZE), options, clients=clients))
        for operation in ("get", "set"):
            for depth in PIPELINES:
                work = pipelined(single(p, operation, VALUE_SIZE), depth)
                record(f"pipeline_{operation}", name, depth, measure(server, work, options, operations=depth))
        if name != WEBSOCKET and shutil.which("redis-benchmark"):
            # A C client shows how much of a result is limited by the Python one.
            out = subprocess.check_output(["redis-benchmark", "-p", str(server.port), "-t", "get", "-n", "200000",
                                           "-c", "8", "-d", str(VALUE_SIZE), "--csv"], text=True)
            rate = float(out.splitlines()[-1].split(",")[1].strip('"'))
            record("redis_benchmark", name, 8, {"ops_per_s": rate})


def durable_scenarios(name, options, record):
    with Server(name, "sync", options.workdir) as server:
        server.load(VALUE_SIZE, KEYS)
        work = single(server.protocol, "set", VALUE_SIZE)
        for clients in (1, 8):
            record("durable", name, clients, measure(server, work, options, clients=clients,
                                                     warmup=options.jit_warmup))


def transaction_scenarios(name, options, record):
    for keys in TX_KEYS:
        with Server(name, "nosync", options.workdir) as server:
            server.load(VALUE_SIZE, keys)
            record("transaction", name, keys, measure(server, transactions(server.protocol, keys), options,
                                                      warmup=options.jit_warmup))


def restart_scenarios(name, options, record):
    """Memory after loading, then time from process start to the first correct GET."""
    server = Server(name, "snapshot", options.workdir)
    try:
        for count in (1, BIG):
            server.start().wait_for(server.protocol.noop())
            server.load(VALUE_SIZE, count)
            if count == BIG:
                record("memory", name, count, {"rss_mb": server.rss_mb()})
            if name == REDIS:
                with server.connect() as sock:
                    exchange(sock, Resp.request("SAVE"), b"+OK\r\n")
            server.stop()
            last = count - 1
            started = time.perf_counter()
            server.start().wait_for(server.protocol.get(key(VALUE_SIZE, last), value(VALUE_SIZE, last)))
            record("restart", name, count, {"seconds": time.perf_counter() - started})
            server.stop()
    finally:
        server.stop()
        shutil.rmtree(server.directory)


def rotate(items, by):
    by %= len(items)
    return items[by:] + items[:by]


def first_line(command):
    try:
        out = subprocess.run(command, capture_output=True, text=True, check=True)
        return next(line for line in (out.stdout + out.stderr).splitlines() if "Picked up" not in line)
    except (OSError, subprocess.CalledProcessError, StopIteration):
        return "unknown"


def cpu_model():
    try:
        return next(line.split(":", 1)[1].strip() for line in open("/proc/cpuinfo") if line.startswith("model name"))
    except (OSError, StopIteration):
        return first_line(["sysctl", "-n", "machdep.cpu.brand_string"])


def main():
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("--rounds", type=int, default=3)
    parser.add_argument("--duration", type=float, default=1.0, help="seconds measured per data point and round")
    parser.add_argument("--warmup", type=float, default=0.3, help="seconds before each data point")
    parser.add_argument("--jit-warmup", type=float, default=3.0, help="seconds after each server start")
    parser.add_argument("--workdir", help="where to keep temporary data; use the disk you want to test")
    parser.add_argument("--output", type=Path, default=Path(__file__).parent / "redis-vs-kvdb/results.json")
    options = parser.parse_args()
    if not shutil.which("redis-server"):
        parser.error("redis-server is not on PATH")
    if not JAR.exists():
        parser.error("build kvdb-light first: ./mvnw package -Prust")

    samples = {}

    def record(scenario, name, x, metrics):
        samples.setdefault((scenario, name, x), []).append(metrics)
        shown = "  ".join(f"{k}={v:,.1f}" for k, v in metrics.items())
        print(f"{scenario:15} {name:12} {x!s:>7}  {shown}", flush=True)

    for number in range(options.rounds):
        print(f"--- round {number + 1} of {options.rounds}", flush=True)
        # Rotate the order so slow drift on the machine does not favor one system.
        for name in rotate([REDIS, WEBSOCKET, RESP], number):
            memory_scenarios(name, options, record)
        for name in rotate([REDIS, JAVA, RUST], number):
            durable_scenarios(name, options, record)
            transaction_scenarios(name, options, record)
            restart_scenarios(name, options, record)

    results = [{"scenario": scenario, "system": name, "x": x,
                **{metric: round(statistics.median(s[metric] for s in rounds), 3) for metric in rounds[0]},
                "rounds": [{k: round(v, 3) for k, v in s.items()} for s in rounds]}
               for (scenario, name, x), rounds in samples.items()]
    environment = {"cpu": cpu_model(), "cores": os.cpu_count(), "os": platform.platform(),
                   "python": platform.python_version(), "java": first_line(["java", "-version"]),
                   "redis": first_line(["redis-server", "--version"]).split(" sha")[0],
                   "commit": first_line(["git", "-C", str(ROOT), "rev-parse", "--short", "HEAD"]),
                   "date": time.strftime("%Y-%m-%d", time.gmtime())}
    settings = {"rounds": options.rounds, "seconds_per_point": options.duration, "keys": KEYS,
                "value_size": VALUE_SIZE, "writes_per_transaction": TX_WRITES, "seed": SEED}
    options.output.parent.mkdir(parents=True, exist_ok=True)
    options.output.write_text(json.dumps({"environment": environment, "settings": settings,
                                          "results": results}, indent=1) + "\n")
    print(f"wrote {options.output}")


if __name__ == "__main__":
    main()
