# Releasing LAN Screen Share

## Publish the source repository

1. Confirm the rights to publish the project source under [GPL-3.0-only](../LICENSE).
2. Review the files and commit metadata that will be pushed. Exclude signing material, credentials, local configuration, APKs, and personal device data. Git preserves author and committer email addresses in commits.
3. Create an empty private GitHub repository and push the intended branch. Confirm the first GitHub Actions run passes, including Android instrumentation. Require the `verify` and `webkit` jobs to pass before merging changes to the default branch.
4. Make the repository public and enable [private vulnerability reporting](https://docs.github.com/en/code-security/how-tos/report-and-fix-vulnerabilities/configure-vulnerability-reporting/configure-for-a-repository) in its settings. Check the reporting path in [SECURITY.md](../SECURITY.md) from an account without repository write access.

## Prepare a Preview APK

1. Check out the commit for the handoff. Set `versionCode` and `versionName` in [app/build.gradle.kts](../app/build.gradle.kts) if a version update is needed.
2. Follow the [build setup](../README.md#setup). Run `./scripts/verify.sh` and confirm that Android instrumentation passes locally or in the Verify workflow for the same commit.
3. For a local Preview handoff, copy `app/build/outputs/apk/debug/app-debug.apk` to `lan-screen-share-preview.apk` after verification. The local debug signing key is specific to the build environment. Android requires the same signing identity for in-place updates.
4. For a public Preview, build and sign the APK with a maintainer-controlled key kept outside the repository. Attach it as `lan-screen-share-preview.apk` under **Assets** on a GitHub Release. Include the license and applicable notices for the exact bundled dependencies, including the [WebRTC SDK's upstream notices](https://github.com/webrtc-sdk/webrtc/tree/bcc1cac333). Publish the corresponding source and build scripts alongside the binary and identify the source commit in the release notes. See [GPLv3 section 6](../LICENSE) for binary distribution terms.
