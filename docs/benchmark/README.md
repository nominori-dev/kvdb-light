# Benchmarks

`benchmark.py` compares kvdb-light with a real Redis server on synthetic data. `charts.py` draws the results with
Plotly. The latest results are in [redis-vs-kvdb](redis-vs-kvdb/README.md).

## Run it

Needs Linux or macOS, Python 3.10+, JDK 21, `cargo`, and `redis-server` on the `PATH`
(`brew install redis` or `apt install redis-server`). From the repository root:

```sh
./mvnw package -Prust
python3 docs/benchmark/benchmark.py          # writes redis-vs-kvdb/results.json, takes several minutes

python3 -m venv .venv
.venv/bin/pip install -r docs/benchmark/requirements.txt
.venv/bin/python docs/benchmark/charts.py    # PNG export needs Chrome or Chromium
```

Close other programs first. `--rounds` and `--duration` trade time for precision, and `--workdir` chooses the disk to
test. The scripts start their own servers on free ports and delete their data afterwards, so a Redis you already run is
not touched. The numbers in `redis-vs-kvdb/README.md` are written by hand; update them after a new run.
