"""Maintain a single rolling prerelease without replacing an asset in place."""

import hashlib
import json
import os
import re
import subprocess
from pathlib import Path

TAG = "android-preview"
ASSET = re.compile(r"portfolio-engine-preview-(\d+)\.apk")


def gh(*args):
    return subprocess.run(
        ["gh", *args], check=True, text=True, stdout=subprocess.PIPE
    ).stdout


def release(repo):
    pages = json.loads(gh("api", "--paginate", "--slurp", f"repos/{repo}/releases"))
    return next((item for page in pages for item in page if item["tag_name"] == TAG), None)


def file_digest(path):
    with path.open("rb") as file:
        return "sha256:" + hashlib.file_digest(file, "sha256").hexdigest()


def publish():
    repo = os.environ["GH_REPO"]
    commit = os.environ["GITHUB_SHA"]
    version = 100000 + int(os.environ["GITHUB_RUN_NUMBER"])
    apk = Path(f"portfolio-engine-preview-{version}.apk")
    digest = file_digest(apk)

    main = json.loads(gh("api", f"repos/{repo}/git/ref/heads/main"))["object"]["sha"]
    if main != commit:
        print("Main advanced. The newer commit will be published by its own run.")
        return

    current = release(repo)
    if current is None:
        gh("release", "create", TAG, "--draft", "--prerelease", "--target", commit,
           "--title", "Portfolio Engine Android Preview", "--notes", "Initial preview build.")
        current = release(repo)

    old = []
    present = False
    for asset in current["assets"]:
        name = asset["name"]
        match = ASSET.fullmatch(name)
        if not match:
            continue
        asset_version = int(match[1])
        if asset_version > version and asset["state"] == "uploaded":
            print("A newer Android preview has already been uploaded.")
            return
        if name == apk.name:
            if asset["state"] == "uploaded":
                present = True
            else:
                gh("release", "delete-asset", TAG, name, "--yes")
        elif asset_version < version:
            old.append(name)

    if not present:
        gh("release", "upload", TAG, str(apk))
    current = release(repo)
    if not any(
        asset["name"] == apk.name and asset["state"] == "uploaded" and asset["digest"] == digest
        for asset in current["assets"]
    ):
        raise RuntimeError("GitHub did not confirm the signed APK digest; previous APK retained")

    base = f"https://github.com/{repo}"
    run = os.environ.get("GITHUB_RUN_ID")
    provenance = f" ([workflow run]({base}/actions/runs/{run}))" if run else ""
    notes = (
        f"[Download Android preview {version}]({base}/releases/download/{TAG}/{apk.name})\n\n"
        f"ARM64 · commit [`{commit[:12]}`]({base}/commit/{commit}){provenance}\n\n"
        f"SHA-256: `{digest.removeprefix('sha256:')}`\n\n"
        "The first preview installs alongside Portfolio Engine. Future previews update "
        "Portfolio Engine Preview and keep its app data."
    )
    gh("release", "edit", TAG, "--draft=false", "--prerelease", "--notes", notes)
    for name in old:
        gh("release", "delete-asset", TAG, name, "--yes")


if __name__ == "__main__":
    publish()
