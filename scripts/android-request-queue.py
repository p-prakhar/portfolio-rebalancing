"""Process owner-authored Android requests on a trusted laptop, one at a time."""

import fcntl
import hashlib
import json
import os
import subprocess
import tempfile
import time
from pathlib import Path

REPO = "p-prakhar/portfolio-rebalancing"
OWNER, OWNER_ID = "p-prakhar", 95227201
STATE = Path.home() / ".local/share/portfolio-engine-queue"
CODEX = Path.home() / ".local/bin/codex"
ATTENTION = "apk-needs-attention"
CHECKS = {"Python unit tests", "Android unit tests and ARM64 APK"}


def command(*args, cwd=None, **kwargs):
    return subprocess.run(args, cwd=cwd, text=True, check=True, **kwargs).stdout


def gh(*args):
    return command("gh", *args, capture_output=True).strip()


def api(path):
    return json.loads(gh("api", f"repos/{REPO}/{path}"))


def needs_attention(number, reason):
    gh("issue", "edit", str(number), "-R", REPO, "--add-label", ATTENTION)
    gh("issue", "comment", str(number), "-R", REPO, "--body", reason)


def select_request(issues):
    return next(
        (issue for issue in issues if
         "pull_request" not in issue and issue["user"]["id"] == OWNER_ID
         and issue["user"]["login"] == OWNER and issue["body"]
         and all(label["name"] != ATTENTION for label in issue["labels"])),
        None,
    )


def run_agent(issue, worktree, log):
    python_dir = STATE / "venv/bin"
    scratch = worktree.parent / "tmp"
    scratch.mkdir()
    profile = (
        'permissions.android-queue.filesystem={":minimal"="read", '
        '":workspace_roots"={"."="write", ".git"="read"}, '
        f'{json.dumps(str(CODEX.resolve().parent))}="read", '
        f'{json.dumps(str(STATE / "venv"))}="read", '
        f'{json.dumps(str(scratch))}="write"}}'
    )
    prompt = (
        "Implement this owner-submitted feature request for Portfolio Engine. "
        "Follow AGENTS.md. Work only in this checkout, with local files and fictional data. "
        "Implement the smallest relevant change and run focused tests. "
        "Leave changes for the queue to commit. Do not push, change credentials, or edit Git configuration. "
        "If the request needs a decision or is out of scope, leave no edits and report the blocker.\n\n"
        f"Issue #{issue['number']} — {issue['title']}\n\n{issue['body']}"
    )
    env = {
        "HOME": str(Path.home()),
        "PATH": f"{python_dir}:{CODEX.resolve().parent}:/usr/bin:/bin",
        "LANG": "C.UTF-8",
        "XDG_RUNTIME_DIR": os.environ.get("XDG_RUNTIME_DIR", f"/run/user/{os.getuid()}"),
    }
    command(
        str(CODEX), "exec", "--ephemeral", "--ignore-user-config", "--disable", "hooks",
        "-c", 'approval_policy="never"',
        "-c", 'default_permissions="android-queue"',
        "-c", profile,
        "-c", "permissions.android-queue.network.enabled=false",
        "-c", 'shell_environment_policy.inherit="core"',
        "-c", f'shell_environment_policy.set.TMPDIR={json.dumps(str(scratch))}',
        "-c", f'shell_environment_policy.set.PATH={json.dumps(env["PATH"])}',
        "-c", 'web_search="disabled"',
        "-", cwd=worktree, input=prompt, stdout=log, stderr=subprocess.STDOUT,
        env=env, timeout=35 * 60,
    )


def eligible_for_auto_merge(paths):
    allowed = ("pe/", "tests/", "android/app/src/main/java/", "android/app/src/main/res/")
    return bool(paths) and all(
        path.startswith(allowed) and path not in {"tests/test_android_preview_release.py", "tests/test_android_request_queue.py"}
        and not any(part.startswith(".") for part in Path(path).parts)
        for path in paths
    )


def has_required_checks():
    rules = api("branches/main/protection")
    checks = rules["required_status_checks"]
    expected = {(context, 15368) for context in CHECKS}
    return (
        rules["enforce_admins"]["enabled"] and checks["strict"]
        and expected <= {(c["context"], c["app_id"]) for c in checks["checks"]}
    )


def existing_pr(branch):
    return next(
        iter(api(f"pulls?state=all&head={OWNER}:{branch}&base=main")),
        None,
    )


def request_digest(issue):
    payload = json.dumps([issue["title"], issue["body"]], ensure_ascii=False).encode()
    return hashlib.sha256(payload).hexdigest()


def request_record(number):
    return STATE / f"request-{number}.json"


def open_request_pr(issue, branch, planned):
    number = issue["number"]
    if planned["request_digest"] != request_digest(issue):
        needs_attention(number, "The request changed before the pull request was opened. Please review the proposal.")
        return
    url = gh("pr", "create", "-R", REPO, "--base", "main", "--head", branch,
             "--title", f"Android request #{number}", "--body",
             f"Closes #{number}.\n\nThe Android preview is published after validation and merge.")
    gh("issue", "comment", str(number), "-R", REPO,
       "--body", f"Opened {url}. The queue will merge this change after both required checks pass.")


def monitor(issue, pr):
    number = issue["number"]
    if pr["merged_at"]:
        gh("issue", "close", str(number), "-R", REPO)
    elif pr["state"] == "closed":
        needs_attention(number, f"The draft change was closed. See {pr['html_url']}.")
    else:
        view = json.loads(gh(
            "pr", "view", pr["html_url"], "-R", REPO,
            "--json", "statusCheckRollup,mergeStateStatus,headRefOid",
        ))
        checks = {check["name"]: check.get("conclusion") for check in view["statusCheckRollup"]
                  if check.get("workflowName") == "Android preview" and check["name"] in CHECKS}
        record = request_record(number)
        if any(result in {"FAILURE", "TIMED_OUT", "CANCELLED", "ACTION_REQUIRED"}
               for result in checks.values()):
            needs_attention(number, f"GitHub validation needs attention. See {pr['html_url']}/checks.")
        elif view["mergeStateStatus"] in {"DIRTY", "BEHIND"}:
            needs_attention(number, f"Main advanced and the proposal needs an update. See {pr['html_url']}.")
        elif record.is_file() and view["mergeStateStatus"] == "CLEAN":
            planned = json.loads(record.read_text())
            head = planned["head"]
            if head != view["headRefOid"]:
                needs_attention(number, f"The PR head changed after the queue submitted it. See {pr['html_url']}.")
            elif planned["request_digest"] != request_digest(issue):
                needs_attention(number, f"The issue text changed after the queue submitted the PR. See {pr['html_url']}.")
            elif all(checks.get(check) == "SUCCESS" for check in CHECKS) and has_required_checks():
                gh("pr", "merge", pr["html_url"], "-R", REPO, "--squash", "--match-head-commit", head)


def implement(issue, branch, root):
    number = issue["number"]
    with tempfile.TemporaryDirectory(dir=root) as folder, (root / "last-agent.log").open("w") as log:
        worktree = Path(folder) / "source"
        command("git", "clone", "--depth=1", "--branch=main", f"https://github.com/{REPO}.git", str(worktree))
        command("git", "switch", "-c", branch, cwd=worktree)
        try:
            run_agent(issue, worktree, log)
        except (subprocess.CalledProcessError, subprocess.TimeoutExpired):
            needs_attention(number, "The laptop coding task did not finish. Check the queue’s local log.")
            return

        git = ("git", "-c", "core.hooksPath=/dev/null")
        command(*git, "add", "-A", cwd=worktree)
        paths = command(*git, "diff", "--cached", "--name-only", "--no-renames", "-z", cwd=worktree,
                        capture_output=True).rstrip("\0").split("\0")
        if paths == [""]:
            needs_attention(number, "The coding task did not produce a change. Check the queue’s local log.")
            return
        if not eligible_for_auto_merge(paths) or any((worktree / path).is_symlink() for path in paths):
            needs_attention(number, "The request touched files outside the application or test scope. Please use a reviewed Codex task for this change.")
            return
        command(*git, "diff", "--cached", "--check", cwd=worktree)
        command(*git, "-c", "user.name=Prakhar", "-c",
                f"user.email={OWNER_ID}+{OWNER}@users.noreply.github.com", "commit",
                "-m", f"Implement Android request #{number}", cwd=worktree)
        head = command(*git, "rev-parse", "HEAD", cwd=worktree, capture_output=True).strip()

        # Check the live request again before publishing any work based on it.
        live = api(f"issues/{number}")
        labels = {label["name"] for label in live["labels"]}
        digest = request_digest(issue)
        if live["state"] != "open" or "apk-request" not in labels or ATTENTION in labels:
            return
        if request_digest(live) != digest:
            return
        planned = {"head": head, "request_digest": digest}
        record = request_record(number)
        pending = record.with_suffix(".tmp")
        pending.write_text(json.dumps(planned))
        pending.replace(record)
        command(*git, "push", "origin", f"HEAD:refs/heads/{branch}", cwd=worktree)
        open_request_pr(issue, branch, planned)


def poll():
    with (STATE / "queue.lock").open("w") as lock:
        try:
            fcntl.flock(lock, fcntl.LOCK_EX | fcntl.LOCK_NB)
        except BlockingIOError:
            return
        issue = select_request(api(
            f"issues?state=open&labels=apk-request&creator={OWNER}"
            "&sort=created&direction=asc&per_page=100"
        ))
        if issue is None:
            return

        branch = f"codex/apk-request-{issue['number']}"
        pr = existing_pr(branch)
        if pr is not None:
            monitor(issue, pr)
            return
        ref = f"refs/heads/{branch}"
        remote = next((item for item in api(f"git/matching-refs/heads/{branch}")
                       if item["ref"] == ref), None)
        if remote is None:
            implement(issue, branch, STATE)
            return

        number = issue["number"]
        record = request_record(number)
        planned = json.loads(record.read_text()) if record.is_file() else {}
        if remote["object"]["sha"] == planned.get("head"):
            open_request_pr(issue, branch, planned)
        else:
            needs_attention(number, "The request branch already exists and needs owner review.")


def main():
    os.umask(0o077)
    STATE.mkdir(mode=0o700, parents=True, exist_ok=True)
    while True:
        try:
            poll()
        except (subprocess.SubprocessError, OSError, ValueError) as error:
            print(f"Android request queue: {type(error).__name__}", flush=True)
        time.sleep(90)


if __name__ == "__main__":
    main()
