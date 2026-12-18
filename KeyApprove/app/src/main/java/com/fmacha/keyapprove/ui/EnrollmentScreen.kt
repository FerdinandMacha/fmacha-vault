package com.fmacha.keyapprove.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ClipboardManager
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.fmacha.keyapprove.core.Protocol
import com.fmacha.keyapprove.keys.SecurityLevel
import com.fmacha.keyapprove.repository.KeyRegistration

@Composable
fun EnrollmentScreen(
    activity: FragmentActivity,
    viewModel: EnrollmentViewModel,
    pairedVaultNames: List<String>,
    modifier: Modifier = Modifier,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val prompt = remember(activity) { ActivityEnrollmentPrompt(activity) }
    val clipboardManager = LocalClipboardManager.current
    var isVaultMenuExpanded by remember { mutableStateOf(false) }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text("Authenticator Enrollment", style = MaterialTheme.typography.headlineMedium)
        HorizontalDivider()
        Text("Add a key for a vault and safe. The device name labels its slot in that safe and can be reused for another safe.")

        Box(modifier = Modifier.fillMaxWidth()) {
            OutlinedTextField(
                value = state.vaultName,
                onValueChange = viewModel::onVaultNameChanged,
                label = { Text("Vault Name") },
                singleLine = true,
                isError = state.isVaultNameInvalid,
                trailingIcon = {
                    if (pairedVaultNames.isNotEmpty()) {
                        TextButton(onClick = { isVaultMenuExpanded = true }) {
                            Text("Paired")
                        }
                    }
                },
                modifier = Modifier.fillMaxWidth(),
            )
            DropdownMenu(
                expanded = isVaultMenuExpanded,
                onDismissRequest = { isVaultMenuExpanded = false },
            ) {
                pairedVaultNames.forEach { vaultName ->
                    DropdownMenuItem(
                        text = { Text(vaultName) },
                        onClick = {
                            viewModel.onVaultNameChanged(vaultName)
                            isVaultMenuExpanded = false
                        },
                    )
                }
            }
        }
        OutlinedTextField(
            value = state.safeName,
            onValueChange = viewModel::onSafeNameChanged,
            label = { Text("Safe Name") },
            singleLine = true,
            isError = state.isSafeNameInvalid,
            supportingText = {
                if (state.isSafeNameInvalid) {
                    Text("Use lowercase letters, digits, and hyphens; start with a letter or digit.")
                }
            },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii),
            modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
            value = state.deviceName,
            onValueChange = viewModel::onDeviceNameChanged,
            label = { Text("Device Name") },
            singleLine = true,
            isError = state.isDeviceNameInvalid,
            supportingText = {
                if (state.isDeviceNameInvalid) {
                    Text("Use lowercase letters, digits, and hyphens; start with a letter or digit.")
                }
            },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii),
            modifier = Modifier.fillMaxWidth(),
        )

        Button(
            onClick = { viewModel.onAddRegistration(prompt) },
            enabled = state.canAddRegistration,
            modifier = Modifier.fillMaxWidth(),
        ) {
            if (state.isAddingRegistration) {
                CircularProgressIndicator(
                    modifier = Modifier.size(24.dp),
                    color = MaterialTheme.colorScheme.onPrimary,
                )
                Spacer(Modifier.width(8.dp))
            }
            Text("Generate Key & Add")
        }

        HorizontalDivider()
        Text("Registered Keys", style = MaterialTheme.typography.titleLarge)
        when {
            state.isLoadingRegistrations -> Text("Loading registered keys…")
            state.registrations.isEmpty() -> Text("No keys registered yet.")
            else -> state.registrations.forEach { registration ->
                RegistrationCard(
                    registration = registration,
                    clipboardManager = clipboardManager,
                    isDeleting = registration.keyAlias in state.deletingRegistrationKeys,
                    onDelete = { viewModel.onDeleteRegistration(registration) },
                )
            }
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
private fun RegistrationCard(
    registration: KeyRegistration,
    clipboardManager: ClipboardManager,
    isDeleting: Boolean,
    onDelete: () -> Unit,
) {
    val softwareBacked = registration.securityLevel == SecurityLevel.SOFTWARE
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

    Card(
        colors = CardDefaults.cardColors(containerColor = background),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text("Vault: ${registration.vaultName}", color = foreground)
            Text("Safe: ${registration.safeName}", color = foreground)
            Text("Device Name: ${registration.deviceName}", color = foreground)
            Text("Security Level: ${registration.securityLevel.name}", color = foreground)
            val fingerprint = try {
                Protocol.showFingerprint(Protocol.deviceFingerprint(registration.publicKey))
            } catch (_: Exception) {
                "Invalid Key"
            }
            CredentialRow("Fingerprint", fingerprint, clipboardManager, highlight = true)
            CredentialRow("Public Key", registration.publicKey, clipboardManager)
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                TextButton(
                    onClick = onDelete,
                    enabled = !isDeleting,
                    colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
                ) {
                    Text(if (isDeleting) "Deleting…" else "Delete")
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
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(
                text = value,
                style = if (highlight) MaterialTheme.typography.titleLarge else MaterialTheme.typography.bodyLarge,
                color = if (highlight) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.weight(1f),
            )
            TextButton(onClick = { clipboardManager.setText(AnnotatedString(value)) }) {
                Text("Copy")
            }
        }
    }
}
