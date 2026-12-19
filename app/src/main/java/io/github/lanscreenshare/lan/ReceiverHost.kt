package io.github.lanscreenshare.lan

import io.github.lanscreenshare.session.Admission
import io.github.lanscreenshare.session.PairingPolicy
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.call
import io.ktor.server.application.install
import io.ktor.server.application.serverConfig
import io.ktor.server.cio.CIO
import io.ktor.server.cio.CIOApplicationEngine
import io.ktor.server.engine.EmbeddedServer
import io.ktor.server.engine.connector
import io.ktor.server.engine.embeddedServer
import io.ktor.server.response.header
import io.ktor.server.response.respondBytes
import io.ktor.server.response.respondText
import io.ktor.server.routing.get
import io.ktor.server.routing.routing
import io.ktor.server.websocket.DefaultWebSocketServerSession
import io.ktor.server.websocket.WebSockets
import io.ktor.server.websocket.webSocket
import io.ktor.websocket.Frame
import io.ktor.websocket.readText
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.Closeable
import java.io.IOException
import java.net.BindException
import java.net.Inet4Address
import java.security.SecureRandom
import java.util.Base64
import kotlin.time.Duration.Companion.seconds

data class HostConfig(
    val address: Inet4Address,
    val pairingPolicy: PairingPolicy,
    val code: String?,
    val onSignal: (ReceiverConnection, SignalMessage) -> Unit,
    val onDisconnect: (ReceiverConnection) -> Unit,
)

data class HostInfo(
    val url: String,
    val code: String?,
    val namedUrl: String? = null,
)

internal const val RECEIVER_HOSTNAME = "lan-share.local"

class ReceiverPortsBusyException : IOException("All receiver ports are in use")

class ReceiverConnection internal constructor() {
    internal val outgoing = Channel<SignalMessage>(128)

    fun send(message: SignalMessage): Boolean = outgoing.trySend(message).isSuccess
}

class ReceiverHost(
    private val ports: List<Int> = listOf(8888, 7777, 8080, 8000),
    private val advertiseName: (Inet4Address, Int) -> Closeable? = { _, _ -> null },
    private val readAsset: (String) -> ByteArray?,
) {
    private var server: EmbeddedServer<CIOApplicationEngine, CIOApplicationEngine.Configuration>? = null
    private var pairingPolicy: PairingPolicy? = null

    @Volatile
    private var nameAdvertisement: Closeable? = null

    suspend fun start(config: HostConfig): HostInfo {
        check(server == null) { "Receiver host is already running" }
        val host = checkNotNull(config.address.hostAddress)
        val admission = ViewerAdmission(config.pairingPolicy)
        try {
            for (port in ports) {
                val engine = createServer(config, admission, host, port)
                try {
                    engine.startSuspend()
                } catch (failure: Exception) {
                    withContext(NonCancellable) { engine.stopSuspend(0, 500) }
                    if (!failure.isPortBindFailure()) throw failure
                    currentCoroutineContext().ensureActive()
                    continue
                }

                server = engine
                pairingPolicy = config.pairingPolicy
                nameAdvertisement = advertiseName(config.address, port)
                val namedUrl = if (nameAdvertisement == null) null else "http://$RECEIVER_HOSTNAME:$port"
                return HostInfo("http://$host:$port", config.code, namedUrl)
            }
            throw ReceiverPortsBusyException()
        } catch (failure: Exception) {
            if (server == null) config.pairingPolicy.invalidate() else stop()
            throw failure
        }
    }

    private fun createServer(
        config: HostConfig,
        admission: ViewerAdmission,
        bindAddress: String,
        bindPort: Int,
    ) = embeddedServer(
        CIO,
        serverConfig {
            // CIO reports bind failures to both startSuspend and the engine's coroutine handler.
            parentCoroutineContext =
                CoroutineExceptionHandler { _, failure ->
                    if (!failure.isPortBindFailure()) {
                        val thread = Thread.currentThread()
                        thread.uncaughtExceptionHandler?.uncaughtException(thread, failure)
                    }
                }
            module {
                install(WebSockets) {
                    pingPeriodMillis = 5_000
                    timeoutMillis = 15_000
                    maxFrameSize = SignalMessage.MAX_MESSAGE_SIZE.toLong()
                }
                routing {
                    get("/") {
                        val page = readAsset("index.html")
                        call.response.header(HttpHeaders.CacheControl, "no-store")
                        call.response.header("Referrer-Policy", "no-referrer")
                        if (page == null) {
                            call.respondText("Receiver page unavailable", status = HttpStatusCode.ServiceUnavailable)
                        } else {
                            call.respondBytes(page, ContentType.Text.Html)
                        }
                    }
                    get("/assets/{name}") {
                        val name = call.parameters["name"].orEmpty()
                        val type =
                            when {
                                name.endsWith(".js") -> ContentType.Application.JavaScript
                                name.endsWith(".css") -> ContentType.Text.CSS
                                else -> null
                            }
                        val bytes = if (type != null && ASSET_NAME.matches(name)) readAsset("assets/$name") else null
                        if (bytes == null) {
                            call.respondText("Not found", status = HttpStatusCode.NotFound)
                        } else {
                            call.respondBytes(bytes, type)
                        }
                    }
                    get("/status") {
                        call.response.header(HttpHeaders.CacheControl, "no-store")
                        call.respondText("""{"version":1,"requiresCode":${config.code != null}}""", ContentType.Application.Json)
                    }
                    webSocket("/signal") {
                        val origin = call.request.headers[HttpHeaders.Origin]
                        val namedOrigin = nameAdvertisement != null && origin == "http://$RECEIVER_HOSTNAME:$bindPort"
                        if (origin != "http://$bindAddress:$bindPort" && !namedOrigin) {
                            send(Frame.Text(SignalMessage.Error("origin-rejected").encode()))
                            return@webSocket
                        }
                        serveViewer(admission, config)
                    }
                }
            }
        },
        configure = {
            reuseAddress = true
            connector {
                host = bindAddress
                port = bindPort
            }
        },
    )

    private fun Throwable.isPortBindFailure(): Boolean = generateSequence(this) { it.cause }.any { it is BindException }

    fun stop() {
        pairingPolicy?.invalidate()
        pairingPolicy = null
        val advertisement = nameAdvertisement
        nameAdvertisement = null
        try {
            advertisement?.close()
        } catch (_: IOException) {
            // The HTTP listener still needs to close if withdrawing the name fails.
        } finally {
            server?.stop(200, 500)
            server = null
        }
    }

    private suspend fun DefaultWebSocketServerSession.serveViewer(
        admission: ViewerAdmission,
        config: HostConfig,
    ) {
        val frame = withTimeoutOrNull(10.seconds) { incoming.receiveCatching().getOrNull() }
        val join = (frame as? Frame.Text)?.readText()?.let(SignalMessage::decode) as? SignalMessage.Join
        val viewer = ReceiverConnection()
        if (join == null) {
            send(Frame.Text(SignalMessage.Error("invalid-message").encode()))
            return
        }
        when (val result = admission.join(viewer, join)) {
            is SignalMessage.Error -> {
                send(Frame.Text(result.encode()))
                return
            }
            else -> {
                try {
                    send(Frame.Text(result.encode()))
                    val writer =
                        launch {
                            for (message in viewer.outgoing) send(Frame.Text(message.encode()))
                        }
                    try {
                        config.onSignal(viewer, result)
                        for (incomingFrame in incoming) {
                            val message = (incomingFrame as? Frame.Text)?.readText()?.let(SignalMessage::decode)
                            when (message) {
                                is SignalMessage.Offer, is SignalMessage.Ice -> config.onSignal(viewer, message)
                                SignalMessage.PeerLeft -> {
                                    config.onSignal(viewer, message)
                                    send(Frame.Text(SignalMessage.PeerLeft.encode()))
                                    break
                                }
                                else -> {
                                    send(Frame.Text(SignalMessage.Error("invalid-message").encode()))
                                    break
                                }
                            }
                        }
                    } finally {
                        viewer.outgoing.close()
                        writer.cancel()
                    }
                } finally {
                    admission.disconnect(viewer)
                    config.onDisconnect(viewer)
                }
            }
        }
    }

    private companion object {
        val ASSET_NAME = Regex("[A-Za-z0-9._-]+\\.(js|css)")
    }
}

internal class ViewerAdmission(
    private val policy: PairingPolicy,
) {
    private var token: String? = null
    private var active: ReceiverConnection? = null

    @Synchronized
    fun join(
        viewer: ReceiverConnection,
        message: SignalMessage.Join,
    ): SignalMessage {
        if (active != null) return SignalMessage.Error("receiver-busy")
        val reconnectToken = token
        if (reconnectToken != null) {
            if (message.token != reconnectToken) return SignalMessage.Error("receiver-busy")
        } else {
            if (message.token != null) return SignalMessage.Error("session-ended")
            when (policy.admit(message.code)) {
                Admission.InvalidCode -> return SignalMessage.Error("invalid-code")
                Admission.ReceiverAlreadyAdmitted -> return SignalMessage.Error("receiver-busy")
                Admission.SessionEnded -> return SignalMessage.Error("session-ended")
                Admission.Accepted -> {
                    val bytes = ByteArray(24).also { SecureRandom().nextBytes(it) }
                    token = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
                }
            }
        }
        active = viewer
        return SignalMessage.PeerReady(checkNotNull(token))
    }

    @Synchronized
    fun disconnect(viewer: ReceiverConnection) {
        if (active === viewer) active = null
    }
}
