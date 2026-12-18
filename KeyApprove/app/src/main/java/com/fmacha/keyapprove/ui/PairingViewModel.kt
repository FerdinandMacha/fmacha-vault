package com.fmacha.keyapprove.ui

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.fmacha.keyapprove.core.Refused
import com.fmacha.keyapprove.pairing.PairingConfig
import com.fmacha.keyapprove.pairing.PairingConfigReader
import com.fmacha.keyapprove.repository.PairingRepository
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class PairingUiState(
    val pairings: List<PairingConfig> = emptyList(),
    val deviceNameDrafts: Map<String, String> = emptyMap(),
    val isLoadingPairings: Boolean = true,
    val isScanning: Boolean = false,
    val isImporting: Boolean = false,
    val updatingPairings: Set<String> = emptySet(),
    val status: String? = null,
    val error: String? = null,
)

class PairingViewModel(
    private val repository: PairingRepository,
    private val configReader: PairingConfigReader,
) : ViewModel() {
    private val _uiState = MutableStateFlow(PairingUiState())
    val uiState: StateFlow<PairingUiState> = _uiState.asStateFlow()

    init {
        viewModelScope.launch {
            try {
                repository.pairings.collect { pairings ->
                    _uiState.update {
                        it.copy(pairings = pairings, isLoadingPairings = false)
                    }
                }
            } catch (exception: CancellationException) {
                throw exception
            } catch (exception: Refused) {
                _uiState.update {
                    it.copy(
                        isLoadingPairings = false,
                        error = "A saved pairing config is invalid: ${exception.message}",
                    )
                }
            } catch (_: IOException) {
                _uiState.update {
                    it.copy(isLoadingPairings = false, error = "Could not read saved pairing configs.")
                }
            } catch (exception: Exception) {
                _uiState.update {
                    it.copy(
                        isLoadingPairings = false,
                        error = exception.message ?: "Could not load saved pairings.",
                    )
                }
            } finally {
                _uiState.update { it.copy(isLoadingPairings = false) }
            }
        }
    }

    fun onScanRequested() {
        if (_uiState.value.isLoadingPairings || _uiState.value.isImporting) return
        _uiState.update { it.copy(error = null, status = null, isScanning = true) }
    }

    fun onScreenInactive() {
        _uiState.update { it.copy(isScanning = false) }
    }

    fun onDeviceNameChanged(hostLabel: String, deviceName: String) {
        _uiState.update {
            it.copy(deviceNameDrafts = it.deviceNameDrafts + (hostLabel to deviceName.lowercase()))
        }
    }

    fun onSaveDeviceName(hostLabel: String) {
        val deviceName = _uiState.value.deviceNameDrafts[hostLabel]
            ?: _uiState.value.pairings.firstOrNull { it.hostLabel == hostLabel }?.deviceName.orEmpty()
        updatePairing(hostLabel) { repository.updateDeviceName(hostLabel, deviceName) }
    }

    fun onDeletePairing(hostLabel: String) {
        updatePairing(hostLabel) { repository.deletePairing(hostLabel) }
    }

    private fun updatePairing(hostLabel: String, operation: suspend () -> Unit) {
        if (hostLabel in _uiState.value.updatingPairings) return
        _uiState.update {
            it.copy(
                error = null,
                status = null,
                updatingPairings = it.updatingPairings + hostLabel,
            )
        }
        viewModelScope.launch {
            try {
                operation()
            } catch (exception: CancellationException) {
                throw exception
            } catch (exception: Exception) {
                _uiState.update { it.copy(error = exception.message ?: "Could not update the pairing.") }
            } finally {
                _uiState.update {
                    it.copy(
                        updatingPairings = it.updatingPairings - hostLabel,
                        deviceNameDrafts = it.deviceNameDrafts - hostLabel,
                    )
                }
            }
        }
    }

    fun onScanCancelled() {
        _uiState.update { it.copy(isScanning = false) }
    }

    fun onScanFailure() {
        _uiState.update {
            it.copy(
                isScanning = false,
                error = "QR scanning failed. Try again or import the config file.",
            )
        }
    }

    fun onQrScanned(text: String) {
        if (!_uiState.value.isScanning) return
        importConfig(
            readConfigText = { text },
            ioErrorMessage = "Could not store the pairing config.",
        )
    }

    fun onConfigFileSelected(uri: Uri) {
        importConfig(
            readConfigText = { withContext(Dispatchers.IO) { configReader.read(uri) } },
            ioErrorMessage = "Could not read or store the pairing config.",
            securityErrorMessage = "The selected config could not be accessed.",
        )
    }

    private fun importConfig(
        readConfigText: suspend () -> String,
        ioErrorMessage: String,
        securityErrorMessage: String? = null,
    ) {
        if (_uiState.value.isLoadingPairings || _uiState.value.isImporting) return

        _uiState.update {
            it.copy(error = null, status = null, isScanning = false, isImporting = true)
        }

        viewModelScope.launch {
            try {
                val config = repository.addConfigText(readConfigText())
                _uiState.update { it.copy(status = "Paired with ${config.hostLabel}.", error = null) }
            } catch (exception: CancellationException) {
                throw exception
            } catch (exception: Refused) {
                _uiState.update { it.copy(error = exception.message ?: "Pairing config refused.") }
            } catch (_: IOException) {
                _uiState.update { it.copy(error = ioErrorMessage) }
            } catch (exception: SecurityException) {
                _uiState.update {
                    it.copy(error = securityErrorMessage ?: exception.message ?: "Pairing config inaccessible.")
                }
            } catch (exception: Exception) {
                _uiState.update {
                    it.copy(error = exception.message ?: "Could not import the pairing config.")
                }
            } finally {
                _uiState.update { it.copy(isImporting = false) }
            }
        }
    }

    class Factory(
        private val repository: PairingRepository,
        private val configReader: PairingConfigReader,
    ) : ViewModelProvider.Factory {
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            if (!modelClass.isAssignableFrom(PairingViewModel::class.java)) {
                throw IllegalArgumentException("Unknown ViewModel class: ${modelClass.name}")
            }
            @Suppress("UNCHECKED_CAST")
            return PairingViewModel(repository, configReader) as T
        }
    }
}
