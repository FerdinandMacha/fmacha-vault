package com.fmacha.keyapprove.ui

import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import com.fmacha.keyapprove.core.Refused
import com.fmacha.keyapprove.pairing.PairingConfig
import com.fmacha.keyapprove.pairing.PairingConfigReader
import com.fmacha.keyapprove.repository.PairingRepository
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestDispatcher
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TestWatcher
import org.junit.runner.Description

@OptIn(ExperimentalCoroutinesApi::class)
class PairingViewModelTest {
    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    @Test
    fun exposesSavedPairingsFromRepositoryFlow() = runTest(mainDispatcherRule.dispatcher) {
        val repository = FakePairingRepository()
        val saved = pairingConfig()
        repository.pairings.value = listOf(saved)
        val viewModelStore = ViewModelStore()
        val viewModel = viewModelStore.viewModel(repository)

        try {
            val state = viewModel.uiState.first { !it.isLoadingPairings }
            assertEquals(listOf(saved), state.pairings)
            assertFalse(state.isScanning)
        } finally {
            viewModelStore.clear()
        }
    }

    @Test
    fun savesDeviceNameOnItsPairing() = runTest(mainDispatcherRule.dispatcher) {
        val saved = pairingConfig()
        val repository = FakePairingRepository().apply { pairings.value = listOf(saved) }
        val viewModelStore = ViewModelStore()
        val viewModel = viewModelStore.viewModel(repository)

        try {
            viewModel.uiState.first { !it.isLoadingPairings }
            viewModel.onUseEnrolledDeviceName(saved.hostLabel, "phone-one")

            val state = viewModel.uiState.first { it.pairings.single().deviceName == "phone-one" }
            assertEquals("phone-one", state.pairings.single().deviceName)
        } finally {
            viewModelStore.clear()
        }
    }

    @Test
    fun scannedConfigIsSavedAndPublishesSuccessStatus() = runTest(mainDispatcherRule.dispatcher) {
        val repository = FakePairingRepository()
        val viewModelStore = ViewModelStore()
        val viewModel = viewModelStore.viewModel(repository)

        try {
            viewModel.uiState.first { !it.isLoadingPairings }
            viewModel.onScanRequested()
            assertTrue(viewModel.uiState.value.isScanning)

            viewModel.onQrScanned("pairing config text")
            assertEquals("pairing config text", repository.addedConfigs.receive())

            val state = viewModel.uiState.first { it.status != null && !it.isImporting }
            assertEquals("Paired with relay.", state.status)
            assertFalse(state.isScanning)
            assertEquals(null, state.error)
        } finally {
            viewModelStore.clear()
        }
    }

    @Test
    fun refusedQrConfigStopsScanningAndDisplaysRepositoryReason() = runTest(mainDispatcherRule.dispatcher) {
        val repository = FakePairingRepository().apply {
            addFailure = Refused("invalid pairing data")
        }
        val viewModelStore = ViewModelStore()
        val viewModel = viewModelStore.viewModel(repository)

        try {
            viewModel.uiState.first { !it.isLoadingPairings }
            viewModel.onScanRequested()
            viewModel.onQrScanned("invalid config")
            repository.addedConfigs.receive()

            val state = viewModel.uiState.first { it.error != null }
            assertEquals("invalid pairing data", state.error)
            assertFalse(state.isScanning)
            assertFalse(state.isImporting)
        } finally {
            viewModelStore.clear()
        }
    }

    @Test
    fun inactiveScreenStopsScanning() = runTest(mainDispatcherRule.dispatcher) {
        val repository = FakePairingRepository()
        val viewModelStore = ViewModelStore()
        val viewModel = viewModelStore.viewModel(repository)

        try {
            viewModel.uiState.first { !it.isLoadingPairings }
            viewModel.onScanRequested()
            assertTrue(viewModel.uiState.value.isScanning)

            viewModel.onScreenInactive()

            assertFalse(viewModel.uiState.value.isScanning)
        } finally {
            viewModelStore.clear()
        }
    }

    @Test
    fun ignoresAdditionalScanResultsWhileImportIsInProgress() = runTest(mainDispatcherRule.dispatcher) {
        val repository = FakePairingRepository().apply {
            addGate = CompletableDeferred()
        }
        val viewModelStore = ViewModelStore()
        val viewModel = viewModelStore.viewModel(repository)

        try {
            viewModel.uiState.first { !it.isLoadingPairings }
            viewModel.onScanRequested()
            viewModel.onQrScanned("first config")
            assertEquals("first config", repository.addedConfigs.receive())
            assertTrue(viewModel.uiState.value.isImporting)

            viewModel.onQrScanned("duplicate config")
            assertTrue(repository.addedConfigs.tryReceive().isFailure)

            repository.addGate.complete(Unit)
            viewModel.uiState.first { !it.isImporting && it.status != null }
        } finally {
            viewModelStore.clear()
        }
    }

    private fun ViewModelStore.viewModel(repository: PairingRepository): PairingViewModel =
        ViewModelProvider(this, PairingViewModel.Factory(repository, PairingConfigReader { error("Not used") }))[
            PairingViewModel::class.java
        ]

    private fun pairingConfig() = PairingConfig(
        ntfy = "https://ntfy.example",
        topic = "topic-123456",
        hostLabel = "relay",
    )

    class MainDispatcherRule(
        val dispatcher: TestDispatcher = StandardTestDispatcher(),
    ) : TestWatcher() {
        override fun starting(description: Description) {
            Dispatchers.setMain(dispatcher)
        }

        override fun finished(description: Description) {
            Dispatchers.resetMain()
        }
    }

    private class FakePairingRepository : PairingRepository {
        override val pairings = MutableStateFlow<List<PairingConfig>>(emptyList())
        val addedConfigs = Channel<String>(Channel.UNLIMITED)
        var addGate = CompletableDeferred<Unit>().apply { complete(Unit) }
        var addFailure: Exception? = null

        override suspend fun addConfigText(text: String, deviceName: String?): PairingConfig {
            addedConfigs.send(text)
            addGate.await()
            addFailure?.let { throw it }
            return PairingConfig(
                ntfy = "https://ntfy.example",
                topic = "topic-123456",
                hostLabel = "relay",
                deviceName = deviceName,
            )
        }

        override suspend fun updateDeviceName(hostLabel: String, deviceName: String) {
            pairings.value = pairings.value.map { pairing ->
                if (pairing.hostLabel == hostLabel) pairing.copy(deviceName = deviceName) else pairing
            }
        }

        override suspend fun deletePairing(hostLabel: String) {
            pairings.value = pairings.value.filterNot { it.hostLabel == hostLabel }
        }
    }
}
