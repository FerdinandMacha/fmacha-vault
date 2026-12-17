package com.fmacha.keyapprove

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.fmacha.keyapprove.keys.KeyVaultException
import com.fmacha.keyapprove.keys.SecurityLevel
import com.fmacha.keyapprove.core.Protocol
import com.fmacha.keyapprove.repository.EnrollmentRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class MainUiState(
    val activeDeviceName: String? = null,
    val activeDeviceError: String? = null,
    val keyStoreStatus: KeyStoreStatus = KeyStoreStatus.Checking,
)

sealed interface KeyStoreStatus {
    data object Checking : KeyStoreStatus
    data object ScreenLockRequired : KeyStoreStatus
    data class Available(val level: SecurityLevel) : KeyStoreStatus
    data class Unavailable(val message: String?) : KeyStoreStatus
}

class MainViewModel(
    private val enrollmentRepository: EnrollmentRepository,
    private val probeSecurityLevel: () -> SecurityLevel,
) : ViewModel() {
    private val _uiState = MutableStateFlow(MainUiState())
    val uiState: StateFlow<MainUiState> = _uiState.asStateFlow()

    init {
        observeActiveDevice()
        checkKeyStoreCapability()
    }

    private fun observeActiveDevice() {
        viewModelScope.launch {
            try {
                enrollmentRepository.activeDeviceName.collect { activeDeviceName ->
                    _uiState.update {
                        it.copy(
                            activeDeviceName = activeDeviceName?.takeIf {
                                Protocol.isValidName("device", it)
                            },
                            activeDeviceError = null,
                        )
                    }
                }
            } catch (exception: CancellationException) {
                throw exception
            } catch (exception: Exception) {
                _uiState.update {
                    it.copy(activeDeviceError = exception.message ?: "Could not read the active device.")
                }
            }
        }
    }

    private fun checkKeyStoreCapability() {
        viewModelScope.launch {
            val status = try {
                KeyStoreStatus.Available(
                    withContext(Dispatchers.IO) { probeSecurityLevel() },
                )
            } catch (exception: CancellationException) {
                throw exception
            } catch (_: KeyVaultException.NoScreenLock) {
                KeyStoreStatus.ScreenLockRequired
            } catch (exception: Exception) {
                KeyStoreStatus.Unavailable(exception.message ?: exception::class.simpleName)
            }
            _uiState.update { it.copy(keyStoreStatus = status) }
        }
    }

    class Factory(
        private val enrollmentRepository: EnrollmentRepository,
        private val probeSecurityLevel: () -> SecurityLevel,
    ) : ViewModelProvider.Factory {
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            if (!modelClass.isAssignableFrom(MainViewModel::class.java)) {
                throw IllegalArgumentException("Unknown ViewModel class: ${modelClass.name}")
            }
            @Suppress("UNCHECKED_CAST")
            return MainViewModel(enrollmentRepository, probeSecurityLevel) as T
        }
    }
}
