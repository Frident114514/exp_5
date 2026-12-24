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
from urllib.parse import quote, urlsplit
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


def upload_image(call, owner):
    png = test_png()
    boundary = "m04-" + secrets.token_hex(10)
    part = (f'--{boundary}\r\nContent-Disposition: form-data; name="file"; filename="fixture.png"\r\n'
            'Content-Type: image/png\r\n\r\n').encode()
    multipart = (f"multipart/form-data; boundary={boundary}", part + png + f"\r\n--{boundary}--\r\n".encode())
    media_id = call("POST", "/media", owner, media=multipart)["mediaId"]
    return media_id


def upload_fixture(call, owner):
    media_id = upload_image(call, owner)
    png = test_png()
    post_data = {"text": "M04 隔离环境生成的测试图片", "tags": ["联调"], "mediaIds": [media_id]}
    post_id = call("POST", "/posts", owner, post_data)["id"]
    image_path = f"/media/{media_id}/content"
    assert call("GET", image_path) == png
    return post_id, image_path


def verify_week4(call, user, admin, owner, voters, approve):
    """One isolated database per batch. Drop the disposable container to clean up."""
    voters.extend(user() for _ in range(6))
    post_id, image = upload_fixture(call, owner)
    path = f"/posts/{post_id}"
    words = "/admin/sensitive-words"
    voter = voters[0]
    call("GET", words, expected=401)
    call("GET", words, voter, expected=403)
    assert call("GET", words, admin)["total"] == 0
    word = call("POST", words, admin, {"word": "M04测试词", "enabled": True}, expected=201)
    resource = f"{words}/{word['id']}"
    call("POST", words, admin, {"word": "ｍ04测试词"}, expected=409)
    blocked = {"text": "m04测试词", "tags": [], "mediaIds": []}
    call("POST", "/posts", owner, blocked, expected=400)
    comment = {"content": "m04测试词"}
    call("POST", path + "/comments", voter, comment, expected=400)
    call("DELETE", resource, admin)
    call("POST", path + "/comments", voter, comment)
    call("POST", "/posts", owner, blocked)
    call("PUT", path + "/like", voter)
    for score in (1, 4, 4):
        call("PUT", path + "/rating", voter, {"score": score})
    detail = call("GET", path, voter)
    feed = next(row for row in call("GET", "/posts", voter)["items"] if row["id"] == post_id)
    for key, value in dict(liked=True, myRating=4, likeCount=1, commentCount=1,
                           rating={"average": 4, "count": 1}).items():
        assert detail[key] == feed[key] == value, key
    print("列表与详情一致", post_id, "点赞1 评论1 评分4/1人")
    call("DELETE", path + "/like", voter)

    # One account performs the requested 3+3 votes and three post/search pairs.
    for keyword in ("晨跑", "自习", "社团"):
        created = call("POST", "/posts", voter, {"text": "M04隔离 " + keyword, "tags": [keyword], "mediaIds": []})
        results = call("GET", "/search/natural?q=" + quote(keyword), voter)["items"]
        assert results and keyword in json.dumps(results, ensure_ascii=False)
        print("虚拟账号发帖", created["id"], "检索", keyword, "命中", len(results))

    for kind in ("DISH", "TEACHER"):
        ids = []
        for n in range(12):
            name = ("Z", "A", "A")[n] if n < 3 else str(n)
            data = dict(type=kind, name="M04隔离" + name)
            if kind == "DISH":
                data.update(campus="测试校区", cafeteria="测试食堂", floor=str(n + 1),
                            imageUrl=f"/api/v1/media/{upload_image(call, owner)}/content", locationDescription="虚拟位置")
            else:
                data.update(department=f"测试院系{n}")
            if n >= 10:
                pending = call("POST", "/campus-entities", owner, data)["id"]
                if n == 11:
                    call("POST", f"/admin/campus-entities/{pending}/review", admin,
                         {"decision": "REJECT", "reason": "隔离验收"})
                continue
            entity = approve(data)
            ids.append(entity)
            target = f"/campus-entities/{entity}"
            for actor in voters[1:5]:
                call("PUT", target + "/rating", actor, {"score": 4})
            entry = call("GET", target)
            assert not entry["rankingEligible"] and entry["rankingHint"] == "评价人数不足，暂未入榜"
            if n < 3:
                call("PUT", target + "/rating", voter, {"score": 4})
                assert call("GET", target)["rankingEligible"]
        ranks = "/rankings/campus?type=" + kind
        for direction in ("RED", "BLACK"):
            rows = call("GET", ranks + "&direction=" + direction)["items"]
            assert [r["entity"]["id"] for r in rows] == [ids[1], ids[2], ids[0]]
        like = f"/campus-entities/{ids[0]}/like"
        call("PUT", like, voter)
        assert call("GET", ranks)["items"][0]["entity"]["id"] == ids[0]
        call("DELETE", like, voter)
        assert call("GET", ranks)["items"][0]["entity"]["id"] == ids[1]
        print(kind, "12条，10公开/1待审/1驳回，五人达标", ids[:3], "四人未达标7条，同分同名及撤赞换位通过")

    candidates = []
    for n in range(35):
        data = {"text": f"M04隔离候选{34-n:02d}", "tags": [], "mediaIds": []}
        post = call("POST", "/posts", owner, data)["id"]
        if n < 15:
            candidates.append(post)
            call("PUT", f"/posts/{post}/rating", voter, {"score": 1 if n == 0 else 5})
    weekly = call("GET", "/rankings/posts/weekly")["items"]
    assert len(weekly) == 10
    assert [item["postId"] for item in weekly] == [post_id, *candidates[::-1][:9]]
    print("12普通账号+1管理员，40动态，热帖前十", [item["postId"] for item in weekly])


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("base", help="Local disposable service, ending in /api/v1")
    parser.add_argument("teachers", type=Path, nargs="?")
    parser.add_argument("--week4", action="store_true", help="Run synthetic fixtures on a fresh disposable database")
    parser.add_argument("--requests", type=int, default=10_000)
    parser.add_argument("--concurrency", type=int, default=32)
    args = parser.parse_args()
    if not args.week4 and not args.teachers:
        parser.error("Supply teachers or --week4")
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
            if args.week4 and (path.startswith("/admin/sensitive-words") or response.status >= 400):
                packet = json.loads(raw)
                print(method, path, response.status, packet["code"], packet.get("message", ""))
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
    if args.week4 and call("GET", "/posts")["total"]:
        parser.error("Week 4 requires an empty disposable environment")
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

    if args.week4:
        verify_week4(call, user, admin, owner, voters, approve)
        return

    teacher_rows = json.loads(args.teachers.read_text())
    teacher_ids = [approve(teacher) for teacher in teacher_rows]
    print(f"学校公开教师条目 {len(teacher_ids)} 个，完成提审、待审核隐藏、批准公开与零评分检查", flush=True)

    post_id, _ = upload_fixture(call, owner)
    image_path = f"/media/{upload_image(call, owner)}/content"
    dish = approve({"type": "DISH", "campus": "隔离测试校区", "cafeteria": "测试食堂", "floor": "1",
                    "name": "媒体联调验收样例", "imageUrl": "/api/v1" + image_path,
                    "locationDescription": "虚构测试位置"})
    assert call("GET", image_path) == test_png()
    print("菜品独立上传、提审、审核与公开读取通过", flush=True)

    dish_path = f"/campus-entities/{dish}"
    for voter in voters:
        call("PUT", dish_path + "/rating", voter, {"score": 5})
    assoc = f"/posts/{post_id}/campus-entities/{dish}"
    call("PUT", assoc, owner, expected=400)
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
    assert call("GET", dish_path)["rating"]["count"] == 5
    print("负载后对象详情读取成功，评分人数仍为 5", flush=True)
    if failures:
        raise SystemExit(1)


if __name__ == "__main__":
    main()
