package com.fmacha.keyapprove.ui

import android.view.WindowManager
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.fmacha.keyapprove.keys.PinGatedKeyVault
import com.fmacha.keyapprove.pairing.scan.PairingQrScanner

@Composable
fun ApprovalScreen(
    activity: FragmentActivity,
    vault: PinGatedKeyVault,
    device: String,
    viewModel: ApprovalViewModel,
    modifier: Modifier = Modifier,
    isActive: Boolean = true,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val prompt = remember(activity, vault) { ActivityApprovalPrompt(activity, vault) }

    LaunchedEffect(isActive) {
        if (!isActive) viewModel.onScreenInactive()
    }

    DisposableEffect(activity) {
        activity.window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        onDispose { activity.window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE) }
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("Approve unlock")
        Text("Device: $device")
        HorizontalDivider()

        when (val current = state.step) {
            ApprovalStep.Entry -> {
                if (state.isScanning) {
                    PairingQrScanner(
                        onScannedText = { viewModel.onQrScanned(it, device) },
                        onFailure = viewModel::onScanFailure,
                        onCancel = viewModel::onScanCancelled,
                        modifier = Modifier.fillMaxWidth(),
                    )
                } else {
                    Text("Copy both values from the vault terminal, or scan its QR code.")
                    OutlinedTextField(
                        value = state.safe,
                        onValueChange = viewModel::onSafeChanged,
                        label = { Text("Safe") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(
                            capitalization = KeyboardCapitalization.None,
                            keyboardType = KeyboardType.Ascii,
                        ),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = state.fingerprint,
                        onValueChange = viewModel::onFingerprintChanged,
                        label = { Text("Fingerprint") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(
                            capitalization = KeyboardCapitalization.None,
                            keyboardType = KeyboardType.Ascii,
                        ),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedButton(onClick = viewModel::onScanRequested) {
                        Text("Scan unlock QR code")
                    }
                    Button(
                        enabled = state.canFindRequest,
                        onClick = { viewModel.onFindRequest(device) },
                    ) {
                        Text("Find request")
                    }
                }
            }

            ApprovalStep.Looking -> Text("Looking for the request…")

            is ApprovalStep.Ready -> {
                val review = current.review
                val left = review.expiresAtEpochSeconds - state.nowEpochSeconds
                Text("Server: ${review.server}")
                Text("Safe: ${review.safe}")
                Text("Fingerprint: ${review.fingerprint}")
                if (left > 0) {
                    Text("Expires in: ${left / 60}m ${left % 60}s (by this clock)")
                } else {
                    Text("Expires in: already past", color = MaterialTheme.colorScheme.error)
                }
                review.alerts.forEach {
                    Text("!!! $it", color = MaterialTheme.colorScheme.error)
                }
                if (review.alerts.isNotEmpty()) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(
                            checked = state.alertsAccepted,
                            onCheckedChange = viewModel::onAlertsAcceptedChanged,
                        )
                        Text("I understand and want to continue anyway")
                    }
                }
                Button(
                    enabled = state.canApprove,
                    onClick = { viewModel.onApprove(prompt) },
                ) {
                    Text("Approve (screen lock)")
                }
                OutlinedButton(onClick = viewModel::onDeny) { Text("Deny") }
            }

            ApprovalStep.Releasing -> Text("Confirm with your screen lock. The reply is sent right after.")

            is ApprovalStep.Done -> {
                Text("Approved. Reply sent for '${current.safe}' on '${current.server}'.")
                Button(onClick = viewModel::onNewRequest) { Text("New request") }
            }

            is ApprovalStep.Denied -> {
                Text("Request denied")
                Text(
                    "No reply was sent for '${current.safe}' on '${current.server}'. " +
                        "The request remains pending until it expires.",
                )
                Button(onClick = viewModel::onNewRequest) { Text("New request") }
            }
        }

        state.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        Spacer(Modifier.height(8.dp))
    }
}
