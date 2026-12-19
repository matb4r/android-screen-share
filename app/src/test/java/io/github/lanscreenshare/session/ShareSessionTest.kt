package io.github.lanscreenshare.session

import org.junit.Assert.assertEquals
import org.junit.Test

class ShareSessionTest {
    @Test
    fun connectsRejoinsAndStops() {
        val session =
            ShareSession(ShareSessionState.Idle)
                .transitionTo(ShareSessionState.Starting)
                .transitionTo(ShareSessionState.WaitingForReceiver)
                .transitionTo(ShareSessionState.Connected)
                .transitionTo(ShareSessionState.Reconnecting)
                .transitionTo(ShareSessionState.Connected)
                .transitionTo(ShareSessionState.Stopping)
                .transitionTo(ShareSessionState.Idle)

        assertEquals(ShareSessionState.Idle, session.state)
    }

    @Test(expected = IllegalStateException::class)
    fun cannotConnectFromIdle() {
        ShareSession(ShareSessionState.Idle).transitionTo(ShareSessionState.Connected)
    }

    @Test
    fun canRetryAfterFailure() {
        val session =
            ShareSession(ShareSessionState.Starting)
                .transitionTo(ShareSessionState.Failed)
                .transitionTo(ShareSessionState.Starting)
        assertEquals(ShareSessionState.Starting, session.state)
    }
}
