"""Check authentication and owner separation against an isolated loopback database."""

import argparse
from datetime import datetime, timedelta
from http.cookiejar import CookieJar
import json
from pathlib import Path
from runpy import run_path
from urllib.error import HTTPError
from urllib.parse import urlencode
from urllib.request import HTTPCookieProcessor, ProxyHandler, Request, build_opener
from uuid import uuid4


diary_tools = run_path(str(Path(__file__).with_name("verify-api.py")))
Diary = diary_tools["Diary"]
NoRedirect = diary_tools["NoRedirect"]
require = diary_tools["require"]
report = diary_tools["report"]
SEOUL = diary_tools["SEOUL"]


class SignedDiary(Diary):
    def __init__(self, base_url):
        super().__init__(base_url)
        self.cookies = CookieJar()
        self.opener = build_opener(ProxyHandler({}), NoRedirect(), HTTPCookieProcessor(self.cookies))

    def request(self, method, path, body=None, expected=(200,), query=None, *,
                form=False, csrf=True, extra_headers=None):
        url = self.base_url + path + ("?" + urlencode(query) if query else "")
        headers = {"Accept": "application/json"}
        data = None
        if body is not None:
            headers["Content-Type"] = "application/x-www-form-urlencoded" if form else "application/json"
            data = (urlencode(body).encode() if form else json.dumps(body, ensure_ascii=False).encode())
        if csrf and method not in ("GET", "HEAD"):
            token = self.get("/api/auth/csrf")
            headers[token["headerName"]] = token["token"]
        if extra_headers:
            headers.update(extra_headers)
        try:
            response = self.opener.open(Request(url, data=data, method=method, headers=headers), timeout=12)
        except HTTPError as error:
            response = error
        with response:
            require(response.code in expected, f"{method} {path}: expected {expected}, got {response.code}.")
            raw = response.read()
            return (json.loads(raw) if raw else None, response.headers)

    def login(self, login_id, password, expected=(200,), csrf=True):
        data, _ = self.request("POST", "/api/auth/login", {"username": login_id, "password": password},
                               expected, form=True, csrf=csrf)
        return data

    def register(self, login_id, password, expected=(201,)):
        data, _ = self.request("POST", "/api/auth/register", {"loginId": login_id, "password": password},
                               expected)
        return data

    def session_cookie(self):
        return next((cookie for cookie in self.cookies if cookie.has_nonstandard_attr("HttpOnly")), None)


def owned_fixture(api, today):
    plan_input = {
        "title": "[QA 합성] 계정 분리 B", "startDate": today, "endDate": today,
        "priority": "MEDIUM", "estimatedMinutes": 20, "successCriteria": "시험용 데이터",
    }
    plan = api.create("/api/plans", plan_input)
    task_input = {
        "title": "[QA 합성] B 할 일", "notes": "시험용", "dueDate": today,
        "priority": "MEDIUM", "estimatedMinutes": 20, "tags": ["시험"],
    }
    task = api.create(f"/api/plans/{plan['id']}/tasks", task_input)
    began = datetime.now(SEOUL).replace(microsecond=0) - timedelta(minutes=25)
    execution_input = {
        "startedAt": began.isoformat(), "endedAt": (began + timedelta(minutes=20)).isoformat(),
        "actualMinutes": 20, "blocker": "",
    }
    api.create(f"/api/tasks/{task['id']}/executions", execution_input)
    review = api.create(f"/api/plans/{plan['id']}/reviews", {
        "fromDate": today, "toDate": today, "reflection": "시험", "improvement": "근거 기록을 남기기",
    })
    return plan, task, review, execution_input


def assert_owner_denied(actor, victim, plan, task, review, execution):
    plan_path = f"/api/plans/{plan['id']}"
    task_path = f"/api/tasks/{task['id']}"
    before = {k: v for k, v in victim.export().items() if k != "exportedAt"}
    for suffix in ("", "/tasks", "/revisions", "/executions", "/reviews", "/summary"):
        actor.request("GET", plan_path + suffix, expected=(404,))
    plan_body = {key: plan[key] for key in (
        "title", "startDate", "endDate", "priority", "estimatedMinutes", "successCriteria"
    )}
    task_body = {key: task[key] for key in ("title", "notes", "dueDate", "priority", "estimatedMinutes", "tags")}
    actor.request("PUT", plan_path, plan_body, expected=(404,))
    actor.request("POST", plan_path + "/tasks", task_body, expected=(404,))
    actor.request("PUT", task_path, {**task_body, "title": "시험 수정"}, expected=(404,))
    actor.request("DELETE", task_path, expected=(404,))
    actor.request("POST", task_path + "/executions", execution, expected=(404,))
    actor.request("POST", "/api/plans", {**plan_body, "sourceReviewId": review["id"]}, expected=(404,))
    spoofed_list, _ = actor.request("GET", "/api/plans", query={"ownerUserId": "99"},
                                    extra_headers={"X-User-Id": "99"})
    require(plan["id"] not in diary_tools["ids"](spoofed_list), "Foreign plan appeared in the list.")
    after = {k: v for k, v in victim.export().items() if k != "exportedAt"}
    require(before == after, "A denied request changed the other account.")


def verify_password_change(base_url, a, b, login_id, other_id, password, plan_path):
    second, verifier = SignedDiary(base_url), SignedDiary(base_url)
    second.login(login_id, password)
    cookies = [client.session_cookie() for client in (a, second)]
    require(all(cookies) and cookies[0].value != cookies[1].value,
            "Password change requires two independent live sessions.")
    old_headers = [{"Cookie": f"{cookie.name}={cookie.value}"} for cookie in cookies]
    new_password = "pds-next-" + uuid4().hex
    body = {"currentPassword": password, "newPassword": new_password}
    url = "/api/auth/password"
    a.request("POST", url, body, expected=(403,), csrf=False)
    a.request("POST", url, {**body, "currentPassword": password + "-wrong"}, expected=(400,))
    a.request("POST", url, {**body, "newPassword": "short"}, expected=(400,))
    a.request("POST", url, {**body, "newPassword": password}, expected=(400,))
    for headers in old_headers:
        verifier.request("GET", "/api/plans", extra_headers=headers)
    before = {key: value for key, value in a.export().items() if key != "exportedAt"}
    a.request("POST", url, body, expected=(204,))
    for headers in old_headers:
        verifier.request("GET", "/api/plans", expected=(401,), extra_headers=headers)
    require(b.get("/api/auth/me")["loginId"] == other_id, "A password change signed out the other account.")
    verifier.login(login_id, password, expected=(401,))
    require(verifier.login(login_id, new_password)["loginId"] == login_id, "New password could not sign in.")
    require(verifier.get(plan_path)["id"] == int(plan_path.rsplit("/", 1)[-1]), "Owned plan could not be reopened.")
    after = {key: value for key, value in verifier.export().items() if key != "exportedAt"}
    require(before == after, "A password change altered saved diary data.")
    report("password: no CSRF 403; wrong, short and unchanged 400; change 204; two old sessions 200 to 401; old login 401 and new login 200; data unchanged")


def verify(base_url):
    guest, a, b = (SignedDiary(base_url) for _ in range(3))
    require(guest.get("/api/health")["status"] == "ok", "Service is unavailable.")
    for path in ("/api/auth/me", "/api/plans", "/api/plans/1", "/api/export"):
        guest.request("GET", path, expected=(401,))

    suffix = uuid4().hex[:12]
    aid, bid = f"qa.a.{suffix}", f"qa.b.{suffix}"
    password = "pds-test-" + uuid4().hex
    a.login(aid, password, expected=(403,), csrf=False)
    require(a.register(aid, password)["loginId"] == aid, "Account A registration failed.")
    a.register(aid.upper(), password, expected=(409,))
    b.register(bid, password)
    wrong = a.login(aid, password + "-wrong", expected=(401,))
    missing = a.login("absent." + suffix, password, expected=(401,))
    require(wrong == missing, "Login rejection exposed account existence.")
    prior_cookie = a.session_cookie()
    require(prior_cookie is not None, "A pre-login CSRF session is missing.")
    require(a.login(aid, password)["loginId"] == aid, "Account A login failed.")
    b.login(bid, password)
    valid_cookie = a.session_cookie()
    require(valid_cookie is not None and prior_cookie.value != valid_cookie.value, "Session ID did not rotate.")
    require(a.get("/api/auth/me")["loginId"] == aid, "Unexpected authenticated account.")
    require(a.get("/api/plans") == b.get("/api/plans") == [], "New accounts can see pre-existing records.")
    report("guest denial, CSRF, normalized duplicate, uniform login errors, and session rotation")

    first = diary_tools["verify"](a)
    today = datetime.now(SEOUL).date().isoformat()
    plan_b, task_b, review_b, execution = owned_fixture(b, today)
    assert_owner_denied(a, b, plan_b, task_b, review_b, execution)
    assert_owner_denied(b, a, first["plan"], first["tasks"][0], first["reviews"][0], execution)
    export_a, export_b = a.export(), b.export()
    require(plan_b["id"] not in diary_tools["ids"](export_a["plans"]), "Account A export leaked B's plan.")
    require(diary_tools["ids"](export_b["plans"]) == [plan_b["id"]], "Account B export leaked A's plan.")
    require(diary_tools["ids"](export_b["tasks"]) == [task_b["id"]], "Account B export leaked A's tasks.")
    require(len(export_b["planRevisions"]) == len(export_b["executionLogs"]) == len(export_b["reviews"]) == 1
            and len(export_b["taskTags"]) == 1 and not export_b["taskCompletions"]
            and not export_b["reviewFollowups"], "Account B export contains foreign child rows.")
    report("two-way denial, linked review guarding, unchanged victim records, and private exports")

    retained = f"{valid_cookie.name}={valid_cookie.value}"
    a.post("/api/auth/logout", None, expected=(204,))
    a.request("GET", "/api/auth/me", expected=(401,))
    guest.request("GET", "/api/plans", expected=(401,), extra_headers={"Cookie": retained})
    require(b.get("/api/auth/me")["loginId"] == bid, "Logging out A unexpectedly signed out B.")
    a.login(aid, password)
    plan_path = f"/api/plans/{first['plan']['id']}"
    require(a.get(plan_path) == first["plan"] and a.get(plan_path + "/reviews") == first["reviews"],
            "Saved plan or reviews changed after logging in again.")
    report("server-side logout invalidates the old cookie and saved records survive another login")
    verify_password_change(base_url, a, b, aid, bid, password, plan_path)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--base-url", required=True)
    parser.add_argument("--disposable-db", required=True, action="store_true")
    args = parser.parse_args()
    verify(args.base_url)
    print("PASS all authentication checks", flush=True)
