package io.github.lanscreenshare.capture

import android.content.Context
import android.content.Intent
import android.media.projection.MediaProjectionConfig
import android.media.projection.MediaProjectionManager
import android.os.Build
import androidx.activity.result.ActivityResultLauncher

internal class ProjectionController(
    private val context: Context,
    private val launcher: ActivityResultLauncher<Intent>,
) {
    fun requestConsent() {
        val manager = context.getSystemService(MediaProjectionManager::class.java)
        val intent =
            if (Build.VERSION.SDK_INT >= 34) {
                manager.createScreenCaptureIntent(MediaProjectionConfig.createConfigForDefaultDisplay())
            } else {
                manager.createScreenCaptureIntent()
            }
        launcher.launch(intent)
    }
}
