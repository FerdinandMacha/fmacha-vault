package com.fmacha.keyapprove

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.fmacha.keyapprove.keys.KeyVaultException
import com.fmacha.keyapprove.keys.PinGatedKeyVault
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
    private val createKeyVault: () -> PinGatedKeyVault,
) : ViewModel() {
    private val _uiState = MutableStateFlow(MainUiState())
    val uiState: StateFlow<MainUiState> = _uiState.asStateFlow()
    private val _keyVault = MutableStateFlow<PinGatedKeyVault?>(null)
    val keyVault: StateFlow<PinGatedKeyVault?> = _keyVault.asStateFlow()

    init {
        observeActiveDevice()
        initializeKeyVault()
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

    private fun initializeKeyVault() {
        viewModelScope.launch {
            val initialization = try {
                withContext(Dispatchers.IO) {
                    val vault = createKeyVault()
                    val status = try {
                        KeyStoreStatus.Available(vault.probeSecurityLevel())
                    } catch (exception: CancellationException) {
                        throw exception
                    } catch (_: KeyVaultException.NoScreenLock) {
                        KeyStoreStatus.ScreenLockRequired
                    } catch (exception: Exception) {
                        KeyStoreStatus.Unavailable(exception.message ?: exception::class.simpleName)
                    }
                    KeyVaultInitialization(vault, status)
                }
            } catch (exception: CancellationException) {
                throw exception
            } catch (_: KeyVaultException.NoScreenLock) {
                KeyVaultInitialization(null, KeyStoreStatus.ScreenLockRequired)
            } catch (exception: Exception) {
                KeyVaultInitialization(
                    null,
                    KeyStoreStatus.Unavailable(exception.message ?: exception::class.simpleName),
                )
            }
            _keyVault.value = initialization.vault
            _uiState.update { it.copy(keyStoreStatus = initialization.status) }
        }
    }

    class Factory(
        private val enrollmentRepository: EnrollmentRepository,
        private val createKeyVault: () -> PinGatedKeyVault,
    ) : ViewModelProvider.Factory {
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            if (!modelClass.isAssignableFrom(MainViewModel::class.java)) {
                throw IllegalArgumentException("Unknown ViewModel class: ${modelClass.name}")
            }
            @Suppress("UNCHECKED_CAST")
            return MainViewModel(enrollmentRepository, createKeyVault) as T
        }
    }
}

private data class KeyVaultInitialization(
    val vault: PinGatedKeyVault?,
    val status: KeyStoreStatus,
)
