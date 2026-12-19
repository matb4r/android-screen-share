package io.github.lanscreenshare.capture

import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import io.github.lanscreenshare.transport.ScreenEncodingSample
import io.github.lanscreenshare.transport.ScreenQualityProbe
import org.webrtc.CapturerObserver
import org.webrtc.SurfaceTextureHelper
import org.webrtc.VideoFrame

internal class StillFrameRefresher(
    private val texture: SurfaceTextureHelper,
    private val observer: CapturerObserver,
) {
    private val captureHandler = Handler(texture.handler.looper)
    private val mainHandler = Handler(Looper.getMainLooper())
    private val quality = StillFrameQuality()

    @Volatile private var closed = false
    private var probe: ScreenQualityProbe? = null
    private var sourceTimestampNs = Long.MIN_VALUE
    private var sourceArrivalNs = 0L
    private var lastSentTimestampNs = Long.MIN_VALUE
    private var lastSourceAtMs = 0L
    private var hasTexture = false
    private var generation = 0L
    private var burstStartedAtMs: Long? = null
    private var finished = false
    private var probePending = false
    private var scheduled = false
    private val refresh =
        Runnable {
            scheduled = false
            refreshIfStill()
        }

    fun setQualityProbe(probe: ScreenQualityProbe?) {
        captureHandler.post {
            if (closed) return@post
            this.probe = probe
            resetBurst()
            if (probe == null) {
                captureHandler.removeCallbacks(refresh)
                scheduled = false
            } else {
                schedule(0)
            }
        }
    }

    fun invalidateTexture() {
        captureHandler.post {
            hasTexture = false
            resetBurst()
        }
    }

    fun onFrame(frame: VideoFrame) {
        if (closed) return
        val nowMs = SystemClock.uptimeMillis()
        val repeated = frame.timestampNs == sourceTimestampNs
        val elapsedNs = System.nanoTime()
        if (repeated) {
            if (!canRefresh() || burstStartedAtMs == null || nowMs - lastSourceAtMs < STILL_AFTER_MS) return
        } else {
            sourceTimestampNs = frame.timestampNs
            sourceArrivalNs = elapsedNs
            lastSourceAtMs = nowMs
            hasTexture = true
            resetBurst()
            schedule(STILL_AFTER_MS)
        }

        // SurfaceTextureHelper returns the original timestamp when it replays a texture.
        // Retimestamp the replay so the encoder accepts it as a new frame.
        val timestamp = if (repeated) frame.timestampNs + elapsedNs - sourceArrivalNs else frame.timestampNs
        lastSentTimestampNs = maxOf(timestamp, lastSentTimestampNs + 1_000_000L)
        if (lastSentTimestampNs == frame.timestampNs) {
            observer.onFrameCaptured(frame)
        } else {
            frame.buffer.retain()
            val timedFrame = VideoFrame(frame.buffer, frame.rotation, lastSentTimestampNs)
            try {
                observer.onFrameCaptured(timedFrame)
            } finally {
                timedFrame.release()
            }
        }
    }

    fun close() {
        closed = true
        captureHandler.removeCallbacksAndMessages(null)
        mainHandler.removeCallbacksAndMessages(null)
    }

    private fun canRefresh(): Boolean = !closed && probe != null && hasTexture && !finished

    private fun resetBurst() {
        generation++
        burstStartedAtMs = null
        finished = false
        probePending = false
        quality.reset()
    }

    private fun schedule(delayMs: Long) {
        if (canRefresh() && !scheduled) {
            scheduled = true
            captureHandler.postDelayed(refresh, delayMs)
        }
    }

    private fun refreshIfStill() {
        if (!canRefresh()) return
        val now = SystemClock.uptimeMillis()
        val untilStill = STILL_AFTER_MS - (now - lastSourceAtMs)
        if (untilStill > 0) {
            schedule(untilStill)
            return
        }

        val startedAt = burstStartedAtMs ?: now.also { burstStartedAtMs = it }
        if (now - startedAt >= MAX_REFRESH_MS) {
            finished = true
            return
        }

        // The texture helper holds at most one frame, so a refresh never creates a frame queue.
        if (!texture.isTextureInUse) texture.forceFrame()
        if (!probePending) probe?.let(::sampleQuality)
        schedule(REFRESH_INTERVAL_MS)
    }

    private fun sampleQuality(read: ScreenQualityProbe) {
        probePending = true
        val requestedGeneration = generation
        mainHandler.post {
            if (closed) return@post
            read { sample ->
                captureHandler.post {
                    if (!closed && requestedGeneration == generation) {
                        probePending = false
                        if (sample != null && quality.hasConverged(sample)) {
                            finished = true
                            scheduled = false
                            captureHandler.removeCallbacks(refresh)
                        }
                    }
                }
            }
        }
    }

    private companion object {
        const val STILL_AFTER_MS = 150L
        const val REFRESH_INTERVAL_MS = 125L
        const val MAX_REFRESH_MS = 4_500L
    }
}

internal class StillFrameQuality {
    private var previous: ScreenEncodingSample? = null
    private var convergedSamples = 0

    fun reset() {
        previous = null
        convergedSamples = 0
    }

    fun hasConverged(sample: ScreenEncodingSample): Boolean {
        val before = previous
        if (before == null) {
            previous = sample
            return false
        }
        val frames = sample.framesEncoded - before.framesEncoded
        val sent = sample.framesSent - before.framesSent
        val bytes = sample.bytesSent - before.bytesSent
        if (frames <= 0 || sent <= 0 || bytes <= 0) return false
        previous = sample
        val quantizers = sample.quantizerSum?.let { sum -> before.quantizerSum?.let { sum - it } }
        val target = sample.targetQuantizer
        val atTarget =
            if (target != null && quantizers != null) {
                quantizers in 0..(frames * target)
            } else {
                // A tiny residual is a fallback for encoders without a usable quantizer target.
                bytes <= sent * 1_200
            }
        convergedSamples = if (atTarget) convergedSamples + 1 else 0
        return convergedSamples >= 2
    }
}
