# Security

Run the app on a trusted private Wi-Fi network. The Android app binds its receiver page and signaling listener to its Wi-Fi IPv4 address. A device that can reach that address can request the page. With pairing disabled, the first receiver can join without a code. When pairing is enabled, the code is consumed by the first join. The admitted tab gets a random reconnect token in session storage, and the session reserves its single viewer slot until the share ends.

The pairing code does not authenticate the transport. The receiver page and signaling use local HTTP and WebSocket, so a party that can inspect or modify traffic on the network may read or alter signaling. WebRTC encrypts media with DTLS-SRTP. The app uses direct ICE with no configured STUN or TURN service, cloud signaling, analytics, recordings, or screen-frame uploads.

Android requests system capture consent for every new capture. Stop in the app, the connected receiver, or its foreground notification when Android allows notifications. Those actions stop capture and shut down the receiver endpoint.

## Reporting a vulnerability

On GitHub, open the repository's **Security** tab, choose **Advisories**, and select **Report a vulnerability** to contact maintainers privately. Include the affected app version, Android version, browser, and steps to reproduce the issue using synthetic screen content. Keep vulnerability details, pairing codes, reconnect tokens, and captured screen content out of public issues.
