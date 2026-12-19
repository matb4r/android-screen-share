package io.github.lanscreenshare.capture

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.os.Build
import android.os.IBinder
import io.github.lanscreenshare.R
import io.github.lanscreenshare.session.ShareCoordinator
import io.github.lanscreenshare.ui.MainActivity

class ProjectionService : Service() {
    private val coordinator by lazy { ShareCoordinator.get(this) }
    private var video: ProjectionVideo? = null
    private var generation: Long = -1

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(
        intent: Intent?,
        flags: Int,
        startId: Int,
    ): Int {
        if (intent?.action == ACTION_STOP) {
            val requested = intent.getLongExtra(GENERATION, -1)
            coordinator.stopCapture(requested)
            if (generation == requested) stopSelf()
            return START_NOT_STICKY
        }
        if (intent == null) {
            stopSelf(startId)
            return START_NOT_STICKY
        }
        val requested = intent.getLongExtra(GENERATION, -1)
        if (video != null) return START_NOT_STICKY
        generation = requested
        try {
            startForeground(NOTIFICATION_ID, notification(requested), ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
            if (!coordinator.attachService(requested, this)) {
                stopSelf(startId)
                return START_NOT_STICKY
            }
            val data =
                if (Build.VERSION.SDK_INT >= 33) {
                    intent.getParcelableExtra(CONSENT, Intent::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    intent.getParcelableExtra(CONSENT)
                }
            val capture = ProjectionVideo(this) { coordinator.projectionEnded(requested) }
            video = capture
            capture.start(intent.getIntExtra(RESULT, 0), checkNotNull(data))
            coordinator.captureStarted(requested, capture)
        } catch (_: Exception) {
            coordinator.captureFailed(requested)
            stopSelf(startId)
        }
        return START_NOT_STICKY
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        video?.configurationChanged(newConfig)
    }

    override fun onDestroy() {
        coordinator.serviceDestroyed(generation, this)
        video?.close()
        video = null
        stopForeground(STOP_FOREGROUND_REMOVE)
        super.onDestroy()
    }

    fun endCapture() {
        video?.close()
        video = null
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun notification(id: Long): Notification {
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, getString(R.string.app_name), NotificationManager.IMPORTANCE_LOW),
        )
        val stop =
            PendingIntent.getService(
                this,
                id.toInt(),
                Intent(this, ProjectionService::class.java).setAction(ACTION_STOP).putExtra(GENERATION, id),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
        val open =
            PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        return Notification
            .Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_menu_slideshow)
            .setContentTitle(getString(R.string.notification_sharing))
            .setContentIntent(open)
            .setOngoing(true)
            .addAction(Notification.Action.Builder(null, getString(R.string.stop), stop).build())
            .build()
    }

    companion object {
        private const val ACTION_STOP = "io.github.lanscreenshare.STOP"
        private const val GENERATION = "generation"
        private const val RESULT = "result"
        private const val CONSENT = "consent"
        private const val CHANNEL_ID = "screen-share"
        private const val NOTIFICATION_ID = 1

        fun start(
            context: Context,
            generation: Long,
            resultCode: Int,
            data: Intent,
        ) {
            val intent =
                Intent(context, ProjectionService::class.java)
                    .putExtra(GENERATION, generation)
                    .putExtra(RESULT, resultCode)
                    .putExtra(CONSENT, data)
            context.startForegroundService(intent)
        }
    }
}
