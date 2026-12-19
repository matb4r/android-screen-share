package io.github.lanscreenshare.transport

import io.github.lanscreenshare.lan.SignalMessage
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import org.webrtc.DataChannel
import org.webrtc.IceCandidate
import org.webrtc.MediaConstraints
import org.webrtc.MediaStream
import org.webrtc.MediaStreamTrack
import org.webrtc.PeerConnection
import org.webrtc.PeerConnectionFactory
import org.webrtc.RtpParameters
import org.webrtc.RtpTransceiver
import org.webrtc.SdpObserver
import org.webrtc.SessionDescription
import org.webrtc.VideoTrack
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

fun interface ScreenVideoSource {
    fun track(): VideoTrack
}

internal data class ScreenEncodingSample(
    val framesEncoded: Long,
    val framesSent: Long,
    val quantizerSum: Long?,
    val bytesSent: Long,
    val targetQuantizer: Int?,
)

internal typealias ScreenQualityProbe = ((ScreenEncodingSample?) -> Unit) -> Unit

class ScreenPeer(
    factory: PeerConnectionFactory,
    private val source: ScreenVideoSource,
    onConnectionState: (PeerConnection.PeerConnectionState) -> Unit = {},
) {
    private val candidates = Channel<SignalMessage.Ice>(128)
    private var connection: PeerConnection? =
        checkNotNull(
            factory.createPeerConnection(
                PeerConnection.RTCConfiguration(emptyList()).apply {
                    sdpSemantics = PeerConnection.SdpSemantics.UNIFIED_PLAN
                },
                ScreenObserver({ candidates.trySend(it.toSignal()) }, onConnectionState),
            ),
        ) { "WebRTC peer creation failed" }

    suspend fun acceptOffer(offerSdp: String): String {
        require(isScreenOffer(offerSdp)) { "Expected a receive-only video offer" }
        val peer = checkNotNull(connection)
        setDescription { peer.setRemoteDescription(it, SessionDescription(SessionDescription.Type.OFFER, offerSdp)) }
        val video = peer.transceivers.single()
        check(video.mediaType == MediaStreamTrack.MediaType.MEDIA_TYPE_VIDEO)
        val sender = video.sender
        check(sender.setTrack(source.track(), false))
        check(video.setDirection(RtpTransceiver.RtpTransceiverDirection.SEND_ONLY))
        val answer =
            suspendCancellableCoroutine { continuation ->
                peer.createAnswer(
                    object : SdpCallback() {
                        override fun onCreateSuccess(description: SessionDescription) = continuation.resume(description)

                        override fun onCreateFailure(error: String) = continuation.resumeWithException(IllegalStateException(error))
                    },
                    MediaConstraints(),
                )
            }
        setDescription { peer.setLocalDescription(it, answer) }
        val parameters = sender.parameters
        parameters.encodings.singleOrNull()?.maxBitrateBps = MAX_SCREEN_BITRATE_BPS
        parameters.degradationPreference = RtpParameters.DegradationPreference.MAINTAIN_FRAMERATE
        check(sender.setParameters(parameters)) { "Unable to configure WebRTC screen encoding" }
        return answer.description
    }

    fun localIceCandidates() = candidates.receiveAsFlow()

    fun addRemoteIce(candidate: SignalMessage.Ice): Boolean = connection?.addIceCandidate(candidate.toRtcCandidate()) ?: false

    internal fun readEncodingSample(onSample: (ScreenEncodingSample?) -> Unit) {
        val peer = connection
        if (peer == null) {
            onSample(null)
            return
        }
        peer.getStats { report ->
            val stats = report.statsMap
            val video =
                stats.values
                    .firstOrNull {
                        it.type == "outbound-rtp" && it.members["kind"] == "video"
                    }?.members
            if (video == null) {
                onSample(null)
                return@getStats
            }
            val encoded = (video["framesEncoded"] as? Number)?.toLong()
            val sent = (video["framesSent"] as? Number)?.toLong()
            val bytes = (video["bytesSent"] as? Number)?.toLong()
            if (encoded == null || sent == null || bytes == null) {
                onSample(null)
            } else {
                // These are WebRTC's still-frame convergence targets for its software codecs.
                val codec = (video["codecId"] as? String)?.let(stats::get)
                val target =
                    when ((codec?.members?.get("mimeType") as? String)?.lowercase()) {
                        "video/vp8" -> 15
                        "video/vp9" -> 32
                        "video/av1" -> 60
                        else -> null
                    }
                onSample(ScreenEncodingSample(encoded, sent, (video["qpSum"] as? Number)?.toLong(), bytes, target))
            }
        }
    }

    fun close() {
        val peer = connection ?: return
        connection = null
        candidates.close()
        peer.dispose()
    }

    private suspend fun setDescription(set: (SdpObserver) -> Unit): Unit =
        suspendCancellableCoroutine { continuation ->
            set(
                object : SdpCallback() {
                    override fun onSetSuccess() = continuation.resume(Unit)

                    override fun onSetFailure(error: String) = continuation.resumeWithException(IllegalStateException(error))
                },
            )
        }

    private companion object {
        // Let detailed frames use LAN bandwidth as congestion control makes it available.
        const val MAX_SCREEN_BITRATE_BPS = 10_000_000
    }
}

internal fun isScreenOffer(sdp: String): Boolean {
    val lines = sdp.lineSequence().toList()
    val media = lines.filter { it.startsWith("m=") }
    return lines.firstOrNull() == "v=0" &&
        media.size == 1 &&
        media.single().startsWith("m=video ") &&
        "a=recvonly" in lines &&
        lines.none { it in setOf("a=sendrecv", "a=sendonly", "a=inactive") }
}

internal fun SignalMessage.Ice.toRtcCandidate(): IceCandidate = IceCandidate(sdpMid, sdpMLineIndex, candidate)

internal fun IceCandidate.toSignal(): SignalMessage.Ice = SignalMessage.Ice(sdp, sdpMid, sdpMLineIndex)

private open class SdpCallback : SdpObserver {
    override fun onCreateSuccess(description: SessionDescription) {}

    override fun onSetSuccess() {}

    override fun onCreateFailure(error: String) {}

    override fun onSetFailure(error: String) {}
}

private class ScreenObserver(
    private val candidate: (IceCandidate) -> Unit,
    private val connectionState: (PeerConnection.PeerConnectionState) -> Unit,
) : PeerConnection.Observer {
    override fun onConnectionChange(state: PeerConnection.PeerConnectionState) = connectionState(state)

    override fun onIceCandidate(ice: IceCandidate) = candidate(ice)

    override fun onIceCandidatesRemoved(candidates: Array<out IceCandidate>) {}

    override fun onSignalingChange(state: PeerConnection.SignalingState) {}

    override fun onIceConnectionChange(state: PeerConnection.IceConnectionState) {}

    override fun onIceConnectionReceivingChange(receiving: Boolean) {}

    override fun onIceGatheringChange(state: PeerConnection.IceGatheringState) {}

    override fun onAddStream(stream: MediaStream) {}

    override fun onRemoveStream(stream: MediaStream) {}

    override fun onDataChannel(channel: DataChannel) {}

    override fun onRenegotiationNeeded() {}
}
