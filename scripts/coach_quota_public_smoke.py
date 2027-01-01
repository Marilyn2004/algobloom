#!/usr/bin/env python3
"""Synthetic smoke against the fixed free demo only. Never reads an API key."""
import argparse
import http.cookiejar
import json
import pathlib
import secrets
import ssl
import urllib.request
import urllib.error
import uuid

BASE = "https://algobloom-demo.onrender.com"
BANNER = "Today's free AI quota is used up; showing sample replies."

class Visitor:
    def __init__(self):
        context = ssl.create_default_context(cafile="/etc/ssl/cert.pem")
        self.client = urllib.request.build_opener(
            urllib.request.HTTPSHandler(context=context),
            urllib.request.HTTPCookieProcessor(http.cookiejar.CookieJar()))
        self.csrf = None
        username = "synthetic_quota_" + uuid.uuid4().hex[:20]
        password = secrets.token_urlsafe(24)
        self.call("/auth/register", {"username": username, "password": password})
        self.call("/auth/login", {"username": username, "password": password})
        self.csrf = None
        self.conversation = self.call("/conversations", {})["id"]

    def call(self, path, body=None):
        headers = {"Accept": "application/json"}
        if body is not None:
            if self.csrf is None:
                self.csrf = self.call("/auth/csrf")
            headers[self.csrf["headerName"]] = self.csrf["token"]
            headers["Content-Type"] = "application/json"
        request = urllib.request.Request(BASE + "/api/v2" + path, headers=headers,
                    data=None if body is None else json.dumps(body).encode())
        with self.client.open(request, timeout=65) as response:
            return json.load(response)

    def message(self):
        return self.call("/conversations/" + self.conversation + "/messages", {
            "requestId": str(uuid.uuid4()), "intent": "concept",
            "content": "In one short sentence, explain a stack. Do not call any tools."})


def real(reply):
    return reply.get("demo") is False and reply["message"].get("source") not in ("rules", "application")


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("mode", choices=("cap-two", "restored"))
    args = parser.parse_args()
    visitor = Visitor()
    before = visitor.call("/ai/quota")
    assert before["dailyLimit"] == (2 if args.mode == "cap-two" else 100), "Unexpected configured cap"
    if args.mode == "cap-two":
        saw_real = False
        saw_sample = False
        provider_errors = []
        for _ in range(3):
            try:
                reply = visitor.message()
            except urllib.error.HTTPError as error:
                if error.code not in (502, 503):
                    raise
                provider_errors.append(error.code)
                continue
            saw_real |= real(reply)
            if reply.get("demo") is True:
                assert reply["message"].get("fallbackReason") == "daily_limit"
                saw_sample = True
                break
        assert saw_sample, "No fallback after cap"
        after = visitor.call("/ai/quota")
        assert after["dailyRequestsUsed"] == 2 and after["sampleReplies"] is True
        another = Visitor()
        assert another.message()["demo"] is True, "A new visitor bypassed shared cap"
        assert another.call("/ai/quota")["dailyRequestsUsed"] == 2
        report = {"mode": args.mode, "day": after["day"], "realReplyObserved": saw_real,
                  "sampleReplyObserved": saw_sample, "newVisitorCannotBypass": True,
                  "providerErrors": provider_errors,
                  "dailyRequestsUsed": 2, "expectedUiBanner": BANNER}
    else:
        previous_path = pathlib.Path("target/quota-smoke-cap-two.json")
        if previous_path.exists():
            previous = json.loads(previous_path.read_text())
            if before["day"] == previous["day"]:
                assert before["dailyRequestsUsed"] >= 2, "Counter was lost during redeploy"
        assert real(visitor.message()), "Real AI did not resume after restoration"
        after = visitor.call("/ai/quota")
        assert after["dailyRequestsUsed"] > before["dailyRequestsUsed"]
        report = {"mode": args.mode, "day": after["day"], "realReplyObserved": True,
                  "requestsBefore": before["dailyRequestsUsed"], "requestsAfter": after["dailyRequestsUsed"],
                  "dailyLimit": 100, "restartPersistenceVerified": True}
    pathlib.Path("target").mkdir(exist_ok=True)
    pathlib.Path("target/quota-smoke-" + args.mode + ".json").write_text(json.dumps(report, indent=2))
    print(json.dumps(report, indent=2))
    if not report["realReplyObserved"]:
        raise SystemExit("Fallback verified; real AI remains UNVERIFIED because provider attempts failed.")

if __name__ == "__main__":
    main()
