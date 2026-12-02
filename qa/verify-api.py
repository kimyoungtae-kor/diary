"""Exercise the PDS prototype over HTTP against a fresh, disposable loopback database."""

import argparse
from concurrent.futures import ThreadPoolExecutor
from datetime import datetime, timedelta, timezone
import json
from pathlib import Path
import sys
from threading import Barrier
from urllib.error import HTTPError
from urllib.parse import urlencode, urlsplit
from urllib.request import HTTPRedirectHandler, ProxyHandler, Request, build_opener
from uuid import uuid4


SEOUL = timezone(timedelta(hours=9))
FIXTURE = "[QA 합성]"
METRIC_KEYS = (
    "planned", "completed", "overdue", "blocked", "estimatedMinutes",
    "actualMinutes", "differenceMinutes",
)


class NoRedirect(HTTPRedirectHandler):
    def redirect_request(self, req, fp, code, msg, headers, newurl):
        return None


def require(condition, description):
    if not condition:
        raise AssertionError(description)


def report(description):
    print(f"PASS {description}", flush=True)


class Diary:
    def __init__(self, base_url):
        parts = urlsplit(base_url)
        require(parts.scheme == "http" and parts.hostname == "127.0.0.1"
                and parts.port and not parts.username and not parts.password
                and parts.path in ("", "/") and not parts.query and not parts.fragment,
                "Provide an explicit http://127.0.0.1:PORT address.")
        self.base_url = base_url.rstrip("/")

    def request(self, method, path, body=None, expected=(200,), query=None):
        opener = build_opener(ProxyHandler({}), NoRedirect())
        url = self.base_url + path + ("?" + urlencode(query) if query else "")
        data = None if body is None else json.dumps(body, ensure_ascii=False).encode()
        req = Request(url, data=data, method=method, headers={
            "Accept": "application/json",
            "Content-Type": "application/json; charset=utf-8",
        })
        try:
            response = opener.open(req, timeout=8)
        except HTTPError as error:
            response = error
        with response:
            require(response.code in expected,
                    f"{method} {path} returned HTTP {response.code}; expected {expected}.")
            raw = response.read()
            return (json.loads(raw) if raw else None, response.headers)

    def get(self, path, query=None):
        return self.request("GET", path, query=query)[0]

    def create(self, path, body):
        return self.request("POST", path, body, expected=(201,))[0]

    def update(self, path, body):
        return self.request("PUT", path, body)[0]

    def post(self, path, body, expected=(200,)):
        return self.request("POST", path, body, expected=expected)[0]

    def delete(self, path):
        self.request("DELETE", path, expected=(204,))

    def export(self):
        data, headers = self.request("GET", "/api/export")
        disposition = headers.get("Content-Disposition", "").lower()
        require("attachment" in disposition and ".json" in disposition,
                "Exporter did not offer one JSON attachment.")
        require(data["timezone"] == "Asia/Seoul", "Export omitted the dashboard timezone.")
        return data


def ids(rows):
    return [row["id"] for row in rows]


def same_fields(actual, expected, description):
    require(all(actual.get(key) == value for key, value in expected.items()), description)


def assert_metrics(data, expected):
    same_fields(data, dict(zip(METRIC_KEYS, expected)), "Review aggregates did not match the fixture.")


def assert_evidence(data, expected_tasks, expected_logs, completed, overdue, blocked):
    evidence = data["evidence"]
    for metric, expected_ids in {
        "planned": expected_tasks, "completed": completed, "overdue": overdue,
        "blocked": blocked, "estimatedMinutes": expected_tasks, "actualMinutes": expected_logs,
    }.items():
        records = ids(evidence[metric])
        require(len(records) == len(expected_ids) and set(records) == set(expected_ids),
                f"Evidence for {metric} does not match its aggregate.")
    require(set(ids(evidence["differenceMinutes"]["tasks"])) == set(expected_tasks)
            and set(ids(evidence["differenceMinutes"]["executions"])) == set(expected_logs),
            "Time difference evidence did not include both sums.")


def validate_after_restart(api, snapshot):
    plan_id = snapshot["plan"]["id"]
    path = f"/api/plans/{plan_id}"
    require(snapshot["plan"]["title"].startswith(FIXTURE), "Expected a QA snapshot.")
    require(api.get(path) == snapshot["plan"], "Stored plan changed after restart.")
    require(api.get(f"{path}/revisions") == snapshot["revisions"], "Revision history changed after restart.")
    require(api.get(f"{path}/tasks") == snapshot["tasks"], "Stored tasks changed after restart.")
    require(api.get(f"{path}/executions") == snapshot["executions"], "Stored execution logs changed after restart.")
    require(api.get(f"{path}/reviews") == snapshot["reviews"], "Stored review changed after restart.")
    require(api.get(f"/api/plans/{snapshot['followup']['id']}") == snapshot["followup"],
            "Stored follow-up changed after restart.")
    data = api.export()
    require(snapshot["plan"]["id"] in ids(data["plans"]), "Persisted plan was omitted from export.")
    report("restart persistence: IDs, dates, minutes, and links match recorded responses")


def verify(api):
    require(api.get("/api/plans") == [], "Writes require a fresh database with an empty plan list.")
    today = datetime.now(SEOUL).date()
    yesterday = (today - timedelta(days=1)).isoformat()
    tomorrow = (today + timedelta(days=1)).isoformat()
    first = {
        "title": f"{FIXTURE} 데이터베이스 연결 연습", "startDate": (today - timedelta(days=7)).isoformat(),
        "endDate": (today + timedelta(days=7)).isoformat(), "priority": "MEDIUM",
        "successCriteria": "계획, 실행, 회고 연결", "estimatedMinutes": 180,
    }
    plan = api.create("/api/plans", first)
    pid = plan["id"]
    path = f"/api/plans/{pid}"
    amended = {**first, "title": first["title"] + " 수정", "priority": "HIGH", "estimatedMinutes": 200}
    updated = api.update(path, amended)
    require(updated["id"] == pid and api.get(path) == updated, "Plan ID or update was not persisted.")
    same_fields(updated, amended, "Plan fields had unexpected values.")
    revisions = {row["version"]: row for row in api.get(f"{path}/revisions")}
    require(set(revisions) == {1, 2}, "Plan revision 1 or 2 is missing.")
    same_fields(revisions[1], first, "Initial plan fields were overwritten.")
    same_fields(revisions[2], amended, "Revision 2 did not capture edited fields.")
    report("plan create/update, fixed ID, original and latest revisions")

    def task(title, due_date, priority, duration, tags, notes=""):
        return api.create(f"{path}/tasks", {
            "title": f"{FIXTURE} {title}", "notes": notes, "dueDate": due_date,
            "priority": priority, "estimatedMinutes": duration, "tags": tags,
        })

    second = task("흐름점검", yesterday, "MEDIUM", 30, ["연습"])
    primary = task("시작점검", yesterday, "HIGH", 60, ["실습"])
    today_task = task("오늘마감", today.isoformat(), "MEDIUM", 45, ["실습"], "<b>그대로 표시</b>")
    future1 = task("후속점검 A", tomorrow, "LOW", 20, ["연습"])
    future2 = task("후속점검 B", tomorrow, "LOW", 15, ["연습"])
    trash = task("삭제 검사용", yesterday, "HIGH", 100, ["정리"])
    api.delete(f"/api/tasks/{trash['id']}")
    edited = {key: second[key] for key in ("title", "notes", "dueDate", "priority", "estimatedMinutes", "tags")}
    edited.update(title=f"{FIXTURE} 변경된 흐름점검", notes="보조 검색 키워드", tags=["정리"])
    second = api.update(f"/api/tasks/{second['id']}", edited)
    same_fields(second, edited, "Task update did not round trip.")
    active = [primary["id"], second["id"], today_task["id"], future1["id"], future2["id"]]
    tasks = api.get(f"{path}/tasks")
    require(ids(tasks) == active, "Stable order must be due date, priority, then ID.")
    require(ids(api.get(f"{path}/tasks", {"q": "변경된"})) == [second["id"]], "Task search did not find the edit.")
    require(ids(api.get(f"{path}/tasks", {"tag": "실습"})) == [primary["id"], today_task["id"]],
            "Task tag filter returned unexpected rows.")
    require(ids(api.get(f"{path}/tasks", {"priority": "HIGH"})) == [primary["id"]],
            "Priority filter kept an unexpected row.")
    require(tasks[2]["notes"] == "<b>그대로 표시</b>", "Plain markup text did not round trip.")
    report("task CRUD, filtering, deterministic order, literal text, and removed-task exclusion")

    executions = []
    start = datetime.combine(today - timedelta(days=1), datetime.min.time(), SEOUL)
    for i, (item, actual, blocker) in enumerate([
        (primary, 40, "합성 기록: 준비 지연"), (primary, 35, "합성 기록: 준비 보완"),
        (second, 20, ""), (today_task, 15, "합성 기록: 준비가 더 필요함"),
    ]):
        began = start + timedelta(hours=i)
        ended = began + timedelta(minutes=actual + 2)
        payload = {"startedAt": began.isoformat(), "endedAt": ended.isoformat(),
                   "actualMinutes": actual, "blocker": blocker}
        log = api.create(f"/api/tasks/{item['id']}/executions", payload)
        require(log["taskId"] == item["id"] and log["actualMinutes"] == actual
                and (log.get("blocker") or "") == blocker, "Execution fields were not persisted.")
        for key, instant in (("startedAt", began), ("endedAt", ended)):
            value = datetime.fromisoformat(log[key])
            require(value == instant and value.utcoffset() == timedelta(0),
                    "Execution timestamp was not serialized in UTC.")
        executions.append(log["id"])
    require(set(ids(api.get(f"{path}/executions"))) == set(executions), "Execution list omitted a record.")
    require(api.get(path) == updated, "Saving execution rewrote the planned data.")
    report("four execution rows, UTC instants, minutes, blockers, and plan preservation")

    summary_path = f"{path}/summary"
    before = api.get(summary_path)
    require(before["today"] == today.isoformat(), "Server summary date does not match Seoul today.")
    assert_metrics(before, (5, 0, 2, 2, 170, 110, -60))
    blocked = [primary["id"], today_task["id"]]
    assert_evidence(before, active, executions, [], [primary["id"], second["id"]], blocked)
    for reco in before["recommendations"]:
        require(reco["title"] and reco["reason"] and reco["suggestion"]
                and reco["metric"] in before["evidence"], "Recommendation omitted its evidence reference.")
    require(before["recommendations"], "Fixture with delays and blockers must generate a suggestion.")
    scoped = api.get(summary_path, {"from": yesterday, "to": yesterday})
    assert_metrics(scoped, (2, 0, 2, 1, 90, 95, 5))
    assert_evidence(scoped, active[:2], executions[:3], [], active[:2], [primary["id"]])
    empty = api.get(summary_path, {"from": first["startDate"], "to": first["startDate"]})
    assert_metrics(empty, (0, 0, 0, 0, 0, 0, 0))
    assert_evidence(empty, [], [], [], [], [])
    report("Seoul date boundary, deduplicated blockers, date filters, empty sums, and recommendation evidence")

    item = f"/api/tasks/{primary['id']}"
    initial_request = {"requestKey": str(uuid4()), "completionCycle": primary["completionCycle"]}
    barrier = Barrier(2, timeout=8)

    def complete_together():
        barrier.wait()
        return api.post(f"{item}/complete", initial_request)

    with ThreadPoolExecutor(max_workers=2) as pool:
        submitted = [pool.submit(complete_together) for _ in range(2)]
        for future in submitted:
            require(future.result()["status"] == "COMPLETED", "Concurrent duplicate did not report completion.")
    different_key = {**initial_request, "requestKey": str(uuid4())}
    api.post(f"{item}/complete", different_key)
    completed = api.get(summary_path)
    assert_metrics(completed, (5, 1, 1, 2, 170, 110, -60))
    assert_evidence(completed, active, executions, [primary["id"]], [second["id"]], blocked)
    require(ids(api.get(f"{path}/tasks", {"status": "COMPLETED"})) == [primary["id"]],
            "State filter omitted the completed task.")

    def completions():
        return [row for row in api.export()["taskCompletions"] if row["taskId"] == primary["id"]]

    require(len(completions()) == 1, "Database exported duplicate completion events.")
    reopened = api.post(f"{item}/reopen", {"completionCycle": primary["completionCycle"]})
    require(reopened["status"] == "IN_PROGRESS" and reopened["completionCycle"] == primary["completionCycle"] + 1,
            "Reopen did not begin a new completion cycle.")
    api.post(f"{item}/complete", initial_request)
    api.post(f"{item}/complete", {**initial_request, "requestKey": str(uuid4())}, expected=(409,))
    assert_metrics(api.get(summary_path), (5, 0, 2, 2, 170, 110, -60))
    require(len(completions()) == 1, "Reopen or stale retry created another completion event.")
    api.post(f"{item}/complete", {"requestKey": str(uuid4()), "completionCycle": reopened["completionCycle"]})
    assert_metrics(api.get(summary_path), (5, 1, 1, 2, 170, 110, -60))
    require(len(completions()) == 2, "Legitimate new completion was not stored in its own cycle.")
    report("concurrent completion, +1 count, reopen, stale replay, and a new completion cycle")

    improvement = "합성 기록: 준비 시간과 실습 시간을 따로 계획하기"
    saved_review = api.create(f"{path}/reviews", {
        "fromDate": yesterday, "toDate": tomorrow, "reflection": "합성 기록으로 근거를 확인함",
        "improvement": improvement,
    })
    require(saved_review["planId"] == pid and saved_review["improvement"] == improvement,
            "Review was not linked to the source plan.")
    followup = api.create("/api/plans", {
        **first, "title": f"{FIXTURE} 다음 계획", "sourceReviewId": saved_review["id"],
        "startDate": (today + timedelta(days=8)).isoformat(),
        "endDate": (today + timedelta(days=15)).isoformat(),
    })
    require(followup["sourceReviewId"] == saved_review["id"]
            and followup["carriedImprovement"] == improvement, "Follow-up did not carry the review improvement.")
    reviews = api.get(f"{path}/reviews")
    require(len(reviews) == 1 and reviews[0]["followupPlanId"] == followup["id"],
            "The review could not navigate back to its follow-up plan.")
    exported = api.export()
    export_tables = ("plans", "planRevisions", "tasks", "taskTags", "executionLogs",
                     "taskCompletions", "reviews", "reviewFollowups")
    require(all(key in exported and isinstance(exported[key], list) and exported[key] for key in export_tables),
            "Single-file export omitted persistent diary records.")
    require(set(ids(exported["plans"])) == {pid, followup["id"]}
            and set(ids(exported["executionLogs"])) == set(executions), "Export data IDs differ from UI API.")
    require(set(active + [trash["id"]]) == set(ids(exported["tasks"])), "Export omitted an archived task.")
    report("review persistence, linked next plan, and one complete JSON export")

    return {"plan": api.get(path), "revisions": api.get(f"{path}/revisions"),
            "tasks": api.get(f"{path}/tasks"), "executions": api.get(f"{path}/executions"),
            "reviews": api.get(f"{path}/reviews"), "followup": api.get(f"/api/plans/{followup['id']}")}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--base-url", required=True, help="Explicit disposable server URL, http://127.0.0.1:PORT")
    parser.add_argument("--disposable-db", action="store_true", required=True,
                        help="Confirm the backend uses a dedicated temporary database")
    mode = parser.add_mutually_exclusive_group()
    mode.add_argument("--write-snapshot", type=Path, help="Write synthetic seed snapshot for a restart check")
    mode.add_argument("--verify-snapshot", type=Path, help="Check saved fixture after restart without making writes")
    args = parser.parse_args()
    try:
        api = Diary(args.base_url)
        require(api.get("/api/health").get("status") == "ok", "PDS backend health response was not OK.")
        if args.verify_snapshot:
            validate_after_restart(api, json.loads(args.verify_snapshot.read_text(encoding="utf-8")))
            return 0
        if args.write_snapshot:
            require(not args.write_snapshot.exists(), "Snapshot path already exists. Choose a new path.")
        snapshot = verify(api)
        if args.write_snapshot:
            with args.write_snapshot.open("x", encoding="utf-8") as saved:
                json.dump(snapshot, saved, ensure_ascii=False, indent=2)
        print("All disposable database HTTP checks passed.", flush=True)
        return 0
    except (AssertionError, KeyError, OSError, TypeError, ValueError) as exc:
        print(f"FAIL {type(exc).__name__}: {exc}", file=sys.stderr)
        return 1


if __name__ == "__main__":
    raise SystemExit(main())
