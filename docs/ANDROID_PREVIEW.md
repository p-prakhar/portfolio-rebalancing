# Android preview

Bookmark the [Android preview release](https://github.com/p-prakhar/portfolio-rebalancing/releases/tag/android-preview). Use the download link in the release notes. The APK is for ARM64 Android phones. The first install adds **Portfolio Engine Preview** alongside the regular app. Future preview APKs update the Preview app in place.

## Request a change

Start a fresh Codex task for each feature. On your phone, open ChatGPT, choose **Codex** and **Cloud**, then select a Codex environment linked to `p-prakhar/portfolio-rebalancing`. Describe the change and how to check it, then ask Codex to open a pull request against `main`.

You can also open an [Android request issue](https://github.com/p-prakhar/portfolio-rebalancing/issues/new?template=android-request.yml) from your phone. The issue is public. Paste its link into your Codex task to keep the discussion and PR together.

## Validate and publish

GitHub runs Python tests, Android unit tests and an unsigned ARM64 APK build on each PR to `main`. Queue GitHub auto-merge after reviewing routine changes. Review and merge CI, signing and dependency changes explicitly. After merge, a fresh successful run on `main` signs the APK using the `android-preview` environment and publishes it. A failed run leaves the previous verified APK available. To rebuild after a failed publication, use **Run workflow** on the Android preview workflow with main selected. This assigns a fresh preview version.

The preview key is dedicated to `app.portfolioengine.preview`. Keep the environment's `PREVIEW_KEYSTORE` and `PREVIEW_STORE_PASSWORD` secrets and its expected `PREVIEW_CERT_SHA256` variable stable across builds. The original app still uses `app.portfolioengine` and requires its original signing key for upgrades. The release notes link to the actual build commit because the release tag stays fixed.
