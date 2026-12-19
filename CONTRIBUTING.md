# Contributing

Use the toolchain versions and test commands in [README.md](README.md). Run `./scripts/verify.sh` before submitting changes. Attach an API 35 emulator or device to include Android instrumentation.

Keep screen capture and peer lifecycle in Android, receiver UI in `web/`, and message shapes in [protocol/v1.md](protocol/v1.md). Update shared protocol fixtures and both decoders when editing the wire format. Use generated video in automated checks.

For a local Android-to-browser smoke test, use a tablet or emulator whose Wi-Fi address can be reached from Chrome on a Mac. Start the session and follow the README. Check that the page loads over the displayed HTTP origin, the WebSocket connects, and the video advances. Rotate or resize the shared content, briefly interrupt Wi-Fi, then stop from Chrome. Repeat with pairing enabled and check that a second tab cannot take over. When the chooser offers both capture modes, repeat with the full display and with a single app. If Android shows its screen-sharing status chip, stop there and confirm that the browser session closes. When using an emulator, the host must have a route to the guest Wi-Fi IP.

Use GitHub issues for ordinary bugs and feature requests. For suspected vulnerabilities, follow [SECURITY.md](SECURITY.md). Use synthetic or redacted examples when sharing logs or screenshots.

Contributions to LAN Screen Share are distributed under the project's [GPL-3.0-only license](LICENSE).

## Third-party components

The checked-in Gradle Wrapper is distributed under Apache-2.0. Its scripts carry their own license headers, and `gradle-wrapper.jar` includes `META-INF/LICENSE`.

The Android app uses the WebRTC Android SDK published by [webrtc-sdk/android](https://github.com/webrtc-sdk/android/releases/tag/v150.7871.09). The pinned AAR supports Android API 21 and above and includes ARM and x86 libraries in 32-bit and 64-bit variants. See the [WebRTC license and notices](https://github.com/webrtc-sdk/webrtc/tree/bcc1cac333) for upstream terms.
