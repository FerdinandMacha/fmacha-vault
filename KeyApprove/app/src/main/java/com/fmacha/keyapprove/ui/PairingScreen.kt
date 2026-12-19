package com.fmacha.keyapprove.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.fmacha.keyapprove.KeyStoreStatus
import com.fmacha.keyapprove.pairing.PairingConfig
import com.fmacha.keyapprove.pairing.scan.PairingQrScanner

@Composable
fun PairingScreen(
    viewModel: PairingViewModel,
    keyStoreStatus: KeyStoreStatus,
    enrollmentState: EnrollmentUiState,
    onGoToEnrollment: () -> Unit,
    modifier: Modifier = Modifier,
    isActive: Boolean = true,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    var revealedTopics by remember { mutableStateOf<Set<String>>(emptySet()) }

    val enrolledDeviceName = enrollmentState.sharedKey?.deviceName?.takeIf { it.isNotEmpty() }
    val keyEnrolled = enrolledDeviceName != null
    val keyStoreSupported = keyStoreStatus is KeyStoreStatus.Available
    val canPair = keyStoreSupported &&
            keyEnrolled &&
            !state.isLoadingPairings &&
            !state.isImporting

    LaunchedEffect(isActive) {
        if (!isActive) viewModel.onScreenInactive()
    }

    val configPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            viewModel.onConfigFileSelected(uri, enrolledDeviceName)
        }
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Card(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(if (keyEnrolled) "Key enrolled" else "Key not enrolled")
                Text("Device key store: ${if (keyStoreSupported) "supported" else "not supported"}")
                Text("Paired servers: ${state.pairings.size}")

                when (keyStoreStatus) {
                    KeyStoreStatus.Checking -> {
                        Text("Checking secure storage…")
                    }

                    KeyStoreStatus.ScreenLockRequired -> {
                        Text(
                            "Set a screen lock to use secure storage.",
                            color = MaterialTheme.colorScheme.error,
                        )
                    }

                    is KeyStoreStatus.Unavailable -> {
                        Text(
                            keyStoreStatus.message ?: "Secure storage is unavailable.",
                            color = MaterialTheme.colorScheme.error,
                        )
                    }

                    is KeyStoreStatus.Available -> Unit
                }
            }
        }

        if (!keyEnrolled) {
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text("Enroll your device key first")
                    Text("Generate a device key on the Enrollment tab before pairing a vault server.")

                    Button(
                        onClick = onGoToEnrollment,
                        enabled = !enrollmentState.isLoadingSharedKey,
                    ) {
                        Text("Go to Enrollment")
                    }
                }
            }
        }

        if (state.isScanning) {
            PairingQrScanner(
                onScannedText = { text ->
                    viewModel.onQrScanned(text, enrolledDeviceName)
                },
                onFailure = viewModel::onScanFailure,
                onCancel = viewModel::onScanCancelled,
                modifier = Modifier.fillMaxWidth(),
            )
        } else {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Button(
                    onClick = viewModel::onScanRequested,
                    enabled = canPair,
                    modifier = Modifier.weight(1f),
                ) {
                    Text("Scan pairing QR")
                }

                OutlinedButton(
                    onClick = { configPicker.launch(arrayOf("*/*")) },
                    enabled = canPair,
                    modifier = Modifier.weight(1f),
                ) {
                    Text(if (state.isImporting) "Importing…" else "Import unlock.conf")
                }
            }
        }

        when {
            state.isLoadingPairings || enrollmentState.isLoadingSharedKey -> {
                Text("Loading…")
            }

            state.pairings.isEmpty() -> {
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text("No servers paired yet")
                        Text(
                            "Scan a pairing QR code or import an unlock.conf file containing " +
                                    "the server's transport URL, topic, and host label."
                        )
                    }
                }
            }

            else -> {
                state.pairings.forEach { config ->
                    val topicIsVisible = config.hostLabel in revealedTopics
                    val isUpdating = config.hostLabel in state.updatingPairings

                    PairedServerCard(
                        config = config,
                        topicVisible = topicIsVisible,
                        isUpdating = isUpdating,
                        enrolledDeviceName = enrolledDeviceName,
                        onToggleTopic = {
                            revealedTopics = if (topicIsVisible) {
                                revealedTopics - config.hostLabel
                            } else {
                                revealedTopics + config.hostLabel
                            }
                        },
                        onDelete = { viewModel.onDeletePairing(config.hostLabel) },
                        onUseEnrolledDeviceName = { deviceName ->
                            viewModel.onUseEnrolledDeviceName(config.hostLabel, deviceName)
                        },
                    )
                }
            }
        }

        state.status?.let { Text(it) }

        state.error?.let {
            Text(it, color = MaterialTheme.colorScheme.error)
        }

        Spacer(Modifier.height(8.dp))
    }
}

@Composable
private fun PairedServerCard(
    config: PairingConfig,
    topicVisible: Boolean,
    isUpdating: Boolean,
    enrolledDeviceName: String?,
    onToggleTopic: () -> Unit,
    onDelete: () -> Unit,
    onUseEnrolledDeviceName: (String) -> Unit,
) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(config.hostLabel, style = MaterialTheme.typography.titleMedium)
            Text(config.ntfy)

            Text(
                "Topic: ${if (topicVisible) config.topic else "••••••••"}"
            )

            if (config.deviceName == null) {
                Text(
                    "Device name missing. Approval will fail for this pairing.",
                    color = MaterialTheme.colorScheme.error,
                )

                if (enrolledDeviceName != null) {
                    Button(
                        onClick = { onUseEnrolledDeviceName(enrolledDeviceName) },
                        enabled = !isUpdating,
                    ) {
                        Text("Use enrolled device name")
                    }
                }
            } else {
                Text("Device: ${config.deviceName}")
            }

            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                TextButton(
                    onClick = onToggleTopic,
                    enabled = !isUpdating,
                ) {
                    Text(if (topicVisible) "Hide topic" else "Show topic")
                }

                TextButton(
                    onClick = onDelete,
                    enabled = !isUpdating,
                ) {
                    Text(if (isUpdating) "Working…" else "Remove pairing")
                }
            }
        }
    }
}