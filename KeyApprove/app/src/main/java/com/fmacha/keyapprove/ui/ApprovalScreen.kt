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
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.fragment.app.FragmentActivity
import com.fmacha.keyapprove.core.Approval
import com.fmacha.keyapprove.core.Refused
import com.fmacha.keyapprove.core.ReplyMessage
import com.fmacha.keyapprove.keys.KeyVaultException
import com.fmacha.keyapprove.keys.PinGatedKeyVault
import com.fmacha.keyapprove.repository.PairingRepository
import com.fmacha.keyapprove.pairing.scan.PairingQrScanner
import com.fmacha.keyapprove.transport.NtfyTransport
import java.io.IOException
import kotlin.coroutines.resume
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import org.json.JSONException
import org.json.JSONObject

private sealed interface Step {
    object Entry : Step
    object Looking : Step
    class Ready(val selection: Approval.Selection) : Step
    object Releasing : Step
    class Done(val safe: String, val server: String) : Step
}

@Composable
fun ApprovalScreen(
    activity: FragmentActivity,
    vault: PinGatedKeyVault,
    device: String,
    pairingRepository: PairingRepository,
    modifier: Modifier = Modifier,
    isActive: Boolean = true,
) {
    val scope = rememberCoroutineScope()

    var step by remember { mutableStateOf<Step>(Step.Entry) }
    var safe by remember { mutableStateOf("") }
    var fingerprint by remember { mutableStateOf("") }
    var isScanning by remember { mutableStateOf(false) }
    var alertsAccepted by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var now by remember { mutableLongStateOf(System.currentTimeMillis() / 1000) }

    LaunchedEffect(isActive) {
        if (!isActive) isScanning = false
    }

    DisposableEffect(activity) {
        activity.window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        onDispose { activity.window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE) }
    }

    LaunchedEffect(step) {
        while (step is Step.Ready) {
            now = System.currentTimeMillis() / 1000
            delay(1000)
        }
    }

    fun lookUp(typedSafe: String, typedFingerprint: String) {
        scope.launch {
            error = null
            step = Step.Looking
            try {
                val selection = withContext(Dispatchers.IO) {
                    val pairings = pairingRepository.pairings.first()
                    Approval.prepareFromTopics(pairings, typedSafe, typedFingerprint, device)
                }
                alertsAccepted = false
                now = System.currentTimeMillis() / 1000
                step = Step.Ready(selection)
            } catch (e: Refused) {
                error = e.message ?: "Request refused."
                step = Step.Entry
            } catch (_: IOException) {
                error = "Could not read the saved pairings."
                step = Step.Entry
            }
        }
    }

    fun approve(selection: Approval.Selection) {
        scope.launch {
            error = null
            step = Step.Releasing
            val result = suspendCancellableCoroutine<Result<ReplyMessage>> { cont ->
                Approval.approve(activity, vault, selection.prepared, alertsAccepted) { cont.resume(it) }
            }
            val reply = result.getOrElse { failure ->
                if (failure is KeyVaultException.Cancelled) {
                    step = Step.Ready(selection)
                } else {
                    error = failure.userMessage()
                    step = Step.Entry
                }
                return@launch
            }
            try {
                withContext(Dispatchers.IO) {
                    Approval.publishReply(
                        NtfyTransport(selection.pairing.ntfy, selection.pairing.topic),
                        reply,
                    )
                }
                step = Step.Done(selection.prepared.request.safe, selection.prepared.request.server)
            } catch (e: Refused) {
                error = e.message ?: "Publishing the reply failed."
                step = Step.Entry
            }
        }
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

        when (val current = step) {
            Step.Entry -> {
                if (isScanning) {
                    PairingQrScanner(
                        onScannedText = { text ->
                            isScanning = false
                            val parsed = parseUnlockQr(text)
                            if (parsed == null) {
                                error = "That QR code is not an unlock request."
                            } else {
                                error = null
                                safe = parsed.first
                                fingerprint = parsed.second
                                lookUp(parsed.first.trim(), parsed.second)
                            }
                        },
                        onFailure = {
                            isScanning = false
                            error = "QR scanning failed. Try again or type the values."
                        },
                        onCancel = { isScanning = false },
                        modifier = Modifier.fillMaxWidth(),
                    )
                } else {
                    Text("Copy both values from the vault terminal, or scan its QR code.")
                    OutlinedTextField(
                        value = safe,
                        onValueChange = { safe = it },
                        label = { Text("Safe") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(
                            capitalization = KeyboardCapitalization.None,
                            keyboardType = KeyboardType.Ascii,
                        ),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = fingerprint,
                        onValueChange = { fingerprint = it },
                        label = { Text("Fingerprint") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(
                            capitalization = KeyboardCapitalization.None,
                            keyboardType = KeyboardType.Ascii,
                        ),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedButton(
                        onClick = {
                            error = null
                            isScanning = true
                        },
                    ) { Text("Scan unlock QR code") }
                    Button(
                        enabled = safe.isNotBlank() && fingerprint.isNotBlank(),
                        onClick = { lookUp(safe.trim(), fingerprint) },
                    ) { Text("Find request") }
                }
            }

            Step.Looking -> Text("Looking for the request…")

            is Step.Ready -> {
                val prepared = current.selection.prepared
                val left = prepared.secondsLeft(now)
                Text("Server: ${prepared.request.server}")
                Text("Safe: ${prepared.request.safe}")
                Text("Fingerprint: ${prepared.fingerprint}")
                if (left > 0) {
                    Text("Expires in: ${left / 60}m ${left % 60}s (by this clock)")
                } else {
                    Text("Expires in: already past", color = MaterialTheme.colorScheme.error)
                }
                prepared.alerts.forEach {
                    Text("!!! $it", color = MaterialTheme.colorScheme.error)
                }
                if (prepared.alerts.isNotEmpty()) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = alertsAccepted, onCheckedChange = { alertsAccepted = it })
                        Text("I understand and want to continue anyway")
                    }
                }
                Button(
                    enabled = prepared.alerts.isEmpty() || alertsAccepted,
                    onClick = { approve(current.selection) },
                ) { Text("Approve (screen lock)") }
                OutlinedButton(onClick = { step = Step.Entry }) { Text("Deny") }
            }

            Step.Releasing -> Text("Confirm with your screen lock. The reply is sent right after.")

            is Step.Done -> {
                Text("Approved. Reply sent for '${current.safe}' on '${current.server}'.")
                Button(
                    onClick = {
                        safe = ""
                        fingerprint = ""
                        step = Step.Entry
                    },
                ) { Text("New request") }
            }
        }

        error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        Spacer(Modifier.height(8.dp))
    }
}

private fun parseUnlockQr(text: String): Pair<String, String>? = try {
    val json = JSONObject(text)
    val safe = json.optString("safe")
    val fingerprint = json.optString("fingerprint")
    if (safe.isNotEmpty() && fingerprint.isNotEmpty()) safe to fingerprint else null
} catch (_: JSONException) {
    null
}

private fun Throwable.userMessage(): String {
    val refused = generateSequence(this) { it.cause }.firstOrNull { it is Refused }
    return (refused ?: this).message ?: "Unexpected failure."
}