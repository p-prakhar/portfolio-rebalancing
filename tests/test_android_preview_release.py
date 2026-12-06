import importlib.util
import json
import subprocess
from pathlib import Path

import pytest


spec = importlib.util.spec_from_file_location(
    "preview", Path(__file__).parents[1] / "scripts/publish-android-preview.py"
)
preview = importlib.util.module_from_spec(spec)


@pytest.fixture
def publisher(monkeypatch, tmp_path):
    spec.loader.exec_module(preview)
    monkeypatch.chdir(tmp_path)
    monkeypatch.setenv("GH_REPO", "p-prakhar/portfolio-rebalancing")
    monkeypatch.setenv("GITHUB_SHA", "a" * 40)
    monkeypatch.setenv("GITHUB_RUN_NUMBER", "2")
    (tmp_path / "portfolio-engine-preview-100002.apk").write_bytes(b"signed preview")
    return preview


def asset(version, digest="sha256:older"):
    return {
        "id": version,
        "name": f"portfolio-engine-preview-{version}.apk",
        "state": "uploaded",
        "digest": digest,
    }


def test_failed_upload_keeps_previous_asset(publisher, monkeypatch):
    previous = asset(100001)

    def gh(*args):
        if args[:2] == ("api", "repos/p-prakhar/portfolio-rebalancing/git/ref/heads/main"):
            return '{"object":{"sha":"' + "a" * 40 + '"}}'
        assert args[:3] == ("api", "--method", "POST")
        raise subprocess.CalledProcessError(1, args)

    monkeypatch.setattr(publisher, "gh", gh)
    monkeypatch.setattr(publisher, "release", lambda _: {"id": 9, "assets": [previous]})

    with pytest.raises(subprocess.CalledProcessError):
        publisher.publish()


def test_only_retires_previous_preview_after_verification(publisher, monkeypatch):
    previous = asset(100001)
    unrelated = {"name": "release-notes.txt", "state": "uploaded"}
    current = asset(
        100002, publisher.file_digest(Path("portfolio-engine-preview-100002.apk"))
    )
    operations = []

    def gh(*args):
        if args[:2] == ("api", "repos/p-prakhar/portfolio-rebalancing/git/ref/heads/main"):
            return '{"object":{"sha":"' + "a" * 40 + '"}}'
        operations.append(args)
        return json.dumps(current) if args[2] == "POST" else "{}"

    monkeypatch.setattr(publisher, "gh", gh)
    monkeypatch.setattr(publisher, "release", lambda _: {"id": 9, "assets": [previous, unrelated]})

    publisher.publish()

    assert [command[2] for command in operations] == ["POST", "PATCH", "DELETE"]
    assert operations[-1][3].endswith(f"assets/{previous['id']}")


def test_digest_mismatch_never_retires_previous_asset(publisher, monkeypatch):
    previous = asset(100001)
    def gh(*args):
        if args[:2] == ("api", "repos/p-prakhar/portfolio-rebalancing/git/ref/heads/main"):
            return '{"object":{"sha":"' + "a" * 40 + '"}}'
        assert args[:3] == ("api", "--method", "POST")
        return json.dumps(asset(100002, "sha256:wrong"))

    monkeypatch.setattr(publisher, "gh", gh)
    monkeypatch.setattr(publisher, "release", lambda _: {"id": 9, "assets": [previous]})

    with pytest.raises(RuntimeError, match="digest"):
        publisher.publish()


def test_first_release_uses_the_created_draft_id(publisher, monkeypatch):
    digest = publisher.file_digest(Path("portfolio-engine-preview-100002.apk"))
    operations = []

    def gh(*args):
        if args[:2] == ("api", "repos/p-prakhar/portfolio-rebalancing/git/ref/heads/main"):
            return '{"object":{"sha":"' + "a" * 40 + '"}}'
        operations.append(args)
        if args[3] == "repos/p-prakhar/portfolio-rebalancing/releases":
            return json.dumps({"id": 9, "assets": []})
        if args[2] == "POST":
            return json.dumps(asset(100002, digest))
        return "{}"

    monkeypatch.setattr(publisher, "gh", gh)
    monkeypatch.setattr(publisher, "release", lambda _: None)

    publisher.publish()

    assert [command[2] for command in operations] == ["POST", "POST", "PATCH"]
    assert "/releases/9/assets?" in operations[1][3]
    assert operations[2][3].endswith("/releases/9")
