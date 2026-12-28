package com.fmacha.keyapprove.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.fmacha.keyapprove.core.Approval
import com.fmacha.keyapprove.core.ApprovalPrompt
import com.fmacha.keyapprove.core.ApprovalWorkflow
import com.fmacha.keyapprove.core.Refused
import com.fmacha.keyapprove.keys.KeyVaultException
import com.fmacha.keyapprove.repository.PairingRepository
import com.fmacha.keyapprove.repository.SharedKey
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONException
import org.json.JSONObject

sealed interface ApprovalStep {
    data object Entry : ApprovalStep
    data object Looking : ApprovalStep
    data class Ready(val review: ApprovalReview) : ApprovalStep
    data object Releasing : ApprovalStep
    data class Done(val safe: String, val server: String) : ApprovalStep
    data class Denied(val safe: String, val server: String) : ApprovalStep
}

data class ApprovalReview(
    val server: String,
    val safe: String,
    val fingerprint: String,
    val alerts: List<String>,
    val expiresAtEpochSeconds: Long,
)

data class ApprovalUiState(
    val step: ApprovalStep = ApprovalStep.Entry,
    val safe: String = "",
    val fingerprint: String = "",
    val isScanning: Boolean = false,
    val alertsAccepted: Boolean = false,
    val error: String? = null,
    val nowEpochSeconds: Long = System.currentTimeMillis() / 1000,
) {
    val canFindRequest: Boolean
        get() = safe.isNotBlank() && fingerprint.isNotBlank() && step == ApprovalStep.Entry

    val canApprove: Boolean
        get() = (step as? ApprovalStep.Ready)?.review?.alerts?.isEmpty() == true ||
                (step is ApprovalStep.Ready && alertsAccepted)
}

class ApprovalViewModel(
    private val pairingRepository: PairingRepository,
    private val enrolledKey: Flow<SharedKey?>,
    private val approvalWorkflow: ApprovalWorkflow,
) : ViewModel() {
    private val _uiState = MutableStateFlow(ApprovalUiState())
    val uiState: StateFlow<ApprovalUiState> = _uiState.asStateFlow()

    private var currentSelection: Approval.Selection? = null
    private var countdownJob: Job? = null

    fun onSafeChanged(value: String) {
        _uiState.update { it.copy(safe = value) }
    }

    fun onFingerprintChanged(value: String) {
        _uiState.update { it.copy(fingerprint = value) }
    }

    fun onScanRequested() {
        if (_uiState.value.step != ApprovalStep.Entry) return
        _uiState.update { it.copy(error = null, isScanning = true) }
    }

    fun onScreenInactive() {
        _uiState.update { it.copy(isScanning = false) }
    }

    fun onScanCancelled() {
        _uiState.update { it.copy(isScanning = false) }
    }

    fun onScanFailure() {
        _uiState.update {
            it.copy(
                isScanning = false,
                error = "QR scanning failed. Try again or type the values.",
            )
        }
    }

    fun onQrScanned(text: String) {
        if (!_uiState.value.isScanning) return
        val values = parseUnlockQr(text)
        if (values == null) {
            _uiState.update {
                it.copy(isScanning = false, error = "That QR code is not an unlock request.")
            }
            return
        }
        _uiState.update { it.copy(safe = values.first, fingerprint = values.second) }
        findRequest(values.first.trim(), values.second)
    }

    fun onFindRequest() {
        val state = _uiState.value
        if (!state.canFindRequest) return
        findRequest(state.safe.trim(), state.fingerprint)
    }

    private fun findRequest(typedSafe: String, typedFingerprint: String) {
        stopCountdown()
        currentSelection = null
        _uiState.update {
            it.copy(
                error = null,
                isScanning = false,
                alertsAccepted = false,
                step = ApprovalStep.Looking,
            )
        }
        viewModelScope.launch {
            try {
                val selection = withContext(Dispatchers.IO) {
                    val deviceName = enrolledKey.first()?.deviceName?.takeIf { it.isNotEmpty() }
                        ?: throw Refused("no device key is enrolled on this phone: enroll one on the Enrollment tab first")
                    val pairings = pairingRepository.pairings.first()
                    approvalWorkflow.findSelection(pairings, deviceName, typedSafe, typedFingerprint)
                }
                currentSelection = selection
                val prepared = selection.prepared
                val review = ApprovalReview(
                    server = prepared.request.server,
                    safe = prepared.request.safe,
                    fingerprint = prepared.fingerprint,
                    alerts = prepared.alerts,
                    expiresAtEpochSeconds = prepared.request.exp,
                )
                _uiState.update {
                    it.copy(
                        step = ApprovalStep.Ready(review),
                        alertsAccepted = false,
                        error = null,
                        nowEpochSeconds = currentEpochSeconds(),
                    )
                }
                startCountdown()
            } catch (exception: CancellationException) {
                throw exception
            } catch (exception: Refused) {
                currentSelection = null
                _uiState.update {
                    it.copy(step = ApprovalStep.Entry, error = exception.message ?: "Request refused.")
                }
            } catch (_: IOException) {
                currentSelection = null
                _uiState.update {
                    it.copy(step = ApprovalStep.Entry, error = "Could not read the saved pairings.")
                }
            } catch (exception: Exception) {
                currentSelection = null
                _uiState.update {
                    it.copy(step = ApprovalStep.Entry, error = exception.userMessage())
                }
            }
        }
    }

    fun onAlertsAcceptedChanged(accepted: Boolean) {
        if (_uiState.value.step is ApprovalStep.Ready) {
            _uiState.update { it.copy(alertsAccepted = accepted) }
        }
    }

    fun onDeny() {
        val review = (_uiState.value.step as? ApprovalStep.Ready)?.review ?: return
        currentSelection = null
        stopCountdown()
        _uiState.update {
            it.copy(
                step = ApprovalStep.Denied(safe = review.safe, server = review.server),
                alertsAccepted = false,
                isScanning = false,
            )
        }
    }

    fun onApprove(prompt: ApprovalPrompt) {
        val ready = _uiState.value.step as? ApprovalStep.Ready ?: return
        val selection = currentSelection ?: return
        if (!_uiState.value.canApprove) return
        val alertsAccepted = _uiState.value.alertsAccepted

        _uiState.update { it.copy(step = ApprovalStep.Releasing, error = null) }
        viewModelScope.launch {
            try {
                val reply = prompt.approve(selection.prepared, alertsAccepted)
                withContext(Dispatchers.IO) {
                    approvalWorkflow.publishReply(selection, reply)
                }
                currentSelection = null
                stopCountdown()
                _uiState.update {
                    it.copy(
                        step = ApprovalStep.Done(
                            safe = selection.prepared.request.safe,
                            server = selection.prepared.request.server,
                        ),
                        error = null,
                    )
                }
            } catch (_: KeyVaultException.Cancelled) {
                _uiState.update { it.copy(step = ready, error = null) }
            } catch (exception: CancellationException) {
                _uiState.update { it.copy(step = ready) }
                throw exception
            } catch (exception: Exception) {
                currentSelection = null
                stopCountdown()
                _uiState.update {
                    it.copy(step = ApprovalStep.Entry, error = exception.userMessage())
                }
            }
        }
    }

    fun onNewRequest() {
        currentSelection = null
        stopCountdown()
        _uiState.value = ApprovalUiState()
    }

    private fun startCountdown() {
        stopCountdown()
        countdownJob = viewModelScope.launch {
            while (true) {
                delay(1_000)
                _uiState.update { it.copy(nowEpochSeconds = currentEpochSeconds()) }
            }
        }
    }

    private fun stopCountdown() {
        countdownJob?.cancel()
        countdownJob = null
    }

    class Factory(
        private val pairingRepository: PairingRepository,
        private val enrolledKey: Flow<SharedKey?>,
        private val approvalWorkflow: ApprovalWorkflow,
    ) : ViewModelProvider.Factory {
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            if (!modelClass.isAssignableFrom(ApprovalViewModel::class.java)) {
                throw IllegalArgumentException("Unknown ViewModel class: ${modelClass.name}")
            }
            @Suppress("UNCHECKED_CAST")
            return ApprovalViewModel(pairingRepository, enrolledKey, approvalWorkflow) as T
        }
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

private fun currentEpochSeconds(): Long = System.currentTimeMillis() / 1000

private fun Throwable.userMessage(): String {
    val refused = generateSequence(this) { it.cause }.firstOrNull { it is Refused }
    return (refused ?: this).message ?: "Unexpected failure."
}