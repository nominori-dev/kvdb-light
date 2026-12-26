#!/usr/bin/env python3
"""Draw the charts for redis-vs-kvdb/results.json with Plotly.

Writes PNG files for the README and one interactive page, index.html.
"""

import json
from html import escape
from pathlib import Path

import plotly.graph_objects as go
from plotly.subplots import make_subplots

OUT = Path(__file__).parent / "redis-vs-kvdb"
REDIS, JAVA, RUST = "Redis", "kvdb (Java)", "kvdb (Rust)"
WEBSOCKET, RESP = "kvdb (WebSocket)", "kvdb (RESP)"
# The two kvdb pairs never share a chart: protocols are compared in memory, engines on disk.
COLORS = {REDIS: "#257de0", JAVA: "#f47230", RUST: "#00b894", WEBSOCKET: "#f47230", RESP: "#00b894"}
SYMBOLS = {REDIS: "circle", JAVA: "square", RUST: "diamond", WEBSOCKET: "square", RESP: "diamond"}
INK, MUTED, GRID, AXIS = "#191919", "#666666", "#e7e7e7", "#c2c2c2"

DATA = json.loads((OUT / "results.json").read_text())
ROWS = {(r["scenario"], r["system"], r["x"]): r for r in DATA["results"]}


def points(scenario, system, metric):
    found = [(x, r[metric]) for (s, name, x), r in ROWS.items() if (s, name) == (scenario, system)]
    return [x for x, _ in found], [y for _, y in found]


def spread(scenario, system, metric):
    """Distance from the median to the best and worst round."""
    rows = [r for (s, name, _), r in ROWS.items() if (s, name) == (scenario, system)]
    return dict(type="data", symmetric=False, thickness=1.5, width=4, color=MUTED,
                array=[max(x[metric] for x in r["rounds"]) - r[metric] for r in rows],
                arrayminus=[r[metric] - min(x[metric] for x in r["rounds"]) for r in rows])


def compact(value):
    for limit, suffix in ((1e6, "M"), (1e3, "k")):
        if value >= limit * 0.9995:
            return f"{value / limit:.3g}{suffix}"
    return f"{value:.3g}"


def style(fig, title, subtitle, height=460):
    fig.update_layout(
        title=dict(text=f"<b>{title}</b><br><span style='font-size:14px;color:{MUTED}'>{subtitle}</span>",
                   x=0, xref="paper", xanchor="left", y=0.95, yanchor="top", font=dict(size=20, color=INK)),
        font=dict(family='system-ui, -apple-system, "Segoe UI", sans-serif', size=14, color=MUTED),
        paper_bgcolor="white", plot_bgcolor="white", width=960, height=height,
        margin=dict(l=80, r=40, t=130, b=70), bargap=0.5, bargroupgap=0.08, barcornerradius=4,
        legend=dict(orientation="h", x=0, y=1.09, yanchor="bottom", xanchor="left", yref="paper",
                    font=dict(color=MUTED)),
        hoverlabel=dict(bgcolor="white", font=dict(color=INK)))
    fig.update_xaxes(showgrid=False, linecolor=AXIS, showline=True, ticks="", title_font_size=14)
    fig.update_yaxes(gridcolor=GRID, zeroline=False, ticks="", title_font_size=14)
    fig.update_annotations(font=dict(size=14, color=INK))
    return fig


def bars(fig, scenario, systems, metric, unit, labels=str, legend=True, cell=None):
    for system in systems:
        x, y = points(scenario, system, metric)
        fig.add_trace(go.Bar(
            name=system, legendgroup=system, showlegend=legend, x=[labels(v) for v in x], y=y,
            marker_color=COLORS[system], text=[compact(v) for v in y], textposition="outside", constraintext="none",
            textfont=dict(color=INK, size=13), cliponaxis=False,
            hovertemplate=f"{system}<br>%{{x}}<br>%{{y:,.4~g}} {unit}<extra></extra>"), **(cell or {}))


def lines(fig, scenario, systems, metric, unit, legend=True, cell=None, name_last=True):
    for system in systems:
        x, y = points(scenario, system, metric)
        fig.add_trace(go.Scatter(
            name=system, legendgroup=system, showlegend=legend, x=[f"{v:,}" for v in x], y=y,
            mode="lines+markers+text", line=dict(color=COLORS[system], width=2),
            marker=dict(size=10, symbol=SYMBOLS[system], line=dict(color="white", width=2)),
            error_y=spread(scenario, system, metric),
            text=[""] * (len(y) - 1) + [compact(y[-1])] if name_last else None,
            textposition="middle right", textfont=dict(color=INK, size=13), cliponaxis=False,
            hovertemplate=f"{system}<br>%{{x}}<br>%{{y:,.4~g}} {unit}<extra></extra>"), **(cell or {}))


def size_label(size):
    return f"{size // 1024} KB" if size >= 1024 else f"{size} B"


def panels(titles):
    return make_subplots(rows=1, cols=2, subplot_titles=titles, horizontal_spacing=0.12)


def latency():
    fig = panels(["GET", "SET"])
    for col, operation in enumerate(("get", "set"), 1):
        bars(fig, f"latency_{operation}", [REDIS, WEBSOCKET, RESP], "p50_us", "µs", size_label, col == 1, dict(row=1, col=col))
    fig.update_traces(texttemplate="%{y:.0f}")
    fig.update_yaxes(rangemode="tozero", matches="y")
    fig.update_yaxes(title_text="Median round trip (µs)", col=1)
    fig.update_xaxes(title_text="Value size")
    return style(fig, "Round-trip time by value size",
                 "One client, in memory. Lower is better.").update_layout(bargap=0.2)


def clients():
    fig = go.Figure()
    lines(fig, "clients", [REDIS, WEBSOCKET, RESP], "ops_per_s", "ops/s")
    fig.update_yaxes(rangemode="tozero", title_text="Operations per second")
    fig.update_xaxes(title_text="Concurrent clients")
    return style(fig, "Throughput by number of clients",
                 "80% GET, 20% SET, 256-byte values, in memory. Bars show best and worst round. Higher is better.")


def pipeline():
    fig = panels(["GET", "SET"])
    for col, operation in enumerate(("get", "set"), 1):
        lines(fig, f"pipeline_{operation}", [REDIS, WEBSOCKET, RESP], "ops_per_s", "ops/s", col == 1, dict(row=1, col=col))
    fig.update_yaxes(type="log", matches="y", dtick=1, tickformat="~s")
    fig.update_yaxes(title_text="Operations per second (log scale)", col=1)
    fig.update_xaxes(title_text="Commands sent at once")
    return style(fig, "Throughput with pipelining", "One client, 256-byte values, in memory. Higher is better.")


def durable():
    fig = go.Figure()
    bars(fig, "durable", [REDIS, JAVA, RUST], "ops_per_s", "ops/s", lambda n: f"{n} client" + "s" * (n > 1))
    fig.update_yaxes(rangemode="tozero", title_text="Writes per second")
    return style(fig, "Durable writes", "Every write synced to disk before the reply. Higher is better.").update_layout(bargap=0.72)


def transactions():
    fig = go.Figure()
    lines(fig, "transaction", [REDIS, JAVA, RUST], "ops_per_s", "transactions/s")
    fig.update_yaxes(type="log", dtick=1, tickformat="~s", title_text="Transactions per second (log scale)")
    fig.update_xaxes(title_text="Keys in the database")
    return style(fig, "Transactions as the database grows",
                 "One client, 10 writes per transaction, logged to disk without a sync per write. Higher is better.")


def footprint():
    fig = panels(["Resident memory (MB)", "Restart to first read (s)"])
    for col, (scenario, metric, unit) in enumerate((("memory", "rss_mb", "MB"), ("restart", "seconds", "s")), 1):
        for system in (REDIS, JAVA, RUST):
            y = ROWS[scenario, system, 100_000][metric]
            fig.add_trace(go.Bar(
                name=system, x=[system], y=[y], marker_color=COLORS[system], showlegend=False, text=[compact(y)],
                textposition="outside", constraintext="none", textfont=dict(color=INK, size=13), cliponaxis=False,
                hovertemplate=f"{system}<br>%{{y:,.4~g}} {unit}<extra></extra>"), row=1, col=col)
    fig.update_yaxes(rangemode="tozero")
    fig = style(fig, "Memory and restart time", "100,000 keys with 256-byte values. Lower is better.")
    return fig.update_layout(barmode="overlay", bargap=0.6)


CHARTS = {"latency": latency, "clients": clients, "pipeline": pipeline, "durable": durable,
          "transactions": transactions, "footprint": footprint}


def table():
    head = ["Scenario", "System", "Case", "Ops/s", "p50 µs", "p95 µs", "p99 µs", "Other"]
    body = []
    for (scenario, system, x), r in ROWS.items():
        other = f"{r['rss_mb']:.0f} MB" if "rss_mb" in r else f"{r['seconds']:.3f} s" if "seconds" in r else ""
        numbers = [f"{r[m]:,.0f}" if m in r else "" for m in ("ops_per_s", "p50_us", "p95_us", "p99_us")]
        cells = [scenario, system, x if isinstance(x, str) else f"{x:,}", *numbers, other]
        body.append("<tr>" + "".join(f"<td>{escape(c)}</td>" for c in cells) + "</tr>")
    return ("<table><thead><tr>" + "".join(f"<th>{h}</th>" for h in head) + "</tr></thead><tbody>"
            + "\n".join(body) + "</tbody></table>")


def main():
    sections = []
    for name, draw in CHARTS.items():
        fig = draw()
        fig.write_image(OUT / f"{name}.png", scale=2)
        fig.update_layout(width=None, autosize=True)
        sections.append(fig.to_html(full_html=False, include_plotlyjs=False if sections else "cdn",
                                    div_id=name, config={"displaylogo": False, "responsive": True}))
    env = DATA["environment"]
    (OUT / "index.html").write_text(f"""<!DOCTYPE html>
<html lang="en">
<meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1">
<title>Redis and kvdb-light benchmark</title>
<style>
:root {{ color-scheme: light; }}
body {{ max-width: 960px; margin: 40px auto; padding: 0 16px; background: #fff; color: {INK};
  font: 16px/1.5 system-ui, -apple-system, "Segoe UI", sans-serif; }}
.scroll {{ overflow-x: auto; }}
table {{ border-collapse: collapse; font-size: 14px; font-variant-numeric: tabular-nums; }}
th, td {{ padding: 4px 12px 4px 0; border-bottom: 1px solid {GRID}; text-align: left; }}
</style>
<h1>Redis and kvdb-light benchmark</h1>
<p>{escape(env['redis'])}; kvdb-light at commit {escape(env['commit'])}; {escape(env['cpu'])}, {env['cores']} cores;
{escape(env['date'])}. Synthetic data. The method and limits are in the README next to this file.</p>
{"".join(sections)}
<h2>All results</h2>
<div class="scroll">{table()}</div>
</html>
""")


if __name__ == "__main__":
    main()
