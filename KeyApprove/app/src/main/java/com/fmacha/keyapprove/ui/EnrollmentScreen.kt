package com.fmacha.keyapprove.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ClipboardManager
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.fmacha.keyapprove.core.Protocol
import com.fmacha.keyapprove.keys.SecurityLevel
import com.fmacha.keyapprove.repository.SharedKey

@Composable
fun EnrollmentScreen(
    activity: FragmentActivity,
    viewModel: EnrollmentViewModel,
    modifier: Modifier = Modifier,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val prompt = remember(activity) { ActivityEnrollmentPrompt(activity) }
    val clipboardManager = LocalClipboardManager.current

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text("Authenticator Key", style = MaterialTheme.typography.headlineMedium)
        HorizontalDivider()
        Text("One device key is shared by all paired vaults. Configure each vault's slot name on the Servers page.")

        val sharedKey = state.sharedKey
        when {
            state.isLoadingSharedKey -> Text("Loading shared key…")
            sharedKey == null -> {
                Text("No shared key enrolled.")
                Button(
                    onClick = { viewModel.onEnrollSharedKey(prompt) },
                    enabled = state.canEnroll,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    if (state.isEnrolling) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(24.dp),
                            color = MaterialTheme.colorScheme.onPrimary,
                        )
                        Spacer(Modifier.width(8.dp))
                    }
                    Text(if (state.isEnrolling) "Enrolling…" else "Generate Shared Key")
                }
            }
            else -> SharedKeyCard(
                sharedKey = sharedKey,
                clipboardManager = clipboardManager,
                isDeleting = state.isDeleting,
                onDelete = viewModel::onDeleteSharedKey,
            )
        }

        state.error?.let {
            Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
        }
    }

    if (state.showSoftwareFallbackDialog) {
        AlertDialog(
            onDismissRequest = viewModel::onSoftwareFallbackDismissed,
            title = { Text("Use a software-backed key?") },
            text = {
                Text(
                    "This device cannot protect the enrollment key with secure hardware. " +
                        "A software-backed key is less secure because it lacks hardware isolation. " +
                        "Continue only if you accept this reduced protection.",
                )
            },
            confirmButton = {
                TextButton(onClick = { viewModel.onSoftwareFallbackConfirmed(prompt) }) {
                    Text("Use Software Key")
                }
            },
            dismissButton = {
                TextButton(onClick = viewModel::onSoftwareFallbackDismissed) {
                    Text("Cancel")
                }
            },
        )
    }
}

@Composable
private fun SharedKeyCard(
    sharedKey: SharedKey,
    clipboardManager: ClipboardManager,
    isDeleting: Boolean,
    onDelete: () -> Unit,
) {
    val softwareBacked = sharedKey.securityLevel == SecurityLevel.SOFTWARE
    val foreground = if (softwareBacked) {
        MaterialTheme.colorScheme.onErrorContainer
    } else {
        MaterialTheme.colorScheme.onPrimaryContainer
    }
    val background = if (softwareBacked) {
        MaterialTheme.colorScheme.errorContainer
    } else {
        MaterialTheme.colorScheme.primaryContainer
    }
    val fingerprint = Protocol.showFingerprint(Protocol.deviceFingerprint(sharedKey.publicKey))

    Card(colors = CardDefaults.cardColors(containerColor = background), modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text("Shared device key", color = foreground)
            Text("Security level: ${sharedKey.securityLevel.name}", color = foreground)
            CredentialRow("Fingerprint", fingerprint, clipboardManager, highlight = true)
            CredentialRow("Public key", sharedKey.publicKey, clipboardManager)
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                TextButton(
                    onClick = onDelete,
                    enabled = !isDeleting,
                    colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
                ) {
                    Text(if (isDeleting) "Deleting…" else "Delete shared key")
                }
            }
        }
    }
}

@Composable
private fun CredentialRow(
    label: String,
    value: String,
    clipboardManager: ClipboardManager,
    highlight: Boolean = false,
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            Text(
                value,
                modifier = Modifier.weight(1f),
                style = if (highlight) MaterialTheme.typography.titleMedium else MaterialTheme.typography.bodySmall,
            )
            TextButton(onClick = { clipboardManager.setText(AnnotatedString(value)) }) {
                Text("Copy")
            }
        }
    }
}
