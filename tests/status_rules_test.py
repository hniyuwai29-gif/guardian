"""Run with a local Firestore emulator loaded with firestore.rules on port 8792."""
import base64
import json
import time
import unittest
import uuid
from urllib.error import HTTPError
from urllib.request import Request, urlopen

PROJECT = "demo-guardian-status"
ROOT = f"projects/{PROJECT}/databases/(default)/documents"
API = "http://127.0.0.1:8792/v1/"


def encoded(obj):
    return base64.urlsafe_b64encode(json.dumps(obj).encode()).decode().rstrip("=")


def token(uid):
    now = int(time.time())
    claims = dict(sub=uid, user_id=uid, aud=PROJECT, iat=now, exp=now + 3600,
                  iss=f"https://securetoken.google.com/{PROJECT}",
                  firebase={"sign_in_provider": "anonymous"})
    return encoded({"alg": "none", "typ": "JWT"}) + "." + encoded(claims) + "."


def fields(data):
    def value(v):
        if isinstance(v, dict):
            return {"mapValue": {"fields": fields(v)}}
        if isinstance(v, list):
            return {"arrayValue": {"values": [value(item) for item in v]}}
        if isinstance(v, bool):
            return {"booleanValue": v}
        if isinstance(v, int):
            return {"integerValue": str(v)}
        return {"stringValue": v}
    return {k: value(v) for k, v in data.items()}


class StatusRules(unittest.TestCase):
    def request(self, uid, method, path, body=None):
        auth = "owner" if uid == "owner" else token(uid)
        request = Request(API + path, method=method,
                          data=json.dumps(body).encode() if body is not None else None,
                          headers={"Authorization": "Bearer " + auth, "Content-Type": "application/json"})
        try:
            with urlopen(request) as response:
                return response.status
        except HTTPError as error:
            return error.code

    def setUp(self):
        self.family = ROOT + "/families/" + uuid.uuid4().hex
        self.doc = self.family + "/status/child"
        self.pair = dict(parentUid="parent", childDeviceId="child")
        self.assertEqual(200, self.request("owner", "PATCH", self.family, {"fields": fields(self.pair)}))
        self.data = dict(batteryPercent=50, isCharging=True, appVersionName="1.7.0", appVersionCode=8,
                         permissions=dict(usageAccess=True, accessibility=True, notifications=True,
                                          location=True, backgroundLocation=False, batteryExemption=False))

    def write(self, uid="child", name=None, transform=True, **changes):
        update = {"name": name or self.doc, "fields": fields(dict(self.data, **changes))}
        write = {"update": update}
        if transform:
            write["updateTransforms"] = [{"fieldPath": "lastSeenAt", "setToServerValue": "REQUEST_TIME"}]
        return self.request(uid, "POST", ROOT + ":commit", {"writes": [write]})

    def test_roles_and_pair(self):
        self.assertEqual(200, self.write())
        self.assertEqual(200, self.write(batteryPercent=0))
        self.assertEqual(200, self.request("parent", "GET", self.doc))
        for uid in ("child", "outsider"):
            self.assertEqual(403, self.request(uid, "GET", self.doc))
        for uid in ("parent", "outsider"):
            self.assertEqual(403, self.write(uid))
        for uid in ("parent", "child"):
            self.assertEqual(403, self.request(uid, "DELETE", self.doc))
        self.assertEqual(403, self.write(name=self.family + "/status/other"))
        self.request("owner", "PATCH", self.family, {"fields": fields(dict(self.pair, active=False))})
        self.assertEqual(403, self.write())
        self.assertEqual(403, self.request("parent", "GET", self.doc))

    def test_device_requests(self):
        path = self.family + "/requests/r"
        data = dict(type="extra_time", status="pending", minutes=15, childDeviceId="child")

        def create(uid, **changes):
            write = {"update": {"name": path, "fields": fields(dict(data, **changes))},
                     "updateTransforms": [{"fieldPath": "createdAt", "setToServerValue": "REQUEST_TIME"}]}
            return self.request(uid, "POST", ROOT + ":commit", {"writes": [write]})

        def decide(uid, **updates):
            mask = "&".join("updateMask.fieldPaths=" + key for key in updates)
            return self.request(uid, "PATCH", path + "?" + mask, {"fields": fields(updates)})

        for actor in ("parent", "outsider"):
            self.assertEqual(403, create(actor))
        for change in [dict(minutes=30), dict(status="approved"), dict(childDeviceId="other"), dict(extra=True)]:
            self.assertEqual(403, create("child", **change))
        self.assertEqual(200, create("child"))
        self.assertEqual(200, self.request("child", "GET", path))
        self.assertEqual(403, self.request("outsider", "GET", path))
        self.assertEqual(403, decide("child", status="approved", approvedMinutes=15))
        self.assertEqual(403, decide("parent", status="approved", approvedMinutes=120))
        self.assertEqual(200, decide("parent", status="approved", approvedMinutes=15))
        self.assertEqual(403, decide("parent", status="denied"))
        path = self.family + "/requests/a"
        data.pop("minutes")
        data.update(type="app_unlock", packageName="com.example.app")
        self.assertEqual(200, create("child"))
        self.assertEqual(403, decide("parent", status="approved", packageName="com.other.app"))
        self.assertEqual(403, decide("parent", status="approved", approvedAt="yesterday"))
        write = {"update": {"name": path, "fields": fields({"status": "approved"})},
                 "updateMask": {"fieldPaths": ["status"]},
                 "updateTransforms": [{"fieldPath": "approvedAt", "setToServerValue": "REQUEST_TIME"}]}
        self.assertEqual(200, self.request("parent", "POST", ROOT + ":commit", {"writes": [write]}))
        self.assertEqual(403, self.request("parent", "POST", ROOT + ":commit", {"writes": [write]}))

    def test_access_exceptions(self):
        for suffix, valid in [("alwaysAllowed/packages/com.example.reader", {"allowed": True}),
                              ("downtimeZone", {"zoneId": "home"})]:
            path = self.family + "/settings/" + suffix
            self.assertEqual(200, self.request("parent", "PATCH", path, {"fields": fields(valid)}))
            self.assertEqual(200, self.request("child", "GET", path))
            self.assertEqual(403, self.request("outsider", "GET", path))
            self.assertEqual(403, self.request("child", "PATCH", path, {"fields": fields(valid)}))
            self.assertEqual(403, self.request("parent", "PATCH", path, {"fields": fields(dict(valid, other=True))}))
            self.assertEqual(403, self.request("child", "DELETE", path))
        path = self.family + "/settings/alwaysAllowed/packages/plain"
        self.assertEqual(403, self.request("parent", "PATCH", path, {"fields": fields({"allowed": True})}))

    def test_filter_settings(self):
        for name, data, key in [
            ("callFilter", dict(mode="blacklist", numbers=["+95"]), "numbers"),
            ("smsKeywords", dict(keywords=["word"]), "keywords"),
            ("webFilter", dict(enabled=False, mode="whitelist", blockedDomains=[], allowedDomains=["example.com"]), "allowedDomains")
        ]:
            path = self.family + "/settings/" + name
            def put(actor, **changes):
                return self.request(actor, "PATCH", path, {"fields": fields(dict(data, **changes))})
            self.assertEqual(200, put("parent"), name)
            self.assertEqual(200, self.request("child", "GET", path))
            self.assertEqual(403, put("child"))
            self.assertEqual(403, put("outsider"))
            self.assertEqual(403, put("parent", extra=True))
            self.assertEqual(403, put("parent", **{key: ["a"] * 101}))
            self.assertEqual(403, put("parent", **{key: ["valid", 42]}))
            if name == "webFilter":
                self.assertEqual(403, put("parent", allowedDomains=["https://bad/path"]))
                self.assertEqual(403, put("parent", allowedDomains=["a.com,b.com"]))
            if "mode" in data:
                self.assertEqual(403, put("parent", mode="invalid"))

    def test_step36b(self):
        def commit(uid, path, data, transforms=()):
            write = {"update": {"name": path, "fields": fields(data)}}
            if transforms:
                write["updateTransforms"] = [
                    {"fieldPath": name, "setToServerValue": "REQUEST_TIME"} for name in transforms]
            return self.request(uid, "POST", ROOT + ":commit", {"writes": [write]})

        path = self.family + "/installedApps/com.example.game"
        self.assertEqual(200, commit("child", path, {"label": "Game"}, ["updatedAt"]))
        self.assertEqual(200, self.request("parent", "GET", path))
        self.assertEqual(403, self.request("outsider", "GET", path))
        self.assertEqual(403, commit("parent", path, {"label": "Game"}, ["updatedAt"]))
        self.assertEqual(403, commit("child", path, {"label": "Game", "extra": True}, ["updatedAt"]))
        self.assertEqual(403, commit("child", self.family + "/installedApps/plain",
                                     {"label": "X"}, ["updatedAt"]))
        self.assertEqual(403, self.request("parent", "DELETE", path))
        self.assertEqual(200, self.request("child", "DELETE", path))

        path = self.family + "/pendingApps/com.example.game"
        self.assertEqual(403, commit("parent", path, {"label": "Game"}, ["installedAt"]))
        self.assertEqual(200, commit("child", path, {"label": "Game"}, ["installedAt"]))
        self.assertEqual(403, commit("child", path, {"label": "Other"}, ["installedAt"]))
        self.assertEqual(200, self.request("parent", "GET", path))
        self.assertEqual(200, self.request("parent", "DELETE", path))

        path = self.family + "/settings/autoBlockNewApps"
        self.assertEqual(200, self.request("parent", "PATCH", path, {"fields": fields({"enabled": True})}))
        self.assertEqual(200, self.request("child", "GET", path))
        self.assertEqual(403, self.request("child", "PATCH", path, {"fields": fields({"enabled": False})}))
        self.assertEqual(403, self.request("parent", "PATCH", path,
                                           {"fields": fields({"enabled": True, "extra": True})}))

        path = self.family + "/smsAlerts/a1"
        data = {"address": "09123", "keyword": "otp", "snippet": "code 123"}
        self.assertEqual(200, commit("child", path, data, ["timestamp"]))
        self.assertEqual(200, self.request("parent", "GET", path))
        self.assertEqual(403, self.request("child", "GET", path))
        self.assertEqual(403, commit("child", path, data, ["timestamp"]))
        self.assertEqual(403, commit("child", self.family + "/smsAlerts/a2",
                                     dict(data, snippet="x" * 161), ["timestamp"]))

        path = self.family + "/drivingAlerts/d1"
        data = {"speedMps": 9, "lat": 16, "lng": 96}
        self.assertEqual(200, commit("child", path, data, ["timestamp"]))
        self.assertEqual(403, commit("child", self.family + "/drivingAlerts/d2",
                                     dict(data, speedMps=7), ["timestamp"]))
        self.assertEqual(200, self.request("parent", "GET", path))
        self.assertEqual(403, self.request("child", "GET", path))

        self.assertEqual(200, commit("child", self.family + "/locations/l1",
                                     {"lat": 16, "lng": 96}, ["timestamp"]))
        self.assertEqual(200, commit("child", self.family + "/locations/l2",
                                     {"lat": 16, "lng": 96, "speedMps": 12}, ["timestamp"]))
        self.assertEqual(403, commit("child", self.family + "/locations/l3",
                                     {"lat": 16, "lng": 96, "speedMps": 101}, ["timestamp"]))

        data = {"date": "2026-12-04", "appPackage": "com.example.game", "minutesUsed": 5}
        self.assertEqual(200, commit("child", self.family + "/usageReports/r1", data))
        self.assertEqual(200, commit("child", self.family + "/usageReports/r2", dict(data, mobileBytes=12345)))
        self.assertEqual(403, commit("child", self.family + "/usageReports/r3", dict(data, mobileBytes=-1)))

        self.assertEqual(200, self.write(
            permissions=dict(self.data["permissions"], callScreening=True, smsReceive=False)))
        self.assertEqual(403, self.write(
            permissions=dict(self.data["permissions"], callScreening=1)))

    def test_daily_blocked_attempts(self):
        doc = self.family + "/blockedAttemptDays/2026-12-04"
        def put(uid, n, **extra):
            return self.request(uid, "PATCH", doc, {"fields": fields(dict(count=n, **extra))})
        self.assertEqual(403, put("parent", 1))
        self.assertEqual(403, put("child", 2))
        self.assertEqual(200, put("child", 1))
        self.assertEqual(403, put("child", 2, package="example"))
        self.assertEqual(403, put("child", 4))
        self.assertEqual(200, put("child", 2))
        self.assertEqual(200, self.request("parent", "GET", doc))
        self.assertEqual(403, self.request("outsider", "GET", doc))
        self.assertEqual(403, self.request("child", "DELETE", doc))

    def test_validation(self):
        self.assertEqual(200, self.write(batteryPercent=100))
        for invalid in [dict(batteryPercent=-1), dict(batteryPercent=101), dict(extra=True),
                        dict(permissions=dict(self.data["permissions"], extra=True)), dict(permissions={}),
                        dict(permissions=dict(self.data["permissions"], location=1)), dict(isCharging=1),
                        dict(appVersionName="a" * 33), dict(appVersionCode=0)]:
            with self.subTest(invalid=invalid):
                self.assertEqual(403, self.write(**invalid))
        self.assertEqual(403, self.write(transform=False))


if __name__ == "__main__":
    unittest.main()
