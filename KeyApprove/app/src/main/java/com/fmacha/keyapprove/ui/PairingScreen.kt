package com.fmacha.keyapprove.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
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
import com.fmacha.keyapprove.pairing.scan.PairingQrScanner

@Composable
fun PairingScreen(
    viewModel: PairingViewModel,
    modifier: Modifier = Modifier,
    isActive: Boolean = true,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    var revealedTopics by remember { mutableStateOf<Set<String>>(emptySet()) }

    LaunchedEffect(isActive) {
        if (!isActive) viewModel.onScreenInactive()
    }

    val configPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) viewModel.onConfigFileSelected(uri)
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("Paired servers")

        when {
            state.isLoadingPairings -> Text("Loading saved pairings…")
            state.pairings.isEmpty() -> Text("No servers paired yet.")
            else -> state.pairings.forEach { config ->
                val topicIsVisible = config.hostLabel in revealedTopics
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("Server: ${config.hostLabel}")
                    Text("NTFY: ${config.ntfy}")
                    Text("TOPIC: ${if (topicIsVisible) config.topic else "•••••••• (hidden)"}")
                    OutlinedTextField(
                        value = state.deviceNameDrafts[config.hostLabel] ?: config.deviceName.orEmpty(),
                        onValueChange = { viewModel.onDeviceNameChanged(config.hostLabel, it) },
                        label = { Text("Device name for this vault") },
                        singleLine = true,
                        enabled = config.hostLabel !in state.updatingPairings,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextButton(
                            onClick = { viewModel.onSaveDeviceName(config.hostLabel) },
                            enabled = config.hostLabel !in state.updatingPairings,
                        ) {
                            Text("Save device name")
                        }
                        TextButton(
                            onClick = { viewModel.onDeletePairing(config.hostLabel) },
                            enabled = config.hostLabel !in state.updatingPairings,
                        ) {
                            Text("Remove pairing")
                        }
                    }
                    TextButton(
                        onClick = {
                            revealedTopics = if (topicIsVisible) {
                                revealedTopics - config.hostLabel
                            } else {
                                revealedTopics + config.hostLabel
                            }
                        },
                    ) {
                        Text(if (topicIsVisible) "Hide topic" else "Show topic")
                    }
                }
                HorizontalDivider()
            }
        }

        if (state.isScanning) {
            PairingQrScanner(
                onScannedText = viewModel::onQrScanned,
                onFailure = viewModel::onScanFailure,
                onCancel = viewModel::onScanCancelled,
                modifier = Modifier.fillMaxWidth(),
            )
        } else {
            Button(
                enabled = !state.isLoadingPairings && !state.isImporting,
                onClick = viewModel::onScanRequested,
            ) {
                Text("Scan pairing QR code")
            }
            OutlinedButton(
                enabled = !state.isLoadingPairings && !state.isImporting,
                onClick = { configPicker.launch(arrayOf("*/*")) },
            ) {
                Text(if (state.isImporting) "Importing unlock.conf…" else "Import unlock.conf")
            }
        }

        state.status?.let { Text(it) }
        state.error?.let { Text(it) }
        Spacer(Modifier.height(8.dp))
    }
}
