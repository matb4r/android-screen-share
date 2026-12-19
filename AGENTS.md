# LAN Screen Share

Use the Android app for capture, session policy, local hosting, and transport. Keep the receiver in `web/`. Coordinate message changes across both decoders and the shared fixtures in `protocol/`. Use synthetic frames in automated tests.

Screen data stays on the local network. Pairing is optional and off by default. Keep signing keys, credentials, and personal device data out of version control.

Name the Preview APK `lan-screen-share-preview.apk` for handoffs. Keep the version number in the app metadata only.

Run `./scripts/verify.sh` before handing off changes. Run Android instrumentation on an emulator or device when available.
