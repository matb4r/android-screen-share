package io.github.lanscreenshare.session

enum class ShareSessionState {
    Idle,
    Starting,
    WaitingForReceiver,
    Connected,
    Reconnecting,
    Stopping,
    Failed,
}

class ShareSession(
    val state: ShareSessionState = ShareSessionState.Idle,
) {
    fun transitionTo(next: ShareSessionState): ShareSession {
        val allowed =
            when (state) {
                ShareSessionState.Idle -> setOf(ShareSessionState.Starting)
                ShareSessionState.Starting ->
                    setOf(
                        ShareSessionState.WaitingForReceiver,
                        ShareSessionState.Stopping,
                        ShareSessionState.Failed,
                    )
                ShareSessionState.WaitingForReceiver ->
                    setOf(
                        ShareSessionState.Connected,
                        ShareSessionState.Stopping,
                        ShareSessionState.Failed,
                    )
                ShareSessionState.Connected -> setOf(ShareSessionState.Reconnecting, ShareSessionState.Stopping, ShareSessionState.Failed)
                ShareSessionState.Reconnecting -> setOf(ShareSessionState.Connected, ShareSessionState.Stopping, ShareSessionState.Failed)
                ShareSessionState.Stopping -> setOf(ShareSessionState.Idle, ShareSessionState.Failed)
                ShareSessionState.Failed -> setOf(ShareSessionState.Starting, ShareSessionState.Idle)
            }
        check(next in allowed) { "Invalid share session transition from $state to $next" }
        return ShareSession(next)
    }
}
