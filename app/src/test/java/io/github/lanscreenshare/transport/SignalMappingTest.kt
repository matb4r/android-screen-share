package io.github.lanscreenshare.transport

import io.github.lanscreenshare.lan.SignalMessage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SignalMappingTest {
    @Test
    fun acceptsOnlyReceiveOnlyVideoOffers() {
        val video = "v=0\r\nm=video 9 UDP/TLS/RTP/SAVPF 96\r\na=recvonly\r\n"
        assertTrue(isScreenOffer(video))
        assertFalse(isScreenOffer(video.replace("recvonly", "sendrecv")))
        assertFalse(isScreenOffer(video + "m=audio 9 UDP/TLS/RTP/SAVPF 111\r\n"))
        assertFalse(isScreenOffer("not an offer"))
    }

    @Test
    fun preservesIceCandidateFields() {
        val signal = SignalMessage.Ice("candidate:1", "video", 0)
        assertEquals(signal, signal.toRtcCandidate().toSignal())
    }
}
