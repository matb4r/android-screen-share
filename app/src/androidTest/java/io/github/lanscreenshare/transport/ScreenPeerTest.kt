package io.github.lanscreenshare.transport

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeout
import org.junit.Test
import org.junit.runner.RunWith
import org.webrtc.DataChannel
import org.webrtc.IceCandidate
import org.webrtc.JavaI420Buffer
import org.webrtc.MediaConstraints
import org.webrtc.MediaStream
import org.webrtc.MediaStreamTrack
import org.webrtc.PeerConnection
import org.webrtc.PeerConnectionFactory
import org.webrtc.RtpTransceiver
import org.webrtc.SdpObserver
import org.webrtc.SessionDescription
import org.webrtc.SoftwareVideoDecoderFactory
import org.webrtc.SoftwareVideoEncoderFactory
import org.webrtc.VideoFrame
import org.webrtc.VideoSource
import org.webrtc.VideoTrack
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

@RunWith(AndroidJUnit4::class)
class ScreenPeerTest {
    @Test
    fun sendsSyntheticVideoOverWebRtc() {
        runBlocking {
            val context = InstrumentationRegistry.getInstrumentation().targetContext
            PeerConnectionFactory.initialize(PeerConnectionFactory.InitializationOptions.builder(context).createInitializationOptions())
            val factory =
                PeerConnectionFactory
                    .builder()
                    .setVideoEncoderFactory(SoftwareVideoEncoderFactory())
                    .setVideoDecoderFactory(SoftwareVideoDecoderFactory())
                    .createPeerConnectionFactory()
            val source = factory.createVideoSource(true)
            val track = factory.createVideoTrack("synthetic-screen", source)
            val sender = ScreenPeer(factory, ScreenVideoSource { track })
            val observer = ReceivingObserver()
            val browser =
                checkNotNull(
                    factory.createPeerConnection(
                        PeerConnection.RTCConfiguration(emptyList()).apply {
                            sdpSemantics = PeerConnection.SdpSemantics.UNIFIED_PLAN
                        },
                        observer,
                    ),
                )
            try {
                withTimeout(20_000) {
                    browser.addTransceiver(
                        MediaStreamTrack.MediaType.MEDIA_TYPE_VIDEO,
                        RtpTransceiver.RtpTransceiverInit(RtpTransceiver.RtpTransceiverDirection.RECV_ONLY),
                    )
                    val offer = createOffer(browser)
                    setDescription { browser.setLocalDescription(it, offer) }
                    val answer = sender.acceptOffer(offer.description)
                    setDescription { browser.setRemoteDescription(it, SessionDescription(SessionDescription.Type.ANSWER, answer)) }
                    val fromSender = launch { sender.localIceCandidates().collect { browser.addIceCandidate(it.toRtcCandidate()) } }
                    val fromBrowser = launch { for (candidate in observer.candidates) sender.addRemoteIce(candidate.toSignal()) }
                    source.capturerObserver.onCapturerStarted(true)
                    try {
                        sendFrames(source, observer, 320, 180)
                        sendFrames(source, observer, 180, 320)
                    } finally {
                        source.capturerObserver.onCapturerStopped()
                        fromSender.cancelAndJoin()
                        fromBrowser.cancelAndJoin()
                    }
                }
            } finally {
                browser.dispose()
                observer.candidates.close()
                sender.close()
                track.dispose()
                source.dispose()
                factory.dispose()
            }
        }
    }

    private suspend fun sendFrames(
        source: VideoSource,
        observer: ReceivingObserver,
        width: Int,
        height: Int,
    ) {
        while (observer.frameSizes.tryReceive().getOrNull() != (width to height)) {
            val frame = VideoFrame(JavaI420Buffer.allocate(width, height), 0, System.nanoTime())
            try {
                source.capturerObserver.onFrameCaptured(frame)
            } finally {
                frame.release()
            }
            delay(33)
        }
    }

    private suspend fun createOffer(connection: PeerConnection): SessionDescription =
        suspendCancellableCoroutine { continuation ->
            connection.createOffer(
                object : TestSdpObserver() {
                    override fun onCreateSuccess(description: SessionDescription) = continuation.resume(description)

                    override fun onCreateFailure(error: String) = continuation.resumeWithException(IllegalStateException(error))
                },
                MediaConstraints(),
            )
        }

    private suspend fun setDescription(set: (SdpObserver) -> Unit): Unit =
        suspendCancellableCoroutine { continuation ->
            set(
                object : TestSdpObserver() {
                    override fun onSetSuccess() = continuation.resume(Unit)

                    override fun onSetFailure(error: String) = continuation.resumeWithException(IllegalStateException(error))
                },
            )
        }

    private class ReceivingObserver : PeerConnection.Observer {
        val candidates = Channel<IceCandidate>(128)
        val frameSizes = Channel<Pair<Int, Int>>(Channel.CONFLATED)

        override fun onTrack(transceiver: RtpTransceiver) {
            (transceiver.receiver.track() as? VideoTrack)?.addSink { frame ->
                frameSizes.trySend(frame.rotatedWidth to frame.rotatedHeight)
            }
        }

        override fun onIceCandidate(candidate: IceCandidate) {
            candidates.trySend(candidate)
        }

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

    private open class TestSdpObserver : SdpObserver {
        override fun onCreateSuccess(description: SessionDescription) {}

        override fun onSetSuccess() {}

        override fun onCreateFailure(error: String) {}

        override fun onSetFailure(error: String) {}
    }
}
