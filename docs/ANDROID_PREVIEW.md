# Android preview

Bookmark the [Android preview release](https://github.com/p-prakhar/portfolio-rebalancing/releases/tag/android-preview). Use the download link in the release notes. The APK is for ARM64 Android phones. The first install adds **Portfolio Engine Preview** alongside the regular app. Future preview APKs update the Preview app in place.

## Request a change

On your phone, sign in to GitHub as `p-prakhar` and open the
[Android request form](https://github.com/p-prakhar/portfolio-rebalancing/issues/new?template=android-request.yml).
Fill in the change and how you will test it, then submit. The issue is public. If using GitHub Mobile's
general **New issue** screen, add the `apk-request` label yourself.

The laptop processes one open request at a time. It opens a PR, waits for both CI checks, and merges
application and test changes after they pass. Work that touches build, release or configuration files
needs a reviewed Codex task. Requests with `apk-needs-attention` are skipped. Check the issue for details.

To work interactively instead, start a fresh Codex task for each feature and select a Cloud environment
linked to `p-prakhar/portfolio-rebalancing`. Paste the request issue link and ask for a PR against `main`.

## Validate and publish

GitHub runs Python tests, Android unit tests and an unsigned ARM64 APK build on each PR to `main`. Queue GitHub auto-merge after reviewing routine changes. Review and merge CI, signing and dependency changes explicitly. After merge, a fresh successful run on `main` signs the APK using the `android-preview` environment and publishes it. A failed run leaves the previous verified APK available. To rebuild after a failed publication, use **Run workflow** on the Android preview workflow with main selected. This assigns a fresh preview version.

The preview key is dedicated to `app.portfolioengine.preview`. Keep the environment's `PREVIEW_KEYSTORE` and `PREVIEW_STORE_PASSWORD` secrets and its expected `PREVIEW_CERT_SHA256` variable stable across builds. The original app still uses `app.portfolioengine` and requires its original signing key for upgrades. The release notes link to the actual build commit because the release tag stays fixed.

## Laptop queue

The user service uses the existing local Codex ChatGPT login and GitHub CLI keyring login. Keep the
laptop awake and online. After a restart, sign in to the desktop and unlock the keyring if asked.
The service reads public issue text only from the repository owner's account. Codex has a scoped
temporary checkout with network access disabled for its commands. The queue process creates the PR and
merges the exact commit it submitted after the required checks pass. The signing job runs on GitHub.

Install the checked-in service as a user unit and copy the Python script to
`~/.local/share/portfolio-engine-queue/android-request-queue.py`. Create a Python 3.12 virtual
environment at `~/.local/share/portfolio-engine-queue/venv` and install `requirements-ci.txt` in it.
Enable and start `portfolio-android-queue.service` with `systemctl --user`.
