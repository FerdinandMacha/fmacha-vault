package com.fmacha.keyapprove.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.fmacha.keyapprove.core.Protocol
import com.fmacha.keyapprove.keys.EnrollmentPrompt
import com.fmacha.keyapprove.keys.SecurityLevel
import com.fmacha.keyapprove.repository.EnrollmentRepository
import com.fmacha.keyapprove.repository.EnrollmentRequest
import com.fmacha.keyapprove.repository.KeyRegistration
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class EnrollmentUiState(
    val vaultName: String = "",
    val safeName: String = "",
    val deviceName: String = "",
    val registrations: List<KeyRegistration> = emptyList(),
    val isLoadingRegistrations: Boolean = true,
    val isAddingRegistration: Boolean = false,
    val deletingRegistrationKeys: Set<String> = emptySet(),
    val showSoftwareFallbackDialog: Boolean = false,
    val error: String? = null,
) {
    val isVaultNameInvalid: Boolean
        get() = vaultName.isNotEmpty() && vaultName.isBlank()

    val isSafeNameInvalid: Boolean
        get() = safeName.isNotEmpty() && !Protocol.isValidName("safe", safeName)

    val isDeviceNameInvalid: Boolean
        get() = deviceName.isNotEmpty() && !Protocol.isValidName("device", deviceName)

    val canAddRegistration: Boolean
        get() = vaultName.isNotBlank() &&
            Protocol.isValidName("safe", safeName) &&
            Protocol.isValidName("device", deviceName) &&
            !isAddingRegistration
}

class EnrollmentViewModel(
    private val repository: EnrollmentRepository,
) : ViewModel() {
    private val _uiState = MutableStateFlow(EnrollmentUiState())
    val uiState: StateFlow<EnrollmentUiState> = _uiState.asStateFlow()

    private var pendingSoftwareFallbackRequest: EnrollmentRequest? = null

    init {
        viewModelScope.launch {
            try {
                repository.registrations.collect { registrations ->
                    _uiState.update {
                        it.copy(registrations = registrations, isLoadingRegistrations = false)
                    }
                }
            } catch (exception: CancellationException) {
                throw exception
            } catch (exception: Exception) {
                _uiState.update {
                    it.copy(
                        isLoadingRegistrations = false,
                        error = exception.message ?: "Could not load registered keys.",
                    )
                }
            }
        }
    }

    fun onVaultNameChanged(value: String) {
        _uiState.update { it.copy(vaultName = value) }
    }

    fun onSafeNameChanged(value: String) {
        _uiState.update { it.copy(safeName = value.lowercase()) }
    }

    fun onDeviceNameChanged(value: String) {
        _uiState.update { it.copy(deviceName = value.lowercase()) }
    }

    fun onAddRegistration(prompt: EnrollmentPrompt) {
        val state = _uiState.value
        if (!state.canAddRegistration) return

        submitRegistration(
            EnrollmentRequest(
                vaultName = state.vaultName,
                safeName = state.safeName,
                deviceName = state.deviceName,
            ),
            prompt,
            probeSecurityLevel = true,
        )
    }

    fun onSoftwareFallbackConfirmed(prompt: EnrollmentPrompt) {
        val request = pendingSoftwareFallbackRequest ?: return
        pendingSoftwareFallbackRequest = null
        _uiState.update { it.copy(showSoftwareFallbackDialog = false) }
        submitRegistration(
            request.copy(acceptSoftwareFallback = true),
            prompt,
            probeSecurityLevel = false,
        )
    }

    fun onSoftwareFallbackDismissed() {
        pendingSoftwareFallbackRequest = null
        _uiState.update { it.copy(showSoftwareFallbackDialog = false) }
    }

    fun onDeleteRegistration(registration: KeyRegistration) {
        val key = registration.keyAlias
        if (key in _uiState.value.deletingRegistrationKeys) return

        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    error = null,
                    deletingRegistrationKeys = it.deletingRegistrationKeys + key,
                )
            }
            try {
                repository.deleteRegistration(registration.vaultName, registration.safeName)
            } catch (exception: CancellationException) {
                throw exception
            } catch (exception: Exception) {
                _uiState.update {
                    it.copy(error = exception.message ?: "Could not delete the key registration.")
                }
            } finally {
                _uiState.update {
                    it.copy(deletingRegistrationKeys = it.deletingRegistrationKeys - key)
                }
            }
        }
    }

    private fun submitRegistration(
        request: EnrollmentRequest,
        prompt: EnrollmentPrompt,
        probeSecurityLevel: Boolean,
    ) {
        if (_uiState.value.isAddingRegistration) return

        viewModelScope.launch {
            _uiState.update { it.copy(error = null, isAddingRegistration = true) }
            try {
                if (probeSecurityLevel) {
                    val detectedLevel = withContext(Dispatchers.IO) {
                        repository.probeSecurityLevel(request.vaultName, request.safeName)
                    }
                    if (detectedLevel == SecurityLevel.SOFTWARE) {
                        pendingSoftwareFallbackRequest = request
                        _uiState.update { it.copy(showSoftwareFallbackDialog = true) }
                        return@launch
                    }
                }

                repository.addRegistration(request, prompt)
                _uiState.update {
                    it.copy(vaultName = "", safeName = "", deviceName = "")
                }
            } catch (exception: CancellationException) {
                throw exception
            } catch (exception: Exception) {
                _uiState.update {
                    it.copy(error = exception.message ?: "Could not add the key registration.")
                }
            } finally {
                _uiState.update { it.copy(isAddingRegistration = false) }
            }
        }
    }

    class Factory(
        private val repository: EnrollmentRepository,
    ) : ViewModelProvider.Factory {
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            if (!modelClass.isAssignableFrom(EnrollmentViewModel::class.java)) {
                throw IllegalArgumentException("Unknown ViewModel class: ${modelClass.name}")
            }
            @Suppress("UNCHECKED_CAST")
            return EnrollmentViewModel(repository) as T
        }
    }
}
