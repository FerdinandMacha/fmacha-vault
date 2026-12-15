package com.fmacha.keyapprove.ui.enroll

import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ClipboardManager
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.fragment.app.FragmentActivity
import com.fmacha.keyapprove.core.Protocol
import com.fmacha.keyapprove.keys.SecurityLevel
import com.fmacha.keyapprove.repository.EnrollmentRepository
import com.fmacha.keyapprove.repository.KeyRegistration
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun EnrollmentScreen(
    activity: FragmentActivity,
    repository: EnrollmentRepository,
    modifier: Modifier = Modifier,
    onDeviceNameChanged: (String?) -> Unit = {},
) {
    val scope = rememberCoroutineScope()
    val clipboardManager = LocalClipboardManager.current

    var vaultName by remember { mutableStateOf("") }
    var safeName by remember { mutableStateOf("") }
    var deviceName by remember { mutableStateOf("") }
    var registrations by remember { mutableStateOf<List<KeyRegistration>>(emptyList()) }
    var isEnrolling by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var showSoftwareFallbackDialog by remember { mutableStateOf(false) }

    LaunchedEffect(repository) {
        try {
            repository.registrations.collect { registrations = it }
        } catch (exception: CancellationException) {
            throw exception
        } catch (exception: Exception) {
            error = exception.message ?: "Could not load registered keys."
        }
    }

    val isSafeValid = Protocol.isValidName("safe", safeName)
    val isDeviceNameValid = Protocol.isValidName("device", deviceName)
    val canAddRegistration = vaultName.isNotBlank() && isSafeValid && isDeviceNameValid && !isEnrolling

    fun addRegistration(acceptSoftwareFallback: Boolean = false) {
        scope.launch {
            error = null
            isEnrolling = true
            try {
                if (!acceptSoftwareFallback) {
                    val detectedLevel = withContext(Dispatchers.IO) {
                        repository.probeSecurityLevel(vaultName, safeName)
                    }
                    if (detectedLevel == SecurityLevel.SOFTWARE) {
                        showSoftwareFallbackDialog = true
                        return@launch
                    }
                }

                repository.addRegistration(
                    activity = activity,
                    vaultName = vaultName,
                    safeName = safeName,
                    deviceName = deviceName,
                    acceptSoftwareFallback = acceptSoftwareFallback,
                )
                onDeviceNameChanged(repository.activeDeviceName.first())
                vaultName = ""
                safeName = ""
                deviceName = ""
            } catch (exception: CancellationException) {
                throw exception
            } catch (exception: Exception) {
                error = exception.message ?: "Could not add the key registration."
            } finally {
                isEnrolling = false
            }
        }
    }

    fun deleteRegistration(registration: KeyRegistration) {
        scope.launch {
            error = null
            try {
                repository.deleteRegistration(registration.vaultName, registration.safeName)
                onDeviceNameChanged(repository.activeDeviceName.first())
            } catch (exception: CancellationException) {
                throw exception
            } catch (exception: Exception) {
                error = exception.message ?: "Could not delete the key registration."
            }
        }
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text("Authenticator Enrollment", style = MaterialTheme.typography.headlineMedium)
        HorizontalDivider()
        Text("Add a key for a vault and safe. The device name labels its slot in that safe and can be reused for another safe.")

        OutlinedTextField(
            value = vaultName,
            onValueChange = { vaultName = it },
            label = { Text("Vault Name") },
            singleLine = true,
            isError = vaultName.isNotEmpty() && vaultName.isBlank(),
            modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
            value = safeName,
            onValueChange = { safeName = it.lowercase() },
            label = { Text("Safe Name") },
            singleLine = true,
            isError = safeName.isNotEmpty() && !isSafeValid,
            supportingText = {
                if (safeName.isNotEmpty() && !isSafeValid) {
                    Text("Use lowercase letters, digits, and hyphens; start with a letter or digit.")
                }
            },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii),
            modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
            value = deviceName,
            onValueChange = { deviceName = it.lowercase() },
            label = { Text("Device Name") },
            singleLine = true,
            isError = deviceName.isNotEmpty() && !isDeviceNameValid,
            supportingText = {
                if (deviceName.isNotEmpty() && !isDeviceNameValid) {
                    Text("Use lowercase letters, digits, and hyphens; start with a letter or digit.")
                }
            },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii),
            modifier = Modifier.fillMaxWidth(),
        )

        Button(
            onClick = { addRegistration() },
            enabled = canAddRegistration,
            modifier = Modifier.fillMaxWidth(),
        ) {
            if (isEnrolling) {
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
        if (registrations.isEmpty()) {
            Text("No keys registered yet.")
        } else {
            registrations.forEach { registration ->
                RegistrationCard(
                    registration = registration,
                    clipboardManager = clipboardManager,
                    onDelete = { deleteRegistration(registration) },
                )
            }
        }

        error?.let {
            Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
        }
    }

    if (showSoftwareFallbackDialog) {
        AlertDialog(
            onDismissRequest = { showSoftwareFallbackDialog = false },
            title = { Text("Use a software-backed key?") },
            text = {
                Text(
                    "This device cannot protect the enrollment key with secure hardware. " +
                        "A software-backed key is less secure because it lacks hardware isolation. " +
                        "Continue only if you accept this reduced protection.",
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showSoftwareFallbackDialog = false
                        addRegistration(acceptSoftwareFallback = true)
                    },
                ) {
                    Text("Use Software Key")
                }
            },
            dismissButton = {
                TextButton(onClick = { showSoftwareFallbackDialog = false }) {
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
                    colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
                ) {
                    Text("Delete")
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
