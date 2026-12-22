#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""M06 第5周云端轻量验收：容量 1/5/20 并发报名、审核、拒绝、取消、截止与条件快照。"""
import concurrent.futures
import datetime as dt
import json
import math
import os
import secrets
import ssl
import sys
import time
import urllib.error
import urllib.parse
import urllib.request
from pathlib import Path

BASE_URL = os.environ.get("M06_CLOUD_BASE", "https://iz6zu9k0toofjez.tail68f89b.ts.net").rstrip("/")
EVIDENCE_DIR = Path(os.environ.get("M06_WEEK5_EVIDENCE_DIR", "tests/evidence/M06/week5-appointment")).resolve()
CLEANUP_FILE = EVIDENCE_DIR / "cloud-cleanup.json"
SSL_CONTEXT = ssl.create_default_context()


def now_iso(delta_seconds=0):
    value = dt.datetime.now(dt.timezone.utc) + dt.timedelta(seconds=delta_seconds)
    return value.replace(microsecond=0).isoformat().replace("+00:00", "Z")


def api(method, path, body=None, token=None, timeout=25):
    headers = {"Accept": "application/json"}
    if token:
        headers["Authorization"] = "Bearer " + token
    data = None
    if body is not None:
        headers["Content-Type"] = "application/json; charset=utf-8"
        data = json.dumps(body, ensure_ascii=False).encode("utf-8")
    request = urllib.request.Request(BASE_URL + path, data=data, headers=headers, method=method)
    started = time.perf_counter()
    status, raw, error_text = None, b"", None
    try:
        with urllib.request.urlopen(request, timeout=timeout, context=SSL_CONTEXT) as response:
            status, raw = response.status, response.read()
    except urllib.error.HTTPError as error:
        status, raw = error.code, error.read()
    except Exception as error:
        error_text = type(error).__name__ + ": " + str(error)[:200]
    elapsed_ms = round((time.perf_counter() - started) * 1000.0, 2)
    payload = {}
    if raw:
        try:
            payload = json.loads(raw.decode("utf-8"))
        except Exception:
            payload = {"code": "NON_JSON", "data": None, "message": raw[:200].decode("utf-8", "replace")}
    return {"status": status, "elapsedMs": elapsed_ms, "code": payload.get("code"),
            "message": payload.get("message"), "data": payload.get("data"), "error": error_text}


def expect_ok(result, label, allowed=(200, 201)):
    if result["status"] not in allowed or result.get("code") not in (None, "OK"):
        raise RuntimeError(f"{label} 失败: status={result['status']} code={result.get('code')} message={str(result.get('message'))[:160]} error={result.get('error')}")
    return result.get("data")


def p95(values):
    if not values:
        return 0.0
    ordered = sorted(values)
    return round(ordered[max(0, min(len(ordered) - 1, math.ceil(len(ordered) * 0.95) - 1))], 2)


def run_parallel(callables):
    with concurrent.futures.ThreadPoolExecutor(max_workers=min(32, len(callables))) as pool:
        return [f.result() for f in [pool.submit(fn) for fn in callables]]


def login(account, password, delay=0.0):
    if delay:
        time.sleep(delay)
    result = api("POST", "/api/v1/auth/login", {"account": account, "password": password})
    data = expect_ok(result, "login " + account, allowed=(200,))
    return data["accessToken"], data["user"]


def admin_login():
    account = os.environ.get("M06_ADMIN_ACCOUNT", "").strip()
    password = os.environ.get("M06_ADMIN_PASSWORD", "")
    if not account or not password:
        raise RuntimeError("缺少 M06_ADMIN_ACCOUNT / M06_ADMIN_PASSWORD")
    token, user = login(account, password)
    if user.get("role") != "ADMIN":
        raise RuntimeError("管理员账号角色不是 ADMIN")
    return token


def write_json(path, value):
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(json.dumps(value, ensure_ascii=False, indent=2), encoding="utf-8")


def write_capacity_csv(path, rows):
    fields = ["runId", "capacity", "postId", "appointmentId", "applicantCount", "signupSuccess",
              "signupExpectedReject", "signupP95Ms", "approvalSuccess", "approvalExpectedConflict",
              "approvalP95Ms", "approvedAfterRace", "remainingAfterRace", "duplicateRegistrationStatus",
              "duplicateApprovalStatus", "rejectedStatus", "itemInventoryBefore", "itemInventoryAfterReject",
              "negativeInventoryStatus", "remainingAfterCancel", "finalApproved", "finalRemaining", "finalStatusText"]
    lines = [",".join(fields)]
    for row in rows:
        vals = []
        for field in fields:
            value = "" if row.get(field) is None else str(row.get(field))
            if any(ch in value for ch in [",", "\"", "\n"]):
                value = "\"" + value.replace("\"", "\"\"") + "\""
            vals.append(value)
        lines.append(",".join(vals))
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text("\n".join(lines) + "\n", encoding="utf-8")


def create_activity_post(owner_token, run_id, capacity):
    text = f"[M06第5周][{run_id}][容量{capacity}] 云端并发验证测试活动，请勿真实报名。"
    post = expect_ok(api("POST", "/api/v1/posts", {"text": text, "mediaIds": [], "tags": ["M06压测"], "kind": "HELP_WANTED"}, owner_token), "创建动态")
    post_id = int(post["id"])
    appointment = expect_ok(api("POST", "/api/v1/appointments", {
        "postId": post_id, "kind": "HELP_WANTED", "publishAt": now_iso(-120), "deadline": now_iso(3600),
        "capacity": capacity, "allowedAccounts": [], "allowedUserIds": [], "conditionNote": f"runId={run_id}"
    }, owner_token), "创建预约")
    appointment_id = int(appointment["id"])
    inventory = expect_ok(api("POST", f"/api/v1/appointments/{appointment_id}/item-inventory-adjustments", {"delta": 3, "reason": f"runId={run_id} 初始测试物资"}, owner_token), "初始化物品库存")
    return post_id, appointment_id, inventory["quantity"]


def setup_accounts(run_id):
    accounts = [f"{run_id}_u{i:02d}" for i in range(26)]
    passwords = [f"M06-{secrets.token_urlsafe(10)}" for _ in accounts]
    user_ids = []
    for index, (account, password) in enumerate(zip(accounts, passwords)):
        if index:
            time.sleep(0.14)
        body = {"account": account, "password": password, "nickname": f"M06测试{index:02d}"}
        result = api("POST", "/api/v1/auth/register", body)
        if result["status"] == 429:
            time.sleep(1.1)
            result = api("POST", "/api/v1/auth/register", body)
        user_ids.append(int(expect_ok(result, "注册 " + account, allowed=(200, 201))["id"]))
    tokens = [login(account, password, delay=0.14 if index else 0.0)[0] for index, (account, password) in enumerate(zip(accounts, passwords))]
    return user_ids, tokens


def run_cleanup():
    cleanup = json.loads(CLEANUP_FILE.read_text(encoding="utf-8"))
    admin_token = admin_login()
    posts = [{"postId": pid, "result": api("DELETE", f"/api/v1/admin/posts/{pid}", token=admin_token)} for pid in cleanup.get("postIds", [])]
    users = [{"userId": uid, "result": api("DELETE", f"/api/v1/admin/users/{uid}", token=admin_token)} for uid in cleanup.get("userIds", [])]
    result = {"runId": cleanup.get("runId"), "cleanedAt": now_iso(),
              "posts": [{"postId": x["postId"], "status": x["result"]["status"]} for x in posts],
              "users": [{"userId": x["userId"], "status": x["result"]["status"]} for x in users]}
    write_json(EVIDENCE_DIR / "cloud-cleanup-result.json", result)
    print(json.dumps({"cleanup": "done", "runId": result["runId"], "posts": len(posts), "users": len(users)}, ensure_ascii=False))
    return result


def run_cloud_acceptance():
    EVIDENCE_DIR.mkdir(parents=True, exist_ok=True)
    run_id = os.environ.get("M06_RUN_ID") or ("m06w5_" + dt.datetime.now(dt.timezone.utc).strftime("%m%d%H%M%S") + "_" + secrets.token_hex(2))
    if len(run_id) + 3 > 32:
        raise RuntimeError("M06_RUN_ID 过长")
    admin_token = admin_login()
    created_posts, temp_posts, main_posts = [], [], []
    cleanup_doc = {"runId": run_id, "baseUrl": BASE_URL, "createdAt": now_iso(), "postIds": [], "userIds": [], "appointmentIds": []}
    result = {"runId": run_id, "generatedAt": now_iso(),
              "environment": {"baseUrl": BASE_URL, "sharedCloud": True, "mode": "真实公网 /api/v1 小规模并发验证", "mysql": "远端共享库（脚本不直连数据库）", "loadGenerator": "成员电脑 Python 客户端并发"},
              "capacityScenarios": [], "checks": {},
              "limitations": ["未采集服务器 CPU/内存/数据库锁等待；仅记录客户端延迟和业务一致性。", "3 条主活动帖暂时保留供小程序人工检查，检查后运行 --cleanup 清理。"]}
    try:
        user_ids, tokens = setup_accounts(run_id)
        cleanup_doc["userIds"] = user_ids
        owner_token, applicant_tokens = tokens[0], tokens[1:]
        print(json.dumps({"runId": run_id, "accounts": len(user_ids), "ownerUserId": user_ids[0]}, ensure_ascii=False))
        user_query = expect_ok(api("GET", "/api/v1/admin/users?" + urllib.parse.urlencode({"keyword": run_id, "page": 1, "pageSize": 50}), token=admin_token), "管理员查询合成账号")
        result["adminUsers"] = {"total": user_query.get("total"), "returned": len(user_query.get("items", []))}

        for capacity, applicant_count in [(1, 6), (5, 10), (20, 25)]:
            post_id, appointment_id, inventory = create_activity_post(owner_token, run_id, capacity)
            created_posts.append(post_id); main_posts.append({"capacity": capacity, "postId": post_id, "appointmentId": appointment_id})
            cleanup_doc["postIds"].append(post_id); cleanup_doc["appointmentIds"].append(appointment_id)
            signup_results = run_parallel([lambda i=i: api("POST", f"/api/v1/appointments/{appointment_id}/registrations", {"applicantNote": f"runId={run_id}; 合成申请 {i}"}, applicant_tokens[i]) for i in range(applicant_count)])
            signup_ok = [r for r in signup_results if r["status"] in (200, 201) and r.get("code") == "OK"]
            if len(signup_ok) != applicant_count:
                raise RuntimeError(f"容量{capacity}并发报名异常: {[r['status'] for r in signup_results]}")
            registration_ids = [int(r["data"]["id"]) for r in signup_ok]
            duplicate_registration = api("POST", f"/api/v1/appointments/{appointment_id}/registrations", {"applicantNote": "duplicate"}, applicant_tokens[0])
            approve_results = run_parallel([lambda rid=rid: api("PATCH", f"/api/v1/appointments/{appointment_id}/registrations/{rid}", {"action": "APPROVE"}, owner_token) for rid in registration_ids])
            approve_ok = [r for r in approve_results if r["status"] == 200 and r.get("code") == "OK"]
            approve_conflict = [r for r in approve_results if r["status"] == 409]
            if len(approve_ok) != capacity or len(approve_conflict) != applicant_count - capacity or len(approve_ok) + len(approve_conflict) != applicant_count:
                raise RuntimeError(f"容量{capacity}并发审核异常: ok={len(approve_ok)} conflict={len(approve_conflict)}")
            approved_ids = [int(r["data"]["id"]) for r in approve_ok]
            pending_ids = [registration_ids[i] for i, r in enumerate(approve_results) if r["status"] == 409]
            duplicate_approval = api("PATCH", f"/api/v1/appointments/{appointment_id}/registrations/{approved_ids[0]}", {"action": "APPROVE"}, owner_token)
            reject_target = pending_ids.pop(0)
            reject_result = api("PATCH", f"/api/v1/appointments/{appointment_id}/registrations/{reject_target}", {"action": "REJECT"}, owner_token)
            detail_reject = expect_ok(api("GET", f"/api/v1/appointments/{appointment_id}", token=owner_token), "拒绝后详情")
            item_logs = expect_ok(api("GET", f"/api/v1/appointments/{appointment_id}/item-inventory-adjustments?page=1&pageSize=10", token=owner_token), "库存流水")
            negative_inventory = api("POST", f"/api/v1/appointments/{appointment_id}/item-inventory-adjustments", {"delta": -4, "reason": f"runId={run_id} 超扣"}, owner_token)
            detail_negative = expect_ok(api("GET", f"/api/v1/appointments/{appointment_id}", token=owner_token), "超扣后详情")
            cancel_result = api("DELETE", f"/api/v1/appointments/{appointment_id}/registrations/{approved_ids[0]}", token=owner_token)
            detail_cancel = expect_ok(api("GET", f"/api/v1/appointments/{appointment_id}", token=owner_token), "取消后详情")
            refill_result = api("PATCH", f"/api/v1/appointments/{appointment_id}/registrations/{pending_ids[0]}", {"action": "APPROVE"}, owner_token) if capacity != 20 and pending_ids else None
            final_detail = expect_ok(api("GET", f"/api/v1/appointments/{appointment_id}", token=owner_token), "最终详情")
            row = {"runId": run_id + "-CAP-" + str(capacity), "capacity": capacity, "postId": post_id, "appointmentId": appointment_id,
                   "applicantCount": applicant_count, "signupSuccess": len(signup_ok), "signupExpectedReject": 0, "signupP95Ms": p95([r["elapsedMs"] for r in signup_results]),
                   "approvalSuccess": len(approve_ok), "approvalExpectedConflict": len(approve_conflict), "approvalP95Ms": p95([r["elapsedMs"] for r in approve_results]),
                   "approvedAfterRace": detail_reject.get("approvedCount"), "remainingAfterRace": detail_reject.get("remainingCount"), "businessStatusAfterRace": detail_reject.get("businessStatus"),
                   "duplicateRegistrationStatus": duplicate_registration["status"], "duplicateApprovalStatus": duplicate_approval["status"], "rejectedStatus": reject_result["status"],
                   "itemInventoryBefore": inventory, "itemInventoryAfterReject": detail_reject.get("itemInventory"), "itemInventoryLogsAfterReject": item_logs.get("total"),
                   "negativeInventoryStatus": negative_inventory["status"], "itemInventoryAfterNegative": detail_negative.get("itemInventory"),
                   "remainingAfterReject": detail_reject.get("remainingCount"), "cancelApprovedStatus": cancel_result["status"], "remainingAfterCancel": detail_cancel.get("remainingCount"),
                   "businessStatusAfterCancel": detail_cancel.get("businessStatus"), "refillApprovedStatus": None if refill_result is None else refill_result["status"],
                   "finalApproved": final_detail.get("approvedCount"), "finalRemaining": final_detail.get("remainingCount"), "finalBusinessStatus": final_detail.get("businessStatus"), "finalStatusText": final_detail.get("statusText")}
            row["invariantsOk"] = (row["finalApproved"] <= capacity and row["finalRemaining"] >= 0 and row["itemInventoryAfterReject"] == inventory and row["itemInventoryAfterNegative"] == inventory
                                   and row["duplicateRegistrationStatus"] == 409 and row["duplicateApprovalStatus"] == 409 and row["rejectedStatus"] == 200 and row["negativeInventoryStatus"] == 409
                                   and row["finalRemaining"] == (1 if capacity == 20 else 0))
            if not row["invariantsOk"]:
                raise RuntimeError("容量范围不一致: " + json.dumps(row, ensure_ascii=False))
            result["capacityScenarios"].append(row)
            print(json.dumps({"capacity": capacity, "postId": post_id, "appointmentId": appointment_id, "finalRemaining": row["finalRemaining"], "finalStatus": row["finalBusinessStatus"]}, ensure_ascii=False))

        deadline_post, deadline_appointment, _ = create_activity_post(owner_token, run_id, 2)
        temp_posts.append(deadline_post)
        expired = api("PATCH", f"/api/v1/appointments/{deadline_appointment}", {"deadline": now_iso(-60), "publishAt": now_iso(-7200)}, owner_token)
        if expired["status"] != 200:
            raise RuntimeError(f"临时预约截止失败: {expired['status']} {expired.get('message')}")
        deadline_register = api("POST", f"/api/v1/appointments/{deadline_appointment}/registrations", {"applicantNote": "截止后不应成功"}, applicant_tokens[0])
        deadline_detail = expect_ok(api("GET", f"/api/v1/appointments/{deadline_appointment}", token=owner_token), "截止后详情")
        result["deadline"] = {"postId": deadline_post, "appointmentId": deadline_appointment, "registrationStatus": deadline_register["status"], "businessStatus": deadline_detail.get("businessStatus"), "approvedCount": deadline_detail.get("approvedCount"), "remainingCount": deadline_detail.get("remainingCount")}
        if deadline_register["status"] != 409:
            raise RuntimeError("截止后报名没有被拒绝")

        condition_post = expect_ok(api("POST", "/api/v1/posts", {"text": f"[M06第5周][{run_id}][条件快照] 临时验证，请勿真实报名。", "mediaIds": [], "tags": ["M06压测"], "kind": "HELP_WANTED"}, owner_token), "创建条件测试动态")["id"]
        condition_appointment = expect_ok(api("POST", "/api/v1/appointments", {"postId": int(condition_post), "kind": "HELP_WANTED", "publishAt": now_iso(-120), "deadline": now_iso(3600), "capacity": 30, "allowedAccounts": [run_id + "_u01"], "allowedUserIds": [], "conditionNote": f"runId={run_id};old-condition"}, owner_token), "创建条件测试预约")["id"]
        temp_posts.append(int(condition_post))
        actions = [lambda: api("PATCH", f"/api/v1/appointments/{condition_appointment}", {"allowedAccounts": [run_id + "_u02"], "conditionNote": f"runId={run_id};new-condition"}, owner_token)]
        actions += [lambda i=i: api("POST", f"/api/v1/appointments/{condition_appointment}/registrations", {"applicantNote": f"runId={run_id}; snapshot {i}"}, applicant_tokens[i]) for i in range(10)]
        race_results = run_parallel(actions)
        if race_results[0]["status"] != 200 or any(r["status"] not in (200, 201) for r in race_results[1:]):
            raise RuntimeError("条件并发状态异常: " + json.dumps([r["status"] for r in race_results]))
        condition_regs = expect_ok(api("GET", f"/api/v1/appointments/{condition_appointment}/registrations?page=1&pageSize=50", token=owner_token), "条件快照查询")
        old_count = new_count = mismatch = 0
        for item in condition_regs.get("items", []):
            version = item.get("conditionVersion"); note = (item.get("submittedConditions") or {}).get("conditionNote") or ""
            if version == 1 and note.endswith("old-condition"): old_count += 1
            elif version == 2 and note.endswith("new-condition"): new_count += 1
            else: mismatch += 1
        result["conditionUpdateRace"] = {"appointmentId": int(condition_appointment), "registrations": len(condition_regs.get("items", [])), "oldVersionSnapshots": old_count, "newVersionSnapshots": new_count, "mismatchedSnapshots": mismatch}
        if mismatch or old_count + new_count != 10:
            raise RuntimeError("条件快照不一致: " + json.dumps(result["conditionUpdateRace"], ensure_ascii=False))

        admin_posts = expect_ok(api("GET", "/api/v1/admin/posts?" + urllib.parse.urlencode({"keyword": run_id, "page": 1, "pageSize": 50}), token=admin_token), "管理员查询主帖")
        admin_ids = {int(item["id"]) for item in admin_posts.get("items", [])}
        result["adminCrossCheck"] = {"expectedPostIds": [x["postId"] for x in main_posts], "foundPostIds": sorted(admin_ids & {x["postId"] for x in main_posts}), "matched": all(x["postId"] in admin_ids for x in main_posts)}
        if not result["adminCrossCheck"]["matched"]:
            raise RuntimeError("管理员端未查到全部主活动帖")
        for post_id in temp_posts:
            api("DELETE", f"/api/v1/admin/posts/{post_id}", token=admin_token)
        result["checks"] = {
            "capacity1_5_20ConcurrentNoOversell": True,
            "duplicateRegistrationRejected409": all(r["duplicateRegistrationStatus"] == 409 for r in result["capacityScenarios"]),
            "duplicateApprovalRejected409": all(r["duplicateApprovalStatus"] == 409 for r in result["capacityScenarios"]),
            "rejectKeepsInventoryAndCapacity": all(r["rejectedStatus"] == 200 and r["itemInventoryAfterReject"] == r["itemInventoryBefore"] for r in result["capacityScenarios"]),
            "negativeInventoryRejected409": all(r["negativeInventoryStatus"] == 409 for r in result["capacityScenarios"]),
            "deadlineBlocksRegistration409": result["deadline"]["registrationStatus"] == 409,
            "conditionSnapshotsMatchVersion": mismatch == 0,
            "adminFindsSameMainPostIds": result["adminCrossCheck"]["matched"]}
        result["keptMainPosts"] = main_posts
        result["cleanup"] = {"pendingUserInspection": True, "cleanupFile": "cloud-cleanup.json", "command": "python tests/scripts/m06_week5_cloud.py --cleanup"}
        write_json(EVIDENCE_DIR / "cloud-results.json", result)
        write_json(CLEANUP_FILE, cleanup_doc)
        write_capacity_csv(EVIDENCE_DIR / "cloud-capacity-reconciliation.csv", result["capacityScenarios"])
        print(json.dumps({"status": "completed", "runId": run_id, "keptPosts": main_posts, "cloudResults": str(EVIDENCE_DIR / "cloud-results.json")}, ensure_ascii=False))
        return result
    except Exception as error:
        try:
            for post_id in set(created_posts + temp_posts):
                api("DELETE", f"/api/v1/admin/posts/{post_id}", token=admin_token)
            for user_id in cleanup_doc.get("userIds", []):
                api("DELETE", f"/api/v1/admin/users/{user_id}", token=admin_token)
        except Exception:
            pass
        result["error"] = str(error)[:500]
        write_json(EVIDENCE_DIR / "cloud-results.json", result)
        raise


if __name__ == "__main__":
    if "--cleanup" in sys.argv:
        run_cleanup()
    else:
        run_cloud_acceptance()
