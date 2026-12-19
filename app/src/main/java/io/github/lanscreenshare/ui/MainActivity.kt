package io.github.lanscreenshare.ui

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import io.github.lanscreenshare.R
import io.github.lanscreenshare.capture.ProjectionController
import io.github.lanscreenshare.session.PairingPolicy
import io.github.lanscreenshare.session.ShareCoordinator
import io.github.lanscreenshare.session.ShareSessionState
import io.github.lanscreenshare.session.ShareUi

class MainActivity : ComponentActivity() {
    private val coordinator by lazy { ShareCoordinator.get(this) }
    private var consentGeneration = -1L
    private val notifications = registerForActivityResult(ActivityResultContracts.RequestPermission()) {}
    private val launcher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            val request = consentGeneration
            consentGeneration = -1
            coordinator.consentResult(request, result.resultCode, result.data)
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        consentGeneration = savedInstanceState?.getLong(CONSENT_GENERATION, -1) ?: -1
        enableEdgeToEdge()
        val projection = ProjectionController(this, launcher)

        fun requestShare() {
            val request = coordinator.requestConsent() ?: return
            consentGeneration = request
            try {
                projection.requestConsent()
            } catch (_: Exception) {
                coordinator.consentResult(request, RESULT_CANCELED, null)
            }
        }

        setContent {
            val ui by coordinator.ui.collectAsState()
            var requirePairingCode by rememberSaveable { mutableStateOf(PairingPolicy.REQUIRE_CODE_BY_DEFAULT) }
            var requestedNotifications by rememberSaveable { mutableStateOf(false) }
            val canStart = ui.state in setOf(ShareSessionState.Idle, ShareSessionState.Failed)
            MaterialTheme {
                Scaffold { insets ->
                    Column(
                        modifier =
                            Modifier
                                .fillMaxSize()
                                .padding(insets)
                                .verticalScroll(rememberScrollState())
                                .padding(24.dp),
                        verticalArrangement = Arrangement.spacedBy(16.dp),
                    ) {
                        Text(stringResource(R.string.app_name), style = MaterialTheme.typography.headlineMedium)
                        Text(stringResource(ui.statusText()))
                        ui.message?.let { Text(stringResource(it), color = MaterialTheme.colorScheme.error) }
                        if (canStart) {
                            Row(
                                modifier =
                                    Modifier.fillMaxWidth().toggleable(
                                        value = requirePairingCode,
                                        role = Role.Switch,
                                        onValueChange = { requirePairingCode = it },
                                    ),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(stringResource(R.string.pairing_option))
                                Switch(checked = requirePairingCode, onCheckedChange = null)
                            }
                            Button(
                                onClick = {
                                    coordinator.startHosting(requirePairingCode)
                                    if (Build.VERSION.SDK_INT >= 33 &&
                                        !requestedNotifications &&
                                        checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
                                    ) {
                                        requestedNotifications = true
                                        notifications.launch(Manifest.permission.POST_NOTIFICATIONS)
                                    }
                                },
                            ) {
                                Text(stringResource(R.string.start))
                            }
                        } else {
                            ui.host?.let { host ->
                                Text(stringResource(R.string.open_on_mac))
                                SelectionContainer {
                                    Text(host.namedUrl ?: host.url, style = MaterialTheme.typography.titleLarge)
                                }
                                if (host.namedUrl != null) {
                                    Text(stringResource(R.string.receiver_ip_fallback))
                                    SelectionContainer { Text(host.url) }
                                }
                                host.code?.let {
                                    Text(stringResource(R.string.pairing_code, it))
                                }
                            }
                            if (ui.host != null && ui.receiverReady && !ui.capturing) {
                                Button(
                                    enabled = !ui.requestingCapture,
                                    onClick = ::requestShare,
                                ) {
                                    Text(stringResource(R.string.share_screen))
                                }
                            }
                            OutlinedButton(
                                enabled = ui.state != ShareSessionState.Stopping,
                                onClick = coordinator::stop,
                            ) {
                                Text(stringResource(R.string.stop))
                            }
                        }
                    }
                }
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putLong(CONSENT_GENERATION, consentGeneration)
        super.onSaveInstanceState(outState)
    }

    private fun ShareUi.statusText(): Int =
        when (state) {
            ShareSessionState.Idle -> R.string.idle
            ShareSessionState.Starting -> R.string.starting
            ShareSessionState.WaitingForReceiver ->
                when {
                    capturing -> R.string.connecting
                    receiverReady -> R.string.receiver_ready
                    else -> R.string.waiting
                }
            ShareSessionState.Connected -> R.string.connected
            ShareSessionState.Reconnecting -> R.string.reconnecting
            ShareSessionState.Stopping -> R.string.stopping
            ShareSessionState.Failed -> R.string.share_ended
        }

    private companion object {
        const val CONSENT_GENERATION = "consent_generation"
    }
}
