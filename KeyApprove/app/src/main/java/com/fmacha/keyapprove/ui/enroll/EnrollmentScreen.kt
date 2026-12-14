package com.fmacha.keyapprove.ui.enroll

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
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
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.fragment.app.FragmentActivity
import com.fmacha.keyapprove.core.Protocol
import com.fmacha.keyapprove.keys.KeyVaultException
import com.fmacha.keyapprove.keys.PinGatedKeyVault
import com.fmacha.keyapprove.keys.SecurityLevel
import kage.crypto.x25519.X25519Identity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.coroutines.resume

@Composable
fun EnrollmentScreen(
    activity: FragmentActivity,
    vault: PinGatedKeyVault,
    modifier: Modifier = Modifier,
    onDeviceNameChanged: (String?) -> Unit = {},
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val clipboardManager = LocalClipboardManager.current

    var deviceName by remember { mutableStateOf("") }
    var isEnrolled by remember { mutableStateOf(vault.isEnrolled()) }
    var securityLevel by remember { mutableStateOf<SecurityLevel?>(null) }
    var publicKey by remember { mutableStateOf(vault.publicKey()) }
    var isEnrolling by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var showResetDialog by remember { mutableStateOf(false) }
    var showSoftwareFallbackDialog by remember { mutableStateOf(false) }

    // Simple file persistence for the device name, matching the Python runbook's keys/device.name
    val nameFile = remember(context) { File(context.filesDir, "device.name") }

    // Load security level and device name if already enrolled
    LaunchedEffect(isEnrolled) {
        if (isEnrolled) {
            securityLevel = try { vault.securityLevel() } catch (e: Exception) { null }
            if (nameFile.exists()) {
                deviceName = withContext(Dispatchers.IO) { nameFile.readText().trim() }
            }
        } else {
            securityLevel = null
            publicKey = null
            deviceName = ""
        }
    }

    // Live validation using your existing Protocol rules
    val isNameValid = Protocol.isValidName("device", deviceName)

    fun enroll(acceptSoftwareFallback: Boolean = false) {
        scope.launch {
            error = null
            isEnrolling = true
            try {
                if (!acceptSoftwareFallback) {
                    val detectedLevel = withContext(Dispatchers.IO) { vault.probeSecurityLevel() }
                    if (detectedLevel == SecurityLevel.SOFTWARE) {
                        showSoftwareFallbackDialog = true
                        return@launch
                    }
                }

                // 1. Generate the age keypair using kage
                val identity = X25519Identity.new()
                val secretBytes = identity.encodeToString().toByteArray(Charsets.UTF_8)
                val pubKey = identity.recipient().encodeToString()

                // 2. Wrap the callback-based vault.enroll into a suspend function
                val result = suspendCancellableCoroutine { cont ->
                    vault.enroll(
                        activity,
                        secretBytes,
                        pubKey,
                        acceptSoftwareFallback = acceptSoftwareFallback,
                    ) { cont.resume(it) }
                }

                result.fold(
                    onSuccess = { level ->
                        // 3. Persist the device name on success
                        withContext(Dispatchers.IO) {
                            nameFile.writeText(deviceName)
                        }
                        onDeviceNameChanged(deviceName)
                        securityLevel = level
                        publicKey = pubKey
                        isEnrolled = true
                    },
                    onFailure = { e ->
                        error = (e as? KeyVaultException)?.message ?: e.message ?: "Enrollment failed"
                    }
                )
            } catch (e: Exception) {
                error = e.message ?: "Key generation failed"
            } finally {
                isEnrolling = false
            }
        }
    }

    fun reset() {
        scope.launch {
            withContext(Dispatchers.IO) {
                vault.reset()
                nameFile.delete()
            }
            onDeviceNameChanged(null)
            isEnrolled = false
            showResetDialog = false
            error = null
        }
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Text("Authenticator Enrollment", style = MaterialTheme.typography.headlineMedium)
        HorizontalDivider()

        if (!isEnrolled) {
            // ==========================================
            // STATE 1: UNENROLLED
            // ==========================================
            Text("Enter a name for this device. This name will be used on the server to identify this authenticator.")

            OutlinedTextField(
                value = deviceName,
                onValueChange = { deviceName = it.lowercase() }, // Force lowercase to match regex rule
                label = { Text("Device Name") },
                singleLine = true,
                isError = deviceName.isNotEmpty() && !isNameValid,
                supportingText = {
                    if (deviceName.isNotEmpty() && !isNameValid) {
                        Text("Lowercase letters, digits, and hyphens. Max 31 chars. Must start with alphanumeric.")
                    } else {
                        Text("e.g., phone-a25")
                    }
                },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii),
                modifier = Modifier.fillMaxWidth()
            )

            Button(
                onClick = { enroll() },
                enabled = isNameValid && !isEnrolling,
                modifier = Modifier.fillMaxWidth()
            ) {
                if (isEnrolling) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(24.dp),
                        color = MaterialTheme.colorScheme.onPrimary
                    )
                    Spacer(Modifier.width(8.dp))
                }
                Text("Generate Key & Enroll")
            }
        } else {
            // ==========================================
            // STATE 2: ENROLLED
            // ==========================================

            // Security Warning / Status Banner
            if (securityLevel == SecurityLevel.SOFTWARE) {
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Text("Software-backed Keystore", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onErrorContainer)
                        Spacer(Modifier.height(4.dp))
                        Text(
                            "This device does not have a hardware-backed TEE/StrongBox. The key is protected by the Android sandbox and your screen lock. This is a documented Q1 downgrade.",
                            color = MaterialTheme.colorScheme.onErrorContainer
                        )
                    }
                }
            } else {
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Text("Hardware-backed Keystore", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onPrimaryContainer)
                        Spacer(Modifier.height(4.dp))
                        Text(
                            "Security Level: ${securityLevel?.name ?: "UNKNOWN"}",
                            color = MaterialTheme.colorScheme.onPrimaryContainer
                        )
                    }
                }
            }

            Text("Device Credentials", style = MaterialTheme.typography.titleLarge)

            CredentialRow(label = "Device Name", value = deviceName, clipboardManager = clipboardManager)

            publicKey?.let { pk ->
                // Using your existing Protocol.kt functions!
                val fingerprint = try {
                    Protocol.showFingerprint(Protocol.deviceFingerprint(pk))
                } catch (e: Exception) {
                    "Invalid Key"
                }
                CredentialRow(label = "Fingerprint", value = fingerprint, clipboardManager = clipboardManager, highlight = true)
                CredentialRow(label = "Public Key", value = pk, clipboardManager = clipboardManager)
            }

            HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp))

            Text("Next Steps", style = MaterialTheme.typography.titleMedium)
            Text("1. Run `device-register.py ${deviceName} <pubkey>` on your Fedora server.")
            Text("2. Compare the fingerprint on the server terminal with the one above before typing `yes`.")

            Spacer(Modifier.height(24.dp))

            Text("Danger Zone", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.error)
            OutlinedButton(
                onClick = { showResetDialog = true },
                colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("Reset Key & Unenroll")
            }
        }

        error?.let {
            Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
        }
    }

    if (showResetDialog) {
        AlertDialog(
            onDismissRequest = { showResetDialog = false },
            title = { Text("Reset Key?") },
            text = { Text("This will permanently destroy the private key on this device. You will need to re-enroll this device on the server. This action cannot be undone.") },
            confirmButton = {
                TextButton(
                    onClick = { reset() },
                    colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)
                ) {
                    Text("Destroy Key")
                }
            },
            dismissButton = {
                TextButton(onClick = { showResetDialog = false }) {
                    Text("Cancel")
                }
            }
        )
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
                        enroll(acceptSoftwareFallback = true)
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
private fun CredentialRow(
    label: String,
    value: String,
    clipboardManager: androidx.compose.ui.platform.ClipboardManager,
    highlight: Boolean = false
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(
                text = value,
                style = if (highlight) MaterialTheme.typography.titleLarge else MaterialTheme.typography.bodyLarge,
                color = if (highlight) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.weight(1f)
            )
            TextButton(onClick = { clipboardManager.setText(AnnotatedString(value)) }) {
                Text("Copy")
            }
        }
    }
}