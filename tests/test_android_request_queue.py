import importlib.util
from pathlib import Path

import pytest


spec = importlib.util.spec_from_file_location(
    "queue", Path(__file__).parents[1] / "scripts/android-request-queue.py"
)
queue = importlib.util.module_from_spec(spec)
spec.loader.exec_module(queue)


def test_only_selects_owner_issues_without_attention_label():
    owner = {"id": queue.OWNER_ID, "login": queue.OWNER}
    issue = {"number": 10, "user": owner, "body": "Update the notification text.", "labels": []}
    other = dict(issue, number=8, user=dict(owner, id=42))
    paused = dict(issue, number=9, labels=[{"name": queue.ATTENTION}])
    assert queue.select_request([other, paused, issue]) == issue
    assert queue.select_request([other, paused]) is None


@pytest.mark.parametrize("critical_path", [
    ".github/workflows/android-preview.yml",
    "android/app/build.gradle.kts",
    "tests/test_android_preview_release.py",
    "pe/.codex/config.toml",
    "scripts/android-request-queue.py",
])
def test_automation_cannot_publish_infrastructure_edits(critical_path):
    app_path = "android/app/src/main/res/values/strings.xml"
    assert queue.eligible_for_auto_merge([app_path])
    assert not queue.eligible_for_auto_merge([app_path, critical_path])
