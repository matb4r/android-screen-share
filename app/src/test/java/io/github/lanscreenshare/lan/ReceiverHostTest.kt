package io.github.lanscreenshare.lan

import io.github.lanscreenshare.session.PairingPolicy
import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO
import io.ktor.client.plugins.websocket.DefaultClientWebSocketSession
import io.ktor.client.plugins.websocket.WebSockets
import io.ktor.client.plugins.websocket.webSocketSession
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders
import io.ktor.websocket.Frame
import io.ktor.websocket.close
import io.ktor.websocket.readText
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.Closeable
import java.net.Inet4Address
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.ConcurrentLinkedQueue

class ReceiverHostTest {
    @Test
    fun servesAssetsAndAdmitsOneViewerOverWebSocket() {
        runBlocking {
            val host =
                ReceiverHost { path ->
                    when (path) {
                        "index.html" -> "<video></video>".toByteArray()
                        "assets/receiver.js" -> "document.title = 'LAN Screen Share'".toByteArray()
                        else -> null
                    }
                }
            val client = HttpClient(CIO) { install(WebSockets) }
            val disconnected = Channel<ReceiverConnection>(1)
            val requestedStop = Channel<Unit>(1)
            val url =
                host
                    .start(
                        HostConfig(
                            address = InetAddress.getByName("127.0.0.1") as Inet4Address,
                            pairingPolicy = PairingPolicy(true, "012345"),
                            code = "012345",
                            onSignal = { _, message ->
                                if (message == SignalMessage.PeerLeft) requestedStop.trySend(Unit)
                            },
                            onDisconnect = { disconnected.trySend(it) },
                        ),
                    ).url
            try {
                withTimeout(10_000) {
                    assertEquals("<video></video>", client.get("$url/").bodyAsText())
                    assertEquals("document.title = 'LAN Screen Share'", client.get("$url/assets/receiver.js").bodyAsText())
                    assertEquals(404, client.get("$url/assets/missing.js").status.value)
                    assertEquals("""{"version":1,"requiresCode":true}""", client.get("$url/status").bodyAsText())

                    val foreign = client.connect(url, "http://localhost")
                    assertEquals(SignalMessage.Error("origin-rejected"), foreign.nextMessage())
                    foreign.close()

                    val wrong = client.connect(url)
                    wrong.send(Frame.Text(SignalMessage.Join("111111").encode()))
                    assertEquals(SignalMessage.Error("invalid-code"), wrong.nextMessage())
                    wrong.close()

                    val viewer = client.connect(url)
                    viewer.send(Frame.Text(SignalMessage.Join("012345").encode()))
                    val accepted = viewer.nextMessage() as SignalMessage.PeerReady
                    val second = client.connect(url)
                    second.send(Frame.Text(SignalMessage.Join().encode()))
                    assertEquals(SignalMessage.Error("receiver-busy"), second.nextMessage())
                    second.close()

                    viewer.close()
                    disconnected.receive()
                    val returning = client.connect(url)
                    returning.send(Frame.Text(SignalMessage.Join(token = accepted.token).encode()))
                    assertEquals(accepted, returning.nextMessage())
                    returning.send(Frame.Text(SignalMessage.PeerLeft.encode()))
                    assertEquals(SignalMessage.PeerLeft, returning.nextMessage())
                    requestedStop.receive()
                    returning.close()
                }
            } finally {
                host.stop()
                client.close()
            }
        }
    }

    @Test
    fun triesPortsInOrderAndPublishesTheBoundPort() {
        runBlocking {
            val loopback = InetAddress.getByName("127.0.0.1") as Inet4Address
            var publishedPort = 0
            var closed = false
            val host =
                ReceiverHost(
                    advertiseName = { address, port ->
                        assertEquals(loopback, address)
                        publishedPort = port
                        Closeable { closed = true }
                    },
                ) { null }
            val client = HttpClient(CIO) { install(WebSockets) }
            ServerSocket(8888, 1, loopback).use {
                try {
                    val info = withTimeout(10_000) { host.start(defaultConfig(loopback)) }
                    assertEquals("http://127.0.0.1:7777", info.url)
                    assertEquals("http://lan-share.local:7777", info.namedUrl)
                    assertEquals(7777, publishedPort)

                    withTimeout(10_000) {
                        val foreign = client.connect(info.url, "http://lan-share.local:8888")
                        assertEquals(SignalMessage.Error("origin-rejected"), foreign.nextMessage())
                        foreign.close()

                        val named = client.connect(info.url, checkNotNull(info.namedUrl))
                        named.send(Frame.Text(SignalMessage.Join().encode()))
                        assertTrue(named.nextMessage() is SignalMessage.PeerReady)
                        named.close()
                    }
                } finally {
                    host.stop()
                    client.close()
                }
                assertTrue(closed)
            }
        }
    }

    @Test
    fun keepsTheIpUrlWhenTheNameCannotBePublished() {
        runBlocking {
            val loopback = InetAddress.getByName("127.0.0.1") as Inet4Address
            val host = ReceiverHost(advertiseName = { _, _ -> null }) { null }
            try {
                val info = withTimeout(10_000) { host.start(defaultConfig(loopback)) }
                assertEquals("http://127.0.0.1:8888", info.url)
                assertNull(info.namedUrl)
            } finally {
                host.stop()
            }
        }
    }

    @Test
    fun reportsWhenAllPortsAreBusy() {
        runBlocking {
            val loopback = InetAddress.getByName("127.0.0.1") as Inet4Address
            ServerSocket(0, 1, loopback).use { first ->
                ServerSocket(0, 1, loopback).use { second ->
                    val host = ReceiverHost(ports = listOf(first.localPort, second.localPort)) { null }
                    try {
                        val result = runCatching { withTimeout(10_000) { host.start(defaultConfig(loopback)) } }
                        assertTrue(result.exceptionOrNull() is ReceiverPortsBusyException)
                    } finally {
                        host.stop()
                    }
                }
            }
        }
    }

    @Test
    fun occupiedPortDoesNotReachTheProcessUncaughtExceptionHandler() {
        runBlocking {
            val loopback = InetAddress.getByName("127.0.0.1") as Inet4Address
            val uncaught = ConcurrentLinkedQueue<Throwable>()
            val previousHandler = Thread.getDefaultUncaughtExceptionHandler()
            Thread.setDefaultUncaughtExceptionHandler { _, failure -> uncaught.add(failure) }
            try {
                ServerSocket(0, 1, loopback).use { socket ->
                    val host = ReceiverHost(ports = listOf(socket.localPort)) { null }
                    try {
                        val failure = runCatching { host.start(defaultConfig(loopback)) }.exceptionOrNull()
                        assertTrue(failure is ReceiverPortsBusyException)
                    } finally {
                        host.stop()
                    }
                }
            } finally {
                Thread.setDefaultUncaughtExceptionHandler(previousHandler)
            }
            assertTrue("Unexpected exceptions reached the process handler: $uncaught", uncaught.isEmpty())
        }
    }

    private fun defaultConfig(address: Inet4Address) = HostConfig(address, PairingPolicy(), null, { _, _ -> }, {})

    private suspend fun HttpClient.connect(
        url: String,
        origin: String = url,
    ): DefaultClientWebSocketSession =
        webSocketSession(url.replace("http://", "ws://") + "/signal") {
            header(HttpHeaders.Origin, origin)
        }

    private suspend fun DefaultClientWebSocketSession.nextMessage(): SignalMessage =
        checkNotNull(SignalMessage.decode((incoming.receive() as Frame.Text).readText()))
}
