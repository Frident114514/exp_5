"""M04 isolated loopback benchmark. Run from src/backend after packaging."""

import base64
import concurrent.futures as futures
import csv
import datetime
import http.client
import json
import math
import os
import secrets
import shutil
import subprocess as sp
import sys
import tempfile
import threading
import time
from pathlib import Path
import psutil

if not __debug__:
    raise RuntimeError("assertions required")
out = Path(sys.argv[1]).resolve()
out.mkdir(mode=0o700)
run = "m04" + secrets.token_hex(4)
name = "m04-app-" + run
tokens = {}
tls = threading.local()
rows = []
peak = active = 0
lock = threading.Lock()


def request(actor, method, path, body=None):
    if not hasattr(tls, "conn"):
        tls.conn = http.client.HTTPConnection("127.0.0.1", port, timeout=5)
    if time.monotonic() - getattr(tls, "last", 0) > 10:
        tls.conn.close()
    tls.last = time.monotonic()
    c = tls.conn
    headers = {"Content-Type": "application/json"}
    if actor in tokens:
        headers["Authorization"] = "Bearer " + tokens[actor]
    tls.status = 0
    c.request(method, "/api/v1" + path, json.dumps(body) if body else None, headers)
    r = c.getresponse()
    tls.status = r.status
    data = json.loads(r.read())
    assert r.status in (200, 201) and data["code"] == "OK", (
        path,
        r.status,
        data["code"],
    )
    return data["data"]


def sql(query):
    return sp.check_output(
        [
            "docker",
            "exec",
            name,
            "sh",
            "-c",
            'MYSQL_PWD=$MYSQL_PASSWORD mysql -u moments -NB moments -e "$1"',
            "sh",
            query,
        ],
        text=True,
    ).strip()


rank = "/rankings/campus?type=TEACHER&direction=RED"
foot = "/users/me/creation-footprint?range="


def seed():
    global posts, order
    for j in range(6):
        creds = dict(account=run + "_" + str(j), password="A9" + secrets.token_hex(10))
        uid = request(
            None, "POST", "/auth/register", dict(creds, nickname="M04" + run + str(j))
        )["id"]
        tokens[j] = request(None, "POST", "/auth/login", creds)["accessToken"]
        assert request(j, "GET", "/users/me")["id"] == uid
    posts = [
        request(
            0, "POST", "/posts", dict(text=run + " " + str(i), tags=[run], mediaIds=[])
        )["id"]
        for i in range(3)
    ]
    tokens[-1] = request(
        None,
        "POST",
        "/auth/login",
        dict(account="verify_admin", password=env["MOMENTS_ADMIN_PASSWORD"]),
    )["accessToken"]
    ids = []
    for n, ch in enumerate("ZAA"):
        e = request(
            0,
            "POST",
            "/campus-entities",
            dict(type="TEACHER", name=run + ch, department=run + str(n)),
        )["id"]
        ids.append(e)
        request(
            -1, "POST", f"/admin/campus-entities/{e}/review", {"decision": "APPROVE"}
        )
        for j in range(1, 6):
            request(j, "PUT", f"/campus-entities/{e}/rating", {"score": 4})
            if j >= 4:
                assert request(j, "GET", f"/campus-entities/{e}")[
                    "rankingEligible"
                ] == (j == 5)
    order = [ids[1], ids[2], ids[0]]

    def ranking():
        return [x["entity"]["id"] for x in request(0, "GET", rank)["items"]]

    assert ranking() == order
    changes = [order]
    for score in [5, 4]:
        request(1, "PUT", f"/campus-entities/{ids[0]}/rating", {"score": score})
        changes.append(ranking())
    assert changes[1] == ids and changes[2] == order, changes
    (out / "rank.json").write_text(json.dumps(changes))


def hit(phase, kind, i, rate, due):
    global active, peak
    with lock:
        active += 1
        peak = max(peak, active)
    t = time.monotonic()
    stamp = datetime.datetime.now().astimezone().isoformat(timespec="milliseconds")
    ok = False
    target = 0
    actor = 0
    op = ""
    tls.status = 0
    try:
        if kind == "read":
            op = ["WEEK", "MONTH", "ALL", "rank"][i % 4]
            actor = (i // 4) % 2
            if op == "rank":
                data = request(actor, "GET", rank)
                assert [x["entity"]["id"] for x in data["items"]] == order
            else:
                data = request(actor, "GET", foot + op)
                assert data["overview"]["postCount"] == (0 if actor else 3)
        else:
            actor = 1 + i % 5
            target = posts[[0, 1, 0, 2][(i // 25) % 4]]
            path = f"/posts/{target}"
            op = ["like", "comment", "rate", "edit", "unlike"][(i // 5) % 5]
            if op == "comment":
                key = f"{run}_{phase}_{i}"
                assert (
                    request(
                        actor,
                        "POST",
                        path + "/comments",
                        dict(content=key, clientRequestId=key),
                    )["content"]
                    == key
                )
            elif op in ("rate", "edit"):
                score = actor if op == "rate" else 6 - actor
                assert (
                    request(actor, "PUT", path + "/rating", dict(score=score))["score"]
                    == score
                )
            else:
                assert request(
                    actor, "PUT" if op == "like" else "DELETE", path + "/like"
                )["active"] == (op == "like")
        ok = True
    except Exception:
        if hasattr(tls, "conn"):
            tls.conn.close()
    finally:
        with lock:
            active -= 1
            rows.append(
                [
                    phase,
                    kind,
                    rate,
                    op,
                    target,
                    actor,
                    stamp,
                    tls.status,
                    int(ok),
                    round((time.monotonic() - t) * 1000, 2),
                    round((t - due) * 1000, 2),
                ]
            )


def reconcile(phase):
    # The coordinator connection was idle throughout the load phase.
    tls.conn.close()
    for pid in posts:
        d = request(1, "GET", f"/posts/{pid}")
        raw = sql(
            f"""SELECT (SELECT COUNT(*) FROM post_likes WHERE post_id={pid} AND active),
 (SELECT COUNT(DISTINCT user_id) FROM post_likes WHERE post_id={pid} AND active),
 (SELECT COUNT(*) FROM comments WHERE post_id={pid} AND status='ACTIVE'),
 COUNT(*),COUNT(DISTINCT user_id),COALESCE(ROUND(AVG(score),1),0) FROM ratings WHERE post_id={pid}"""
        )
        actual = list(map(float, raw.split()))
        likes = d["likeCount"]
        scores = d["rating"]["count"]
        comments = sum(r[3] == "comment" and r[4] == pid and r[8] for r in rows)
        assert (
            actual
            == [
                likes,
                likes,
                d["commentCount"],
                scores,
                scores,
                d["rating"]["average"] or 0,
            ]
            and actual[2] == comments
        ), (actual, d["commentCount"], comments)
        with (out / "sql.jsonl").open("a") as f:
            print(json.dumps([phase, pid, actual]), file=f)
    for period in ["WEEK", "MONTH", "ALL"]:
        data = request(0, "GET", foot + period)["interactions"]
        assert data["totalComments"] == sum(r[3] == "comment" and r[8] for r in rows)


def pct(sample, q):
    a = sorted(r[9] for r in sample)
    return a[math.ceil(len(a) * q) - 1] if a else 0


def resources(phase):
    vals = dict(
        line.split()
        for line in sql(
            "SHOW GLOBAL STATUS WHERE Variable_name IN ('Threads_running','Slow_queries','Innodb_row_lock_waits','Innodb_row_lock_time','Innodb_deadlocks')"
        ).splitlines()
    )
    x = dict(
        phase=phase,
        time=time.time(),
        cpu=psutil.cpu_percent(),
        available=psutil.virtual_memory().available,
        free=shutil.disk_usage(out).free,
        media=sum(p.stat().st_size for p in media.rglob("*") if p.is_file()),
        **vals,
    )
    with (out / "resources.jsonl").open("a") as f:
        print(json.dumps(x), file=f)
    return x


def stage(pool, phase, write, read, duration):
    global peak
    peak = 0
    begin = len(rows)
    start = time.monotonic()
    futs = []
    bad = 0
    last = begin
    for second in range(duration):
        for delta, kind, i, rate in sorted(
            (j / rate, k, second * rate + j, rate)
            for k, rate in [("write", write), ("read", read)]
            for j in range(rate)
        ):
            due = start + second + delta
            time.sleep(max(0, due - time.monotonic()))
            futs.append(pool.submit(hit, phase, kind, i, rate, due))
        if second % 5 == 4:
            snap = resources(phase)
            sample = rows[last:]
            last += len(sample)
            with (out / "pool.csv").open() as f:
                metrics = list(csv.DictReader(f))[-5:]
            if not metrics:
                raise RuntimeError("no Hikari samples")
            pressure = (
                any(int(m["pending"]) > 0 for m in metrics)
                or snap["cpu"] > 85
                or snap["available"] < 2**30
                or snap["free"] < 5 * 2**30
                or sum(not r[8] for r in sample) > 0.01 * len(sample)
                or any(
                    pct([r for r in sample if r[1] == k], 0.95) > limit
                    for k, limit in [("read", 1000), ("write", 2000)]
                )
            )
            bad = bad + 1 if pressure else 0
            if bad >= 2:
                raise RuntimeError("stop at " + phase)
    for f in futs:
        f.result()
    elapsed = time.monotonic() - start
    with (out / "phases.jsonl").open("a") as f:
        print(json.dumps(dict(phase=phase, elapsed=elapsed, peak=peak)), file=f)
    print(phase, len(rows) - begin, peak, flush=True)
    assert all(r[8] for r in rows[begin:])
    reconcile(phase)


def bench():
    seed()
    resources("start")
    try:
        for vu, w, r in [(10, 5, 10), (25, 10, 25), (50, 20, 50)]:
            with futures.ThreadPoolExecutor(max_workers=vu) as pool:
                stage(pool, "warm" + str(vu), w, r, 30)
                stage(pool, "sample" + str(vu), w, r, 60)
                if vu == 50:
                    stage(pool, "hold50", w, r, 180)
    finally:
        with (out / "requests.csv").open("w", newline="") as f:
            writer = csv.writer(f, lineterminator="\n")
            writer.writerow(
                "phase kind rps op post actor timestamp status ok ms lag_ms".split()
            )
            writer.writerows(rows)


def launch():
    global env, media, port
    env = dict(
        {
            k: v
            for k, v in os.environ.items()
            if not k.startswith(("SPRING_", "MOMENTS_"))
        },
        JAVA_HOME=sp.check_output(
            ["/usr/libexec/java_home", "-v", "21"], text=True
        ).strip(),
        MYSQL_USER="moments",
        MYSQL_DATABASE="moments",
        MYSQL_PASSWORD=secrets.token_hex(16),
        MYSQL_ROOT_PASSWORD=secrets.token_hex(16),
    )
    sp.run(
        [
            "docker",
            "run",
            "--rm",
            "-d",
            "--name",
            name,
            "-p",
            "127.0.0.1::3306",
            "--tmpfs",
            "/var/lib/mysql",
            "-e",
            "MYSQL_DATABASE",
            "-e",
            "MYSQL_USER",
            "-e",
            "MYSQL_PASSWORD",
            "-e",
            "MYSQL_ROOT_PASSWORD",
            "mysql:8.4",
            "--collation-server=utf8mb4_0900_bin",
        ],
        env=env,
        check=True,
    )
    try:
        addr = sp.check_output(["docker", "port", name, "3306/tcp"], text=True).strip()
        for _ in range(50):
            if (
                sp.run(
                    [
                        "docker",
                        "exec",
                        name,
                        "mysqladmin",
                        "--protocol=tcp",
                        "-h127.0.0.1",
                        "ping",
                        "--silent",
                    ],
                    capture_output=True,
                ).returncode
                == 0
            ):
                break
            time.sleep(1)
        url = f"jdbc:mysql://{addr}/moments?connectionTimeZone=UTC&forceConnectionTimeZoneToSession=true&useUnicode=true&characterEncoding=utf8"
        env.update(
            M04_TEST_DB_URL=url,
            M04_TEST_DB_USER="moments",
            M04_TEST_DB_PASSWORD=env["MYSQL_PASSWORD"],
            MOMENTS_DB_URL=url,
            MOMENTS_DB_USER="moments",
            MOMENTS_DB_PASSWORD=env["MYSQL_PASSWORD"],
            MOMENTS_JWT_SECRET=base64.b64encode(secrets.token_bytes(32)).decode(),
            MOMENTS_LLM_ENABLED="false",
            MOMENTS_LLM_API_KEY="",
            MOMENTS_ADMIN_ACCOUNT="verify_admin",
            MOMENTS_ADMIN_PASSWORD=secrets.token_hex(16),
            MOMENTS_ADMIN_NICKNAME="Verification admin",
            MOMENTS_MEDIA_DIR=str(media),
        )
        import re

        java = env["JAVA_HOME"] + "/bin/java"
        with (media / "../spring.log").resolve().open("w") as log, (
            out / "pool.csv"
        ).open("w") as stats:
            app = sp.Popen(
                [
                    java,
                    "-jar",
                    "target/moments-backend-0.1.0-SNAPSHOT.jar",
                    "--server.address=127.0.0.1",
                    "--server.port=0",
                    "--spring.datasource.hikari.register-mbeans=true",
                ],
                env=env,
                stdout=log,
                stderr=sp.STDOUT,
            )
            try:
                for _ in range(90):
                    match = re.search(
                        r"Tomcat started on port (\d+)", Path(log.name).read_text()
                    )
                    if match:
                        break
                    if app.poll() is not None:
                        raise RuntimeError("startup failed")
                    time.sleep(1)
                assert match
                port = int(match[1])
                (out / "run.json").write_text(
                    json.dumps(
                        dict(
                            run=run,
                            base=sp.check_output(
                                ["git", "rev-parse", "HEAD"], text=True
                            ).strip(),
                            port=port,
                            mysql=sql("SELECT VERSION()"),
                        )
                    )
                )
                monitor = sp.Popen(
                    [
                        java,
                        "--add-modules",
                        "jdk.attach",
                        str(Path(__file__).with_name("M08PoolSamples.java")),
                        str(app.pid),
                        "600",
                    ],
                    stdout=stats,
                )
                try:
                    bench()
                finally:
                    monitor.terminate()
                    monitor.wait()
            finally:
                app.terminate()
                app.wait(timeout=30)
    finally:
        sp.run(["docker", "stop", name], check=True)


with tempfile.TemporaryDirectory() as temp:
    media = Path(temp) / "media"
    media.mkdir()
    launch()
