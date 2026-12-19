# LAN Screen Share

![LAN Screen Share app icon](docs/app-icon.png)

Share an Android screen to a browser on the same Wi-Fi network. Open the receiver in its own browser window to share it in Zoom or another meeting app.

The app requires Android 10 or later. It hosts the receiver on the Android device, so viewers only need a browser.

## Download

On GitHub, open **Releases** and download `lan-screen-share-preview.apk` from the release's **Assets**. Open the APK on your Android device to install it, then follow [Share your screen](#share-your-screen).

## Setup

Install JDK 17, Android SDK Platform 35, Android SDK Build Tools 35.0.0, and the Node version in `.nvmrc`. Set `JAVA_HOME` to the JDK and `ANDROID_HOME` to the SDK. Add the JDK `bin` and Android SDK `platform-tools` directories to your `PATH`.

```sh
cd web
npm ci
```

## Build

From the repository root, run `./gradlew :app:assembleDebug`. Gradle builds the receiver and packages its assets in the APK. With an Android device attached, use `./gradlew :app:installDebug`.

To build only the browser assets, run `npm run build` from `web/`.

## Share your screen

1. Connect the tablet and Mac to the same trusted private Wi-Fi network. On Android, open **LAN Screen Share** and tap **Start**.
2. On the Mac, open the address shown on Android in your browser, usually `http://lan-share.local:8888`. If you enabled **Require pairing code** before starting, enter the displayed code.
3. When Android shows **Receiver ready**, tap **Share screen** and approve the Android prompt to share the whole screen.
4. To end the session, tap **Stop** on Android, in the browser, or in the foreground notification if Android notifications are allowed.

## Tests

From `web/`, run `npx playwright install chromium firefox webkit` to install the test browsers. On Linux, add `--with-deps` after `install` to install their system libraries as well.

Run `./scripts/verify.sh` for the doc checks, web type checks, lint, unit tests, browser integration tests, Kotlin formatting, Android lint, and APK builds. With a device or emulator connected, the script also runs Android instrumentation.

GitHub Actions runs Chromium, Firefox, and the API 35 emulator on Linux, and WebKit (Safari's engine) on macOS. To select a browser locally, pass `--project` to `verify.sh`, for example `./scripts/verify.sh --project webkit`.

Chrome on macOS was verified with a physical Android tablet, including the predictable receiver address. The emulator checks cover Android capture consent, notification Stop, and synthetic WebRTC video.

## Privacy and pairing

Media is sent directly over the local network using WebRTC. Pairing-code protection is off by default, so the first receiver can join without a code. Enable the switch before starting a share to require a one-use code. See [SECURITY.md](SECURITY.md) for the trust boundary.

## Network troubleshooting

The app tries ports 8888, 7777, 8080, and 8000 in that order. Use the displayed port if 8888 is busy. The tablet advertises `lan-share.local` using multicast DNS while the share is running. If the name fails to resolve, use the displayed Wi-Fi IP address and port.

If the page cannot load, check the exact address shown on Android and confirm the network allows devices to reach one another. Guest Wi-Fi isolation, VPN policy, and local firewall rules can block access. If Android reports that its Wi-Fi address changed, stop and start the share to get a new URL. After a brief interruption on the same address, the existing tab tries to reconnect. If you click Stop while the browser is reconnecting, it sends the request when the connection returns. Stop on Android to end capture immediately.

## Contributing

See [CONTRIBUTING.md](CONTRIBUTING.md) for development and smoke-test guidance and the [maintainer release guide](docs/RELEASING.md) for publication and APK handoffs.

## License

The LAN Screen Share project is licensed under the [GNU General Public License, version 3 only](LICENSE) (`GPL-3.0-only`). See [third-party components](CONTRIBUTING.md#third-party-components) for upstream licenses.
