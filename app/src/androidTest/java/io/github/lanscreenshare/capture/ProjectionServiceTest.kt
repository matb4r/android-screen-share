package io.github.lanscreenshare.capture

import android.Manifest
import android.content.ComponentName
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.media.projection.MediaProjectionManager
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ProjectionServiceTest {
    @Test
    fun requiresSystemConsentAndDeclaresTheProjectionServiceType() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val component = ComponentName(context, ProjectionService::class.java)

        @Suppress("DEPRECATION")
        val info = context.packageManager.getServiceInfo(component, 0)
        assertFalse(info.exported)
        assertEquals(ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION, info.foregroundServiceType)
        assertEquals(PackageManager.PERMISSION_GRANTED, context.checkSelfPermission(Manifest.permission.FOREGROUND_SERVICE))
        val manager = context.getSystemService(MediaProjectionManager::class.java)
        assertNotNull(manager.createScreenCaptureIntent().component)
    }
}
