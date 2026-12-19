package io.github.lanscreenshare.session

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import io.github.lanscreenshare.R
import io.github.lanscreenshare.capture.ProjectionService
import io.github.lanscreenshare.capture.ProjectionVideo
import io.github.lanscreenshare.lan.HostConfig
import io.github.lanscreenshare.lan.HostInfo
import io.github.lanscreenshare.lan.ReceiverConnection
import io.github.lanscreenshare.lan.ReceiverHost
import io.github.lanscreenshare.lan.ReceiverPortsBusyException
import io.github.lanscreenshare.lan.SignalMessage
import io.github.lanscreenshare.lan.publishReceiverName
import io.github.lanscreenshare.transport.ScreenPeer
import io.github.lanscreenshare.transport.isScreenOffer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.webrtc.PeerConnection
import java.io.IOException
import java.net.Inet4Address

internal data class ShareUi(
    val state: ShareSessionState = ShareSessionState.Idle,
    val host: HostInfo? = null,
    val receiverReady: Boolean = false,
    val requestingCapture: Boolean = false,
    val capturing: Boolean = false,
    val message: Int? = null,
)

internal class ShareCoordinator private constructor(
    private val context: Context,
) {
    // All session mutations run on Android's main dispatcher.
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val connectivity = context.getSystemService(ConnectivityManager::class.java)
    private val wifiAddresses = linkedMapOf<Network, Inet4Address>()
    private var selectedAddress: Inet4Address? = null

    private val uiState = MutableStateFlow(ShareUi())
    val ui = uiState.asStateFlow()
    private var session = ShareSession()
    private var generation = 0L
    private var host: ReceiverHost? = null
    private var startup: Job? = null
    private var service: ProjectionService? = null
    private var capture: ProjectionVideo? = null
    private var receiver: ReceiverConnection? = null
    private var pendingOffer: String? = null
    private val remoteIce = ArrayDeque<SignalMessage.Ice>()
    private var peer: ScreenPeer? = null
    private var negotiation: Job? = null
    private var peerReady = false

    init {
        connectivity.registerNetworkCallback(
            NetworkRequest.Builder().addTransportType(NetworkCapabilities.TRANSPORT_WIFI).build(),
            object : ConnectivityManager.NetworkCallback() {
                override fun onLinkPropertiesChanged(
                    network: Network,
                    properties: LinkProperties,
                ) {
                    val address = properties.linkAddresses.firstNotNullOfOrNull { it.address as? Inet4Address }
                    scope.launch {
                        if (address != null) wifiAddresses[network] = address else wifiAddresses.remove(network)
                        checkAddress()
                    }
                }

                override fun onLost(network: Network) {
                    scope.launch {
                        wifiAddresses.remove(network)
                        checkAddress()
                    }
                }
            },
        )
    }

    fun startHosting(requireCode: Boolean) {
        if (session.state !in setOf(ShareSessionState.Idle, ShareSessionState.Failed)) return
        ++generation
        uiState.value = ShareUi(state = session.state)
        transition(ShareSessionState.Starting)

        val network = wifiAddresses.entries.firstOrNull()
        if (network == null) {
            transition(ShareSessionState.Failed)
            uiState.update { it.copy(message = R.string.wifi_required) }
            return
        }
        selectedAddress = network.value
        val code = if (requireCode) PairingPolicy.generateCode() else null
        val newHost =
            ReceiverHost(advertiseName = { address, port -> publishReceiverName(context, address, port) }) { path ->
                try {
                    context.assets.open("receiver/$path").use { it.readBytes() }
                } catch (_: IOException) {
                    null
                }
            }
        host = newHost
        startup =
            scope.launch {
                val config =
                    HostConfig(
                        address = network.value,
                        pairingPolicy = PairingPolicy(requireCode, code),
                        code = code,
                        onSignal = { viewer, message ->
                            scope.launch { if (host === newHost) handle(viewer, message) }
                        },
                        onDisconnect = { viewer ->
                            scope.launch { if (host === newHost) disconnect(viewer) }
                        },
                    )
                try {
                    val info = withContext(Dispatchers.IO) { newHost.start(config) }
                    if (host === newHost) {
                        transition(ShareSessionState.WaitingForReceiver)
                        uiState.update { it.copy(host = if (it.receiverReady) info.copy(code = null) else info) }
                    }
                } catch (_: ReceiverPortsBusyException) {
                    if (host === newHost) finish(R.string.receiver_ports_busy)
                } catch (_: Exception) {
                    if (host === newHost) finish(R.string.host_failed)
                }
            }
    }

    fun requestConsent(): Long? {
        val ui = uiState.value
        if (ui.host == null || !ui.receiverReady || ui.requestingCapture || ui.capturing) return null
        uiState.update { it.copy(requestingCapture = true, message = null) }
        return generation
    }

    fun consentResult(
        id: Long,
        resultCode: Int,
        data: Intent?,
    ) {
        if (id != generation || !uiState.value.requestingCapture || host == null) return
        if (resultCode != Activity.RESULT_OK || data == null) {
            uiState.update { it.copy(requestingCapture = false, message = R.string.consent_denied) }
            return
        }
        try {
            ProjectionService.start(context, id, resultCode, data)
        } catch (_: Exception) {
            captureFailed(id)
        }
    }

    fun attachService(
        id: Long,
        newService: ProjectionService,
    ): Boolean {
        if (id != generation || host == null || !uiState.value.requestingCapture) return false
        service = newService
        return true
    }

    fun captureStarted(
        id: Long,
        video: ProjectionVideo,
    ) {
        if (id != generation || service == null) return
        capture = video
        uiState.update { it.copy(requestingCapture = false, capturing = true, message = null) }
        negotiate()
    }

    fun captureFailed(id: Long) {
        if (id == generation && host != null) finish(R.string.capture_failed)
    }

    fun projectionEnded(id: Long) {
        if (id == generation && host != null) finish(R.string.projection_ended)
    }

    fun serviceDestroyed(
        id: Long,
        destroyed: ProjectionService,
    ) {
        if (id != generation || service !== destroyed) return
        service = null
        if (host != null) finish(R.string.projection_ended)
    }

    fun stopCapture(id: Long) {
        if (id == generation) stop()
    }

    fun stop() {
        if (host != null) finish()
    }

    private fun handle(
        viewer: ReceiverConnection,
        message: SignalMessage,
    ) {
        if (message is SignalMessage.PeerReady) {
            closePeer()
            receiver = viewer
            pendingOffer = null
            remoteIce.clear()
            uiState.update { it.copy(receiverReady = true, host = it.host?.copy(code = null)) }
            return
        }
        if (receiver !== viewer) return
        when (message) {
            is SignalMessage.Offer -> {
                if (pendingOffer != null || peer != null || !isScreenOffer(message.sdp)) {
                    viewer.send(SignalMessage.Error("invalid-offer"))
                    return
                }
                pendingOffer = message.sdp
                negotiate()
            }
            is SignalMessage.Ice -> {
                if (peerReady) {
                    peer?.addRemoteIce(message)
                } else if (remoteIce.size < 128) {
                    remoteIce.addLast(message)
                }
            }
            SignalMessage.PeerLeft -> finish()
            else -> Unit
        }
    }

    private fun negotiate() {
        val source = capture ?: return
        val viewer = receiver ?: return
        val offer = pendingOffer ?: return
        pendingOffer = null
        negotiation =
            scope.launch {
                try {
                    val activePeer =
                        ScreenPeer(source.factory, source) { state ->
                            scope.launch { if (receiver === viewer) peerState(state) }
                        }
                    peer = activePeer
                    val answer = withTimeout(15_000) { activePeer.acceptOffer(offer) }
                    check(viewer.send(SignalMessage.Answer(answer)))
                    peerReady = true
                    remoteIce.forEach(activePeer::addRemoteIce)
                    remoteIce.clear()
                    activePeer.localIceCandidates().collect { check(viewer.send(it)) }
                } catch (timeout: kotlinx.coroutines.TimeoutCancellationException) {
                    finish(R.string.peer_failed)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    if (receiver === viewer && host != null) finish(R.string.peer_failed)
                }
            }
    }

    private fun peerState(state: PeerConnection.PeerConnectionState) {
        when (state) {
            PeerConnection.PeerConnectionState.CONNECTED ->
                if (session.state in setOf(ShareSessionState.WaitingForReceiver, ShareSessionState.Reconnecting)) {
                    transition(ShareSessionState.Connected)
                    capture?.setStillFrameQualityProbe(peer?.let { it::readEncodingSample })
                }
            PeerConnection.PeerConnectionState.DISCONNECTED, PeerConnection.PeerConnectionState.FAILED -> {
                capture?.setStillFrameQualityProbe(null)
                markReconnecting()
            }
            else -> Unit
        }
    }

    private fun disconnect(viewer: ReceiverConnection) {
        if (receiver !== viewer) return
        receiver = null
        pendingOffer = null
        remoteIce.clear()
        closePeer()
        uiState.update { it.copy(receiverReady = false) }
        markReconnecting()
    }

    private fun closePeer() {
        negotiation?.cancel()
        negotiation = null
        capture?.setStillFrameQualityProbe(null)
        peer?.close()
        peer = null
        peerReady = false
    }

    private fun checkAddress() {
        val bound = selectedAddress ?: return
        if (bound in wifiAddresses.values) return
        if (wifiAddresses.isNotEmpty()) finish(R.string.wifi_changed)
    }

    private fun markReconnecting() {
        if (session.state == ShareSessionState.Connected) transition(ShareSessionState.Reconnecting)
    }

    private fun finish(message: Int? = null) {
        val oldHost = host ?: return
        val start = startup
        host = null
        startup = null
        selectedAddress = null
        transition(ShareSessionState.Stopping)
        receiver?.send(SignalMessage.PeerLeft)
        receiver = null
        pendingOffer = null
        remoteIce.clear()
        closePeer()
        capture = null
        val oldService = service
        service = null
        oldService?.endCapture()
        uiState.value = ShareUi(state = ShareSessionState.Stopping)
        scope.launch {
            start?.join()
            withContext(Dispatchers.IO) { oldHost.stop() }
            transition(if (message == null) ShareSessionState.Idle else ShareSessionState.Failed)
            uiState.update { it.copy(message = message) }
        }
    }

    private fun transition(state: ShareSessionState) {
        session = session.transitionTo(state)
        uiState.update { it.copy(state = state) }
    }

    companion object {
        private var instance: ShareCoordinator? = null

        fun get(context: Context): ShareCoordinator = instance ?: ShareCoordinator(context.applicationContext).also { instance = it }
    }
}
