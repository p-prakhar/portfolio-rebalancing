import importlib.util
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
        "name": f"portfolio-engine-preview-{version}.apk",
        "state": "uploaded",
        "digest": digest,
    }


def test_failed_upload_keeps_previous_asset(publisher, monkeypatch):
    previous = asset(100001)

    def gh(*args):
        if args[:2] == ("api", "repos/p-prakhar/portfolio-rebalancing/git/ref/heads/main"):
            return '{"object":{"sha":"' + "a" * 40 + '"}}'
        assert args[:2] == ("release", "upload")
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
    releases = iter([
        {"id": 9, "assets": [previous, unrelated]},
        {"id": 9, "assets": [previous, unrelated, current]},
    ])
    operations = []

    def gh(*args):
        if args[:2] == ("api", "repos/p-prakhar/portfolio-rebalancing/git/ref/heads/main"):
            return '{"object":{"sha":"' + "a" * 40 + '"}}'
        operations.append(args)

    monkeypatch.setattr(publisher, "gh", gh)
    monkeypatch.setattr(publisher, "release", lambda _: next(releases))

    publisher.publish()

    assert [command[1] for command in operations] == ["upload", "edit", "delete-asset"]
    assert operations[-1][3] == previous["name"]


def test_digest_mismatch_never_retires_previous_asset(publisher, monkeypatch):
    previous = asset(100001)
    releases = iter([
        {"id": 9, "assets": [previous]},
        {"id": 9, "assets": [previous, asset(100002, "sha256:wrong")]},
    ])

    def gh(*args):
        if args[:2] == ("api", "repos/p-prakhar/portfolio-rebalancing/git/ref/heads/main"):
            return '{"object":{"sha":"' + "a" * 40 + '"}}'
        assert args[:2] == ("release", "upload")

    monkeypatch.setattr(publisher, "gh", gh)
    monkeypatch.setattr(publisher, "release", lambda _: next(releases))

    with pytest.raises(RuntimeError, match="digest"):
        publisher.publish()
