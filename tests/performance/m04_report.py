"""Recreate per-operation timing and independently audit completed M04 runs."""

from collections import defaultdict
import csv
import gzip
import json
import math
from pathlib import Path
import sys

root = Path(sys.argv[1])


def records(filename):
    return [json.loads(x) for x in (root / filename).read_text().splitlines()]


def timing(batch, seconds):
    def percentile(field, q):
        return sorted(float(r[field]) for r in batch)[math.ceil(q * len(batch)) - 1]

    return dict(
        requests=len(batch),
        success=sum(int(r["ok"]) for r in batch),
        rejected=sum(400 <= int(r["status"]) < 500 for r in batch),
        serverErrors=sum(int(r["status"]) >= 500 for r in batch),
        networkErrors=sum(r["status"] == "0" for r in batch),
        observedRPS=round(len(batch) / seconds, 3),
        p50=percentile("ms", 0.5),
        p95=percentile("ms", 0.95),
        p99=percentile("ms", 0.99),
        dispatchLagP95=percentile("lag_ms", 0.95),
    )


path = root / "requests.csv"
with path.open() if path.exists() else gzip.open(str(path) + ".gz", "rt") as f:
    rows = list(csv.DictReader(f))
counts = defaultdict(int)
result = {}
sql = records("sql.jsonl")
phases = records("phases.jsonl")
for phase in phases:
    tag = phase["phase"]
    part = [r for r in rows if r["phase"] == tag]
    seconds = phase["elapsed"]
    stats = result[tag] = dict(peak=phase["peak"], elapsed=seconds)
    for k in ["read", "write"]:
        batch = [r for r in part if r["kind"] == k]
        stats[k] = timing(batch, seconds)
        stats[k]["endpoints"] = {
            op: timing([r for r in batch if r["op"] == op], seconds)
            for op in sorted({r["op"] for r in batch})
        }
    for r in part:
        if r["op"] == "comment" and r["ok"] == "1":
            counts[int(r["post"])] += 1
    checks = [(pid, values) for phaseName, pid, values in sql if phaseName == tag]
    # Each full five-reader cycle ends with all likes withdrawn and scores 5..1.
    stats["reconciled"] = len(checks) == 3 and all(
        vals == [0, 0, counts[pid], 5, 5, 3] for pid, vals in checks
    )
with (root / "pool.csv").open() as f:
    pool = list(csv.DictReader(f))
resources = records("resources.jsonl")[1:]
summary = dict(
    total=len(rows),
    failed=sum(r["ok"] != "1" for r in rows),
    resources=dict(
        cpuPeak=max(r["cpu"] for r in resources),
        minAvailable=min(r["available"] for r in resources),
        minDisk=min(r["free"] for r in resources),
        maxMediaBytes=max(r["media"] for r in resources),
        poolPeak={
            key: max(int(r[key]) for r in pool)
            for key in ["active", "pending", "total"]
        },
        mysqlPeak={
            key: max(int(r[key]) for r in resources)
            for key in [
                "Slow_queries",
                "Innodb_row_lock_waits",
                "Innodb_row_lock_time",
                "Threads_running",
            ]
        },
    ),
    phases=result,
)
(root / "summary.json").write_text(json.dumps(summary, indent=2) + "\n")
if (
    not all(x["reconciled"] for x in result.values())
    or summary["failed"]
    or len(phases) != 7
    or len(rows) != 23400
):
    sys.exit("Incomplete or failed load run; see summary.json")
