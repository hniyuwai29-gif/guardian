#!/usr/bin/env python3
"""Step 37b: create branch, push changed files, open PR."""
import base64
import os
import subprocess
import sys

sys.path.insert(0, os.path.expanduser("~/workspace/custom-connectors/custom.github/bin"))
from push_guardian import call

REPO = "https://api.github.com/repos/hniyuwai29-gif/guardian"
BRANCH = "step-37b-parity-rest"
ROOT = os.path.expanduser("~/workspace/guardian37b")
MESSAGE = "Step 37b: live camera + torch, combined screen+audio, recordings, DND mute, domain history"

def main():
    status, ref = call("GET", f"{REPO}/git/ref/heads/main")
    assert status == 200, (status, ref)
    main_sha = ref["object"]["sha"]
    print("main:", main_sha)

    status, created = call("POST", f"{REPO}/git/refs", {
        "ref": f"refs/heads/{BRANCH}", "sha": main_sha,
    })
    if status == 422:
        print("branch already exists")
    else:
        assert status == 201, (status, created)
        print("branch created")

    status, tree = call("GET", f"{REPO}/git/trees/{main_sha}?recursive=1")
    assert status == 200, (status, tree)
    shas = {item["path"]: item["sha"] for item in tree["tree"] if item["type"] == "blob"}

    out = subprocess.run(
        ["git", "-C", ROOT, "status", "--porcelain"],
        capture_output=True, text=True, check=True,
    ).stdout
    paths = []
    for line in out.splitlines():
        path = line[3:].strip()
        if path.endswith("/"):
            for dirpath, _, files in os.walk(os.path.join(ROOT, path)):
                for name in files:
                    paths.append(os.path.relpath(os.path.join(dirpath, name), ROOT))
        else:
            paths.append(path)
    paths.sort()
    print(f"{len(paths)} files to push")

    for path in paths:
        with open(os.path.join(ROOT, path), "rb") as handle:
            content = base64.b64encode(handle.read()).decode()
        payload = {"message": MESSAGE, "content": content, "branch": BRANCH}
        if path in shas:
            payload["sha"] = shas[path]
        status, result = call("PUT", f"{REPO}/contents/{path}", payload)
        assert status in (200, 201), (path, status, result)
        print("pushed", path)

    body = """## Step 37b — remaining AirDroid-parity items (v1.12.0)

1. **Live camera + flashlight + frame-rate tiers** — new `camera_live_start/stop` session (`cameraSessions/current`) with the same child-consent flow as screen/audio (notification → approve/decline → visible foreground notification). Parent picks front/back + Low (~1 frame/2s, 800×600) / Medium (~2fps, 1280×960) / High (~5fps, 1600×1200); tier is stored on the session doc and honored by the child capture loop. Torch toggle sends a `camera_torch` command; the child applies it through CameraX `enableTorch` (drives `CameraManager.setTorchMode` and stays lit across captures) and writes `torchState` back to the session doc. The one-shot snapshot flow is unchanged.
2. **Screen + Audio combined session** — new parent page starts both existing sessions (two separate consent prompts, unchanged) and shows live screen frames with live audio playback on one screen; one Stop ends both; leaving the page stops both.
3. **Recordings** — audio sessions now also save a WAV recording (assembled from the same PCM chunks, capped ~17 min) and screen sessions save a screenshot every 5s (max 360), under `families/{familyId}/recordings/...` in Supabase with a Firestore index at `families/{familyId}/recordings/{id}`. New parent Recordings page lists newest first, plays audio, browses screen screenshots, and deletes storage objects + index doc.
4. **Do Not Disturb mute** — Device-tab toggle sends a `dnd_set` command; the child calls `NotificationManager.setInterruptionFilter` when notification policy access is granted and syncs state to `settings/dnd`. SetupCheck gains a Do Not Disturb access step; KidsHome shows a Burmese notice while muted; the status card shows the new `dndAccess` permission flag.
5. **Domain history** — the DNS VPN records decisions (domain, blocked, timestamp), batched to `families/{familyId}/domainHistory` (flush every 5 min or 50 entries, 60s dedupe, 7-day cleanup). The parent Web Filter page now lists recent history with allowed/blocked status and time.

### firestore.rules
Full updated rules included: new command types + payload validation, `cameraSessions/current` transitions (incl. torch fields), `recordings` and `domainHistory` matches with strict validation, `settings/dnd`, and the optional `dndAccess` status flag. **Publish the rules before installing child 1.12.0** — until then the new writes (heartbeat flag, recordings, domain history, DND sync) are permission-denied; existing features keep working.

Both apps bumped to versionName 1.12.0 / versionCode 13. Child launcher identity ("WiFi") and all consent flows unchanged. No Cloud Functions, no FCM, no new paid services.
"""
    status, pr = call("POST", f"{REPO}/pulls", {
        "title": "Step 37b: live camera + torch, combined screen+audio, recordings, DND mute, domain history (v1.12.0)",
        "head": BRANCH, "base": "main", "body": body,
    })
    assert status == 201, (status, pr)
    print("PR:", pr["number"], pr["html_url"])

if __name__ == "__main__":
    main()
