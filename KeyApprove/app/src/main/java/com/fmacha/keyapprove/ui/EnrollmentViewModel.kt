package com.fmacha.keyapprove.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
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

data class EnrollmentUiState(
    val sharedKey: SharedKey? = null,
    val isLoadingSharedKey: Boolean = true,
    val isEnrolling: Boolean = false,
    val isDeleting: Boolean = false,
    val showSoftwareFallbackDialog: Boolean = false,
    val error: String? = null,
) {
    val canEnroll: Boolean
        get() = sharedKey == null && !isEnrolling && !isLoadingSharedKey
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

    fun onEnrollSharedKey(prompt: EnrollmentPrompt) {
        if (!_uiState.value.canEnroll) return
        submitEnrollment(EnrollmentRequest(), prompt, probeSecurityLevel = true)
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
            _uiState.update { it.copy(error = null, isEnrolling = true) }
            try {
                if (probeSecurityLevel) {
                    val detectedLevel = withContext(Dispatchers.IO) {
                        repository.probeSecurityLevel()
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
                    it.copy(error = exception.message ?: "Could not enroll the shared key.")
                }
            } finally {
                _uiState.update { it.copy(isEnrolling = false) }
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
