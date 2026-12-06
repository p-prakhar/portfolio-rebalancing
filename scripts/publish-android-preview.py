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
    result = gh("api", "--paginate", f"repos/{repo}/releases",
                "--jq", f'.[] | select(.tag_name == "{TAG}")')
    return json.loads(result) if result else None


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

    release_api = f"repos/{repo}/releases"
    current = release(repo)
    if current is None:
        current = json.loads(gh(
            "api", "--method", "POST", release_api,
            "-f", f"tag_name={TAG}", "-f", f"target_commitish={commit}",
            "-F", "draft=true", "-F", "prerelease=true",
            "-f", "name=Portfolio Engine Android Preview",
        ))

    old = []
    uploaded = None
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
                uploaded = asset
            else:
                gh("api", "--method", "DELETE", f"{release_api}/assets/{asset['id']}")
        elif asset_version < version:
            old.append(asset["id"])

    if uploaded is None:
        url = f"https://uploads.github.com/{release_api}/{current['id']}/assets?name={apk.name}"
        uploaded = json.loads(gh(
            "api", "--method", "POST", url, "--hostname", "github.com", "--input", str(apk),
            "--header", "Content-Type: application/vnd.android.package-archive",
        ))
    if (uploaded["name"], uploaded["state"], uploaded.get("digest")) != (apk.name, "uploaded", digest):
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
    gh("api", "--method", "PATCH", f"{release_api}/{current['id']}",
       "-F", "draft=false", "-F", "prerelease=true", "-f", f"body={notes}")
    for asset_id in old:
        gh("api", "--method", "DELETE", f"{release_api}/assets/{asset_id}")


if __name__ == "__main__":
    publish()
