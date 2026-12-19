package io.github.lanscreenshare.capture

import android.Manifest
import android.app.NotificationManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import io.github.lanscreenshare.lan.SignalMessage
import io.github.lanscreenshare.session.ShareCoordinator
import io.github.lanscreenshare.session.ShareSessionState
import io.github.lanscreenshare.ui.MainActivity
import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO
import io.ktor.client.plugins.websocket.WebSockets
import io.ktor.client.plugins.websocket.webSocketSession
import io.ktor.client.request.header
import io.ktor.http.HttpHeaders
import io.ktor.websocket.Frame
import io.ktor.websocket.readText
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.net.Inet4Address
import java.util.regex.Pattern

@RunWith(AndroidJUnit4::class)
class ProjectionFlowTest {
    @get:Rule
    val compose = createAndroidComposeRule<MainActivity>()

    @Test
    fun retriesAfterDecliningAndStopsFromTheForegroundNotification() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val connectivity = context.getSystemService(ConnectivityManager::class.java)

        @Suppress("DEPRECATION")
        val hasWifi =
            connectivity.allNetworks.any { network ->
                connectivity.getNetworkCapabilities(network)?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true &&
                    connectivity.getLinkProperties(network)?.linkAddresses?.any { it.address is Inet4Address } == true
            }
        assumeTrue("The capture consent test needs API 35 and a Wi-Fi address", Build.VERSION.SDK_INT == 35 && hasWifi)
        instrumentation.uiAutomation.grantRuntimePermission(context.packageName, Manifest.permission.POST_NOTIFICATIONS)
        val device = UiDevice.getInstance(instrumentation)
        val coordinator = compose.runOnIdle { ShareCoordinator.get(context) }

        runBlocking {
            val client = HttpClient(CIO) { install(WebSockets) }
            try {
                compose.onNodeWithText("Start").performClick()
                compose.waitUntil(10_000) { coordinator.ui.value.host != null }
                val url = checkNotNull(coordinator.ui.value.host).url
                val socket =
                    withTimeout(10_000) {
                        client
                            .webSocketSession(url.replace("http://", "ws://") + "/signal") {
                                header(HttpHeaders.Origin, url)
                            }.also { connection ->
                                connection.send(Frame.Text(SignalMessage.Join().encode()))
                                val reply = SignalMessage.decode((connection.incoming.receive() as Frame.Text).readText())
                                assertTrue(reply is SignalMessage.PeerReady)
                            }
                    }
                compose.waitUntil(5_000) { coordinator.ui.value.receiverReady }
                compose.onNodeWithText("Choose app to share").assertDoesNotExist()
                val shareScreen = compose.onNodeWithText("Share screen")
                val entireScreen = By.pkg(SYSTEM_UI).text("Entire screen")
                shareScreen.assertIsEnabled().performClick()
                assertTrue(device.wait(Until.hasObject(entireScreen), 5_000))
                assertFalse(device.hasObject(By.pkg(SYSTEM_UI).text("A single app")))
                val cancel = device.wait(Until.findObject(By.pkg(SYSTEM_UI).text("Cancel")), 5_000)
                if (cancel == null) device.pressBack() else cancel.click()
                compose.waitUntil(5_000) { !coordinator.ui.value.requestingCapture }
                assertFalse(coordinator.ui.value.capturing)
                shareScreen.assertIsEnabled().performClick()

                assertTrue(device.wait(Until.hasObject(entireScreen), 5_000))
                val approve = By.pkg(SYSTEM_UI).text(Pattern.compile("(?i)start( now| sharing)?"))
                checkNotNull(device.wait(Until.findObject(approve), 5_000)).click()
                compose.waitUntil(10_000) { coordinator.ui.value.capturing }
                val notifications = context.getSystemService(NotificationManager::class.java)
                compose.waitUntil(5_000) { notifications.activeNotifications.any { it.notification.channelId == "screen-share" } }
                val notification = notifications.activeNotifications.single { it.notification.channelId == "screen-share" }
                notification.notification.actions
                    .single { it.title == "Stop" }
                    .actionIntent
                    .send()
                compose.waitUntil(10_000) { coordinator.ui.value.state == ShareSessionState.Idle }
                assertFalse(coordinator.ui.value.capturing)
                val ended = withTimeout(5_000) { socket.incoming.receiveCatching() }
                val message = (ended.getOrNull() as? Frame.Text)?.readText()?.let(SignalMessage::decode)
                assertTrue(ended.isClosed || message == SignalMessage.PeerLeft)
            } finally {
                device.pressBack()
                compose.runOnIdle { coordinator.stop() }
                client.close()
                compose.waitUntil(10_000) { coordinator.ui.value.state != ShareSessionState.Stopping }
            }
        }
    }

    private companion object {
        const val SYSTEM_UI = "com.android.systemui"
    }
}
