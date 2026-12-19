package io.github.lanscreenshare.capture

import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.Surface
import android.view.WindowManager
import androidx.annotation.RequiresApi
import io.github.lanscreenshare.transport.ScreenQualityProbe
import io.github.lanscreenshare.transport.ScreenVideoSource
import org.webrtc.DefaultVideoDecoderFactory
import org.webrtc.DefaultVideoEncoderFactory
import org.webrtc.EglBase
import org.webrtc.PeerConnectionFactory
import org.webrtc.SurfaceTextureHelper
import org.webrtc.VideoTrack

internal class ProjectionVideo(
    private val context: Context,
    private val onStopped: () -> Unit,
) : ScreenVideoSource,
    AutoCloseable {
    private val egl = EglBase.create()
    private var factoryResource: PeerConnectionFactory? = null
    private var texture: SurfaceTextureHelper? = null
    private var stillFrameRefresher: StillFrameRefresher? = null
    private var videoSource: org.webrtc.VideoSource? = null
    private var videoTrack: VideoTrack? = null
    private var projection: MediaProjection? = null
    private var surface: Surface? = null
    private var display: VirtualDisplay? = null
    private var size: CaptureSize? = null
    private var density: Int = 0
    private var closed = false

    val factory: PeerConnectionFactory
        get() = checkNotNull(factoryResource)

    private val callback =
        object : MediaProjection.Callback() {
            override fun onStop() = onStopped()

            @RequiresApi(34)
            override fun onCapturedContentResize(
                width: Int,
                height: Int,
            ) {
                resize(width, height)
            }
        }

    fun start(
        resultCode: Int,
        data: Intent,
    ) {
        PeerConnectionFactory.initialize(PeerConnectionFactory.InitializationOptions.builder(context).createInitializationOptions())
        factoryResource =
            PeerConnectionFactory
                .builder()
                // Back off encoding as paced packets accumulate and request a short playout buffer.
                .setFieldTrials(
                    "WebRTC-CongestionWindow/QueueSize:110,MinBitrate:30000,DropFrame:false/" +
                        "WebRTC-AddPacingToCongestionWindowPushback/Enabled/" +
                        "WebRTC-ProbingScreenshareBwe/1.0,280,80,40,-60,3/" +
                        "WebRTC-ForceSendPlayoutDelay/min_ms:0,max_ms:40/" +
                        "WebRTC-VideoRateControl/vp8_qp_max:54,trust_vp8:false/",
                ).setOptions(
                    PeerConnectionFactory.Options().apply {
                        networkIgnoreMask = PeerConnectionFactory.Options.ADAPTER_TYPE_WIFI.inv()
                    },
                ).setVideoEncoderFactory(DefaultVideoEncoderFactory(egl.eglBaseContext, true, true))
                // Native WebRTC uses the decoder factory when applying Firefox's video offer.
                .setVideoDecoderFactory(DefaultVideoDecoderFactory(egl.eglBaseContext))
                .createPeerConnectionFactory()
        val helper = checkNotNull(SurfaceTextureHelper.create("Screen capture", egl.eglBaseContext))
        texture = helper
        val source = factory.createVideoSource(true)
        videoSource = source
        videoTrack = factory.createVideoTrack("screen", source)

        val manager = context.getSystemService(MediaProjectionManager::class.java)
        val activeProjection = checkNotNull(manager.getMediaProjection(resultCode, data))
        projection = activeProjection
        activeProjection.registerCallback(callback, Handler(Looper.getMainLooper()))
        val bounds = displaySize()
        val initial = CaptureSize.from(bounds.first, bounds.second)
        density = context.resources.configuration.densityDpi
        size = initial
        helper.setTextureSize(initial.width, initial.height)
        val output = Surface(helper.surfaceTexture)
        surface = output
        display = createDisplay(activeProjection, initial, output)
        val refresher = StillFrameRefresher(helper, source.capturerObserver)
        stillFrameRefresher = refresher
        helper.startListening(refresher::onFrame)
        source.capturerObserver.onCapturerStarted(true)
    }

    fun setStillFrameQualityProbe(probe: ScreenQualityProbe?) {
        stillFrameRefresher?.setQualityProbe(probe)
    }

    fun configurationChanged(config: Configuration) {
        if (Build.VERSION.SDK_INT < 34) {
            val (width, height) = displaySize()
            resize(width, height, config.densityDpi)
        }
    }

    private fun resize(
        width: Int,
        height: Int,
        newDensity: Int = density,
    ) {
        if (closed || width <= 0 || height <= 0) return
        val current = display ?: return
        val next = CaptureSize.from(width, height)
        if (next == size && newDensity == density) return
        val helper = checkNotNull(texture)
        stillFrameRefresher?.invalidateTexture()
        helper.setTextureSize(next.width, next.height)
        val output = Surface(helper.surfaceTexture)
        val previous = surface
        try {
            if (Build.VERSION.SDK_INT < 31) {
                current.release()
                display = null
                density = newDensity
                display = createDisplay(checkNotNull(projection), next, output)
            } else {
                current.resize(next.width, next.height, newDensity)
                current.surface = output
            }
            surface = output
            size = next
            density = newDensity
            previous?.release()
        } catch (_: RuntimeException) {
            output.release()
            onStopped()
        }
    }

    private fun createDisplay(
        activeProjection: MediaProjection,
        size: CaptureSize,
        surface: Surface,
    ): VirtualDisplay =
        checkNotNull(
            activeProjection.createVirtualDisplay(
                "LAN Screen Share",
                size.width,
                size.height,
                density,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                surface,
                null,
                null,
            ),
        )

    private fun displaySize(): Pair<Int, Int> {
        val window = context.getSystemService(WindowManager::class.java)
        if (Build.VERSION.SDK_INT >= 30) {
            val bounds = window.maximumWindowMetrics.bounds
            return bounds.width() to bounds.height()
        }
        @Suppress("DEPRECATION")
        val metrics = android.util.DisplayMetrics().also { window.defaultDisplay.getRealMetrics(it) }
        return metrics.widthPixels to metrics.heightPixels
    }

    override fun track(): VideoTrack = checkNotNull(videoTrack)

    override fun close() {
        if (closed) return
        closed = true
        stillFrameRefresher?.close()
        projection?.unregisterCallback(callback)
        display?.release()
        surface?.release()
        projection?.stop()
        texture?.stopListening()
        videoSource?.capturerObserver?.onCapturerStopped()
        videoTrack?.dispose()
        videoSource?.dispose()
        texture?.dispose()
        factoryResource?.dispose()
        egl.release()
    }
}
