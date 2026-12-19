package io.github.lanscreenshare.lan

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.lanscreenshare.session.PairingPolicy
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.net.Inet4Address
import java.net.InetAddress
import java.net.Socket
import java.net.URI

@RunWith(AndroidJUnit4::class)
class ReceiverHostAndroidTest {
    @Test
    fun servesThePackagedReceiver() {
        runBlocking {
            val context = InstrumentationRegistry.getInstrumentation().targetContext
            val loopback = InetAddress.getByName("127.0.0.1") as Inet4Address
            val host = ReceiverHost { path -> context.assets.open("receiver/$path").use { it.readBytes() } }
            val info = host.start(HostConfig(loopback, PairingPolicy(), null, { _, _ -> }, {}))
            try {
                Socket(loopback, URI(info.url).port).use { client ->
                    client.soTimeout = 5_000
                    val request = "GET / HTTP/1.1\r\nHost: ${URI(info.url).authority}\r\nConnection: close\r\n\r\n"
                    client.getOutputStream().write(request.toByteArray())
                    val response = client.getInputStream().bufferedReader().readText()
                    assertTrue(response.startsWith("HTTP/1.1 200"))
                    assertTrue(response.contains("<video"))
                    assertTrue(response.contains("/assets/"))
                }
            } finally {
                host.stop()
            }
        }
    }
}
