package com.fmacha.keyapprove.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.fmacha.keyapprove.core.Protocol
import com.fmacha.keyapprove.keys.EnrollmentPrompt
import com.fmacha.keyapprove.keys.SecurityLevel
import com.fmacha.keyapprove.repository.EnrollmentRepository
import com.fmacha.keyapprove.repository.EnrollmentRequest
import com.fmacha.keyapprove.repository.SharedKey
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

data class EnrollmentUiState(
    val sharedKey: SharedKey? = null,
    val deviceName: String = "",
    val isLoadingSharedKey: Boolean = true,
    val isProbingSecurityLevel: Boolean = true,
    val detectedSecurityLevel: SecurityLevel? = null,
    val securityProbeError: String? = null,
    val isEnrolling: Boolean = false,
    val isDeleting: Boolean = false,
    val showSoftwareFallbackDialog: Boolean = false,
    val error: String? = null,
) {
    val isDeviceNameValid: Boolean
        get() = Protocol.isValidName("device", deviceName)

    val deviceNameError: String?
        get() = if (deviceName.isNotEmpty() && !isDeviceNameValid) {
            "Use lowercase letters, digits, and hyphens; start with a letter or digit."
        } else {
            null
        }

    val canEnroll: Boolean
        get() = sharedKey == null &&
            isDeviceNameValid &&
            !isEnrolling &&
            !isLoadingSharedKey &&
            !isProbingSecurityLevel
}

class EnrollmentViewModel(
    private val repository: EnrollmentRepository,
    defaultDeviceName: String = "",
) : ViewModel() {
    private val _uiState = MutableStateFlow(EnrollmentUiState(deviceName = defaultDeviceName))
    val uiState: StateFlow<EnrollmentUiState> = _uiState.asStateFlow()

    private var pendingSoftwareFallbackRequest: EnrollmentRequest? = null

    init {
        viewModelScope.launch {
            try {
                val securityLevel = withContext(Dispatchers.IO) {
                    repository.probeSecurityLevel()
                }
                _uiState.update {
                    it.copy(
                        detectedSecurityLevel = securityLevel,
                        isProbingSecurityLevel = false,
                        securityProbeError = null,
                    )
                }
            } catch (exception: CancellationException) {
                throw exception
            } catch (exception: Exception) {
                _uiState.update {
                    it.copy(
                        isProbingSecurityLevel = false,
                        securityProbeError = exception.message ?: "Could not check secure storage.",
                    )
                }
            }
        }

        viewModelScope.launch {
            try {
                repository.sharedKey.collect { sharedKey ->
                    _uiState.update {
                        it.copy(sharedKey = sharedKey, isLoadingSharedKey = false)
                    }
                }
            } catch (exception: CancellationException) {
                throw exception
            } catch (exception: Exception) {
                _uiState.update {
                    it.copy(
                        isLoadingSharedKey = false,
                        error = exception.message ?: "Could not load the shared key.",
                    )
                }
            }
        }
    }

    fun onDeviceNameChanged(deviceName: String) {
        val sanitized = deviceName
            .lowercase()
            .replace(Regex("[^a-z0-9-]"), "")
            .take(31)
        _uiState.update { it.copy(deviceName = sanitized, error = null) }
    }

    fun onEnrollSharedKey(prompt: EnrollmentPrompt) {
        val state = _uiState.value
        if (!state.canEnroll) return

        val request = EnrollmentRequest(deviceName = state.deviceName)
        if (state.detectedSecurityLevel == SecurityLevel.SOFTWARE) {
            pendingSoftwareFallbackRequest = request
            _uiState.update { it.copy(showSoftwareFallbackDialog = true) }
        } else {
            submitEnrollment(
                request = request,
                prompt = prompt,
                probeSecurityLevel = state.detectedSecurityLevel == null,
            )
        }
    }

    fun onSoftwareFallbackConfirmed(prompt: EnrollmentPrompt) {
        val request = pendingSoftwareFallbackRequest ?: return
        pendingSoftwareFallbackRequest = null
        _uiState.update { it.copy(showSoftwareFallbackDialog = false) }
        submitEnrollment(request.copy(acceptSoftwareFallback = true), prompt, probeSecurityLevel = false)
    }

    fun onSoftwareFallbackDismissed() {
        pendingSoftwareFallbackRequest = null
        _uiState.update { it.copy(showSoftwareFallbackDialog = false) }
    }

    fun onDeleteSharedKey() {
        if (_uiState.value.isDeleting) return
        viewModelScope.launch {
            _uiState.update { it.copy(error = null, isDeleting = true) }
            try {
                repository.deleteSharedKey()
            } catch (exception: CancellationException) {
                throw exception
            } catch (exception: Exception) {
                _uiState.update { it.copy(error = exception.message ?: "Could not delete the shared key.") }
            } finally {
                _uiState.update { it.copy(isDeleting = false) }
            }
        }
    }

    private fun submitEnrollment(
        request: EnrollmentRequest,
        prompt: EnrollmentPrompt,
        probeSecurityLevel: Boolean,
    ) {
        if (_uiState.value.isEnrolling || _uiState.value.sharedKey != null) return

        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    error = null,
                    securityProbeError = null,
                    isEnrolling = true,
                    isProbingSecurityLevel = probeSecurityLevel,
                )
            }
            try {
                if (probeSecurityLevel) {
                    val detectedLevel = withContext(Dispatchers.IO) {
                        repository.probeSecurityLevel()
                    }
                    _uiState.update {
                        it.copy(
                            detectedSecurityLevel = detectedLevel,
                            isProbingSecurityLevel = false,
                        )
                    }
                    if (detectedLevel == SecurityLevel.SOFTWARE) {
                        pendingSoftwareFallbackRequest = request
                        _uiState.update { it.copy(showSoftwareFallbackDialog = true) }
                        return@launch
                    }
                }

                repository.enrollSharedKey(request, prompt)
            } catch (exception: CancellationException) {
                throw exception
            } catch (exception: Exception) {
                _uiState.update {
                    val message = exception.message ?: "Could not enroll the shared key."
                    it.copy(
                        error = message,
                        securityProbeError = if (probeSecurityLevel) message else it.securityProbeError,
                    )
                }
            } finally {
                _uiState.update {
                    it.copy(isEnrolling = false, isProbingSecurityLevel = false)
                }
            }
        }
    }

    class Factory(
        private val repository: EnrollmentRepository,
        private val defaultDeviceName: String = "",
    ) : ViewModelProvider.Factory {
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            if (!modelClass.isAssignableFrom(EnrollmentViewModel::class.java)) {
                throw IllegalArgumentException("Unknown ViewModel class: ${modelClass.name}")
            }
            @Suppress("UNCHECKED_CAST")
            return EnrollmentViewModel(repository, defaultDeviceName) as T
        }
    }
}

fun defaultDeviceNameFromModel(model: String): String {
    val normalized = model.lowercase(Locale.ROOT)
        .replace(Regex("[^a-z0-9-]+"), "-")
        .replace(Regex("-+"), "-")
        .trim('-')
        .take(31)
        .trimEnd('-')
    return normalized.ifEmpty { "android-device" }
}
