"""M04 HTTP smoke test and mixed load against a disposable local MySQL-backed app."""
import argparse
from collections import Counter
from concurrent.futures import ThreadPoolExecutor
import http.client
import json
import math
import os
from pathlib import Path
import secrets
import struct
import time
from urllib.parse import urlsplit
import zlib


def test_png():
    """A generated test fixture for the media path only."""
    def chunk(kind, payload):
        return (struct.pack(">I", len(payload)) + kind + payload
                + struct.pack(">I", zlib.crc32(kind + payload)))
    header = struct.pack(">2I5B", 32, 32, 8, 2, 0, 0, 0)
    rows = (b"\x00" + b"\x33\x66\x99" * 32) * 32
    return (b"\x89PNG\r\n\x1a\n" + chunk(b"IHDR", header)
            + chunk(b"IDAT", zlib.compress(rows)) + chunk(b"IEND", b""))


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("base", help="Local disposable service, ending in /api/v1")
    parser.add_argument("teachers", type=Path)
    parser.add_argument("--requests", type=int, default=10_000)
    parser.add_argument("--concurrency", type=int, default=32)
    args = parser.parse_args()
    url = urlsplit(args.base)
    if (url.scheme != "http" or url.hostname not in {"127.0.0.1", "::1"}
            or url.path != "/api/v1" or args.requests < 1 or args.concurrency < 1):
        parser.error("Use an isolated loopback server and positive request and concurrency values")

    def call(method, path, token=None, payload=None, expected=200, media=None):
        headers = {"Content-Type": "application/json"}
        if token:
            headers["Authorization"] = f"Bearer {token}"
        body = json.dumps(payload, ensure_ascii=False).encode() if payload is not None else None
        if media:
            headers["Content-Type"], body = media
        conn = http.client.HTTPConnection(url.hostname, url.port, timeout=12)
        try:
            conn.request(method, url.path + path, body, headers)
            response = conn.getresponse()
            raw = response.read()
            if response.status != expected:
                raise RuntimeError(f"{method} {path} returned {response.status}, expected {expected}")
            if expected >= 400:
                return None
            if path.endswith("/content"):
                return raw
            packet = json.loads(raw)
            if packet["code"] != "OK":
                raise RuntimeError(f"{method} {path} did not return OK")
            return packet["data"]
        finally:
            conn.close()

    password = secrets.token_hex(16)

    def user():
        account = "m04_" + secrets.token_hex(6)
        call("POST", "/auth/register", payload={"account": account, "password": password,
                                              "nickname": "M04 隔离测试账号"}, expected=201)
        return call("POST", "/auth/login", payload={"account": account, "password": password})["accessToken"]

    admin = call("POST", "/auth/login", payload={"account": os.environ["MOMENTS_ADMIN_ACCOUNT"],
                 "password": os.environ["MOMENTS_ADMIN_PASSWORD"]})["accessToken"]
    owner = user()
    voters = [user() for _ in range(5)]

    def approve(submission):
        entity_id = call("POST", "/campus-entities", owner, submission)["id"]
        path = f"/campus-entities/{entity_id}"
        call("GET", path, expected=404)
        review = f"/admin{path}/review"
        call("POST", review, voters[0], {"decision": "APPROVE"}, expected=403)
        call("POST", review, admin, {"decision": "APPROVE"})
        entry = call("GET", path)
        assert entry["id"] == entity_id and entry["rating"]["count"] == 0
        assert entry["rankingEligible"] is False
        return entity_id

    teacher_rows = json.loads(args.teachers.read_text())
    teacher_ids = [approve(teacher) for teacher in teacher_rows]
    print(f"学校公开教师条目 {len(teacher_ids)} 个，完成提审、待审核隐藏、批准公开与零评分检查", flush=True)

    png = test_png()
    boundary = "m04-" + secrets.token_hex(10)
    part = (f'--{boundary}\r\nContent-Disposition: form-data; name="file"; filename="fixture.png"\r\n'
            'Content-Type: image/png\r\n\r\n').encode()
    multipart = (f"multipart/form-data; boundary={boundary}", part + png + f"\r\n--{boundary}--\r\n".encode())
    media_id = call("POST", "/media", owner, media=multipart)["mediaId"]
    post_data = {"text": "M04 隔离环境生成的测试图片", "tags": ["联调"], "mediaIds": [media_id]}
    post_id = call("POST", "/posts", owner, post_data)["id"]
    image_path = f"/media/{media_id}/content"
    assert call("GET", image_path) == png
    dish = approve({"type": "DISH", "campus": "隔离测试校区", "cafeteria": "测试食堂", "floor": "1",
                    "name": "媒体联调验收样例", "imageUrl": "/api/v1" + image_path,
                    "locationDescription": "虚构测试位置"})
    print("生成 PNG 经真实上传、绑定发帖、公开读取、菜品提审及审核链路通过", flush=True)

    dish_path = f"/campus-entities/{dish}"
    for voter in voters:
        call("PUT", dish_path + "/rating", voter, {"score": 5})
    assoc = f"/posts/{post_id}/campus-entities/{dish}"
    call("PUT", assoc, owner)
    call("PUT", f"/posts/{post_id}/like", voters[0])
    ranks_path = "/rankings/campus?type=DISH&pageSize=50"
    assert any(row["entity"]["id"] == dish for row in call("GET", ranks_path)["items"])
    assert any(row["postId"] == post_id for row in call("GET", "/rankings/posts/weekly")["items"])

    def measure(index):
        start = time.perf_counter()
        voter = voters[(index // 4) % len(voters)]
        try:
            match index % 4:
                case 0:
                    assert any(row["postId"] == post_id for row in call("GET", "/rankings/posts/weekly")["items"])
                case 1:
                    assert any(row["entity"]["id"] == dish for row in call("GET", ranks_path)["items"])
                case 2:
                    assert call("PUT", dish_path + "/rating", voter, {"score": 4})["score"] == 4
                case 3:
                    assert call("PUT", dish_path + "/like", voter)["active"] is True
            return (time.perf_counter() - start) * 1000, None
        except (AssertionError, OSError, RuntimeError, ValueError, KeyError) as failure:
            return None, str(failure) or type(failure).__name__

    started = time.monotonic()
    with ThreadPoolExecutor(max_workers=args.concurrency) as pool:
        results = list(pool.map(measure, range(args.requests)))
    elapsed = time.monotonic() - started
    success = sorted(latency for latency, error in results if error is None)
    failures = Counter(error for _, error in results if error is not None)
    p95 = round(success[math.ceil(len(success) * .95) - 1], 2) if success else None
    print(json.dumps({"requests": args.requests, "workers": args.concurrency, "success": len(success),
                      "failures": dict(failures), "p95_ms": p95, "elapsed_s": round(elapsed, 2)}, ensure_ascii=False))
    call("DELETE", assoc, owner)
    assert call("GET", dish_path)["rating"]["count"] == 5
    print("负载后解除关联与对象详情读取成功，评分人数仍为 5", flush=True)
    if failures:
        raise SystemExit(1)


if __name__ == "__main__":
    main()
