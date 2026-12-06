# Portfolio Engine

- Start work from current main in an isolated branch or worktree. Keep each pull request focused on one request.
- Keep real holdings, profiles, broker exports, signing material and credentials outside the repository. Use fictional fixtures.
- Run `python -m pytest -q tests`. For Android or shared-engine changes, also run `cd android && bash gradlew :app:testDebugUnitTest` when the Android toolchain is available.
- Open a pull request against main and link the request issue if supplied. GitHub requires the Python and Android checks before merge once the branch policy is active.
- The owner may queue auto-merge for application changes. Changes to workflows, build or dependency configuration, tests that act as release gates, signing, or access controls require an explicit owner merge.
- The Android preview is signed and published by GitHub after a successful run on main. Report missing tools or failed checks in the pull request.
