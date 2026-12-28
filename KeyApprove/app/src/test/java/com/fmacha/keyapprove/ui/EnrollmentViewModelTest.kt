package com.fmacha.keyapprove.ui

import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import com.fmacha.keyapprove.keys.EnrollmentPrompt
import com.fmacha.keyapprove.keys.PinGatedKeyVault
import com.fmacha.keyapprove.keys.SecurityLevel
import com.fmacha.keyapprove.repository.EnrollmentRepository
import com.fmacha.keyapprove.repository.EnrollmentRequest
import com.fmacha.keyapprove.repository.SharedKey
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
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TestWatcher
import org.junit.runner.Description

@OptIn(ExperimentalCoroutinesApi::class)
class EnrollmentViewModelTest {
    private val prompt = object : EnrollmentPrompt {
        override suspend fun enroll(
            vault: PinGatedKeyVault,
            secret: ByteArray,
            publicKey: String,
            acceptSoftwareFallback: Boolean,
        ): SecurityLevel = error("The fake repository must not invoke the prompt.")
    }

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    @Test
    fun enrollsOneSharedKeyAndPassesThePrompt() = runTest(mainDispatcherRule.dispatcher) {
        val repository = FakeEnrollmentRepository().apply { enrollGate = CompletableDeferred() }
        val viewModelStore = ViewModelStore()
        val viewModel = viewModelStore.viewModel(repository)

        try {
            viewModel.uiState.first { !it.isLoadingSharedKey && !it.isProbingSecurityLevel }
            assertFalse(viewModel.uiState.value.canEnroll)
            viewModel.onDeviceNameChanged("pixel-9-pro")
            assertTrue(viewModel.uiState.value.canEnroll)
            viewModel.onEnrollSharedKey(prompt)
            assertEquals(EnrollmentRequest(deviceName = "pixel-9-pro"), repository.enrollRequests.receive())
            assertSame(prompt, repository.lastPrompt)
            assertTrue(viewModel.uiState.value.isEnrolling)

            repository.enrollGate.complete(Unit)
            val state = viewModel.uiState.first { it.sharedKey != null }
            assertEquals(repository.sharedKey.value, state.sharedKey)
            assertFalse(state.canEnroll)
        } finally {
            viewModelStore.clear()
        }
    }

    @Test
    fun softwareBackedEnrollmentWaitsForConsent() = runTest(mainDispatcherRule.dispatcher) {
        val repository = FakeEnrollmentRepository().apply {
            securityLevel = SecurityLevel.SOFTWARE
            enrollGate = CompletableDeferred()
        }
        val viewModelStore = ViewModelStore()
        val viewModel = viewModelStore.viewModel(repository)

        try {
            viewModel.uiState.first { !it.isLoadingSharedKey && !it.isProbingSecurityLevel }
            viewModel.onDeviceNameChanged("pixel-9-pro")
            viewModel.onEnrollSharedKey(prompt)
            viewModel.uiState.first { it.showSoftwareFallbackDialog }
            assertTrue(repository.enrollRequests.tryReceive().isFailure)

            viewModel.onSoftwareFallbackConfirmed(prompt)
            assertTrue(repository.enrollRequests.receive().acceptSoftwareFallback)
            assertEquals(1, repository.probeCalls)

            repository.enrollGate.complete(Unit)
            viewModel.uiState.first { it.sharedKey != null }
        } finally {
            viewModelStore.clear()
        }
    }

    @Test
    fun dismissingFallbackLeavesSharedKeyUnenrolled() = runTest(mainDispatcherRule.dispatcher) {
        val repository = FakeEnrollmentRepository().apply { securityLevel = SecurityLevel.SOFTWARE }
        val viewModelStore = ViewModelStore()
        val viewModel = viewModelStore.viewModel(repository)

        try {
            viewModel.uiState.first { !it.isLoadingSharedKey && !it.isProbingSecurityLevel }
            viewModel.onDeviceNameChanged("pixel-9-pro")
            viewModel.onEnrollSharedKey(prompt)
            viewModel.uiState.first { it.showSoftwareFallbackDialog }
            viewModel.onSoftwareFallbackDismissed()

            assertFalse(viewModel.uiState.value.showSoftwareFallbackDialog)
            assertEquals(null, repository.sharedKey.value)
            assertTrue(repository.enrollRequests.tryReceive().isFailure)
        } finally {
            viewModelStore.clear()
        }
    }

    @Test
    fun deleteRemovesTheSingleSharedKey() = runTest(mainDispatcherRule.dispatcher) {
        val repository = FakeEnrollmentRepository().apply {
            sharedKey.value = SharedKey("public-key", SecurityLevel.TRUSTED_ENVIRONMENT)
            deleteGate = CompletableDeferred()
        }
        val viewModelStore = ViewModelStore()
        val viewModel = viewModelStore.viewModel(repository)

        try {
            viewModel.uiState.first { it.sharedKey != null }
            viewModel.onDeleteSharedKey()
            viewModel.uiState.first { it.isDeleting }
            repository.deleteGate.complete(Unit)
            val state = viewModel.uiState.first { !it.isDeleting }
            assertEquals(null, state.error)
            assertEquals(null, state.sharedKey)
        } finally {
            viewModelStore.clear()
        }
    }

    @Test
    fun sanitizesAndValidatesDeviceName() = runTest(mainDispatcherRule.dispatcher) {
        val repository = FakeEnrollmentRepository()
        val viewModelStore = ViewModelStore()
        val viewModel = viewModelStore.viewModel(repository)

        try {
            viewModel.uiState.first { !it.isLoadingSharedKey && !it.isProbingSecurityLevel }
            viewModel.onDeviceNameChanged("Pixel_9 Pro!")
            assertEquals("pixel9pro", viewModel.uiState.value.deviceName)
            assertTrue(viewModel.uiState.value.isDeviceNameValid)
            assertTrue(viewModel.uiState.value.canEnroll)

            viewModel.onDeviceNameChanged("-invalid")
            assertEquals("-invalid", viewModel.uiState.value.deviceName)
            assertFalse(viewModel.uiState.value.isDeviceNameValid)
            assertFalse(viewModel.uiState.value.canEnroll)
            assertTrue(viewModel.uiState.value.deviceNameError != null)
        } finally {
            viewModelStore.clear()
        }
    }

    @Test
    fun derivesAndPreFillsDefaultDeviceNameFromModel() = runTest(mainDispatcherRule.dispatcher) {
        assertEquals("sdk-gphone64-x86-64", defaultDeviceNameFromModel("sdk_gphone64 x86_64"))
        assertEquals("android-device", defaultDeviceNameFromModel("!!!"))

        val repository = FakeEnrollmentRepository()
        val viewModelStore = ViewModelStore()
        val viewModel = ViewModelProvider(
            viewModelStore,
            EnrollmentViewModel.Factory(repository, defaultDeviceNameFromModel("Pixel 8 Pro")),
        )[EnrollmentViewModel::class.java]

        try {
            val state = viewModel.uiState.first { !it.isLoadingSharedKey && !it.isProbingSecurityLevel }
            assertEquals("pixel-8-pro", state.deviceName)
            assertTrue(state.canEnroll)
        } finally {
            viewModelStore.clear()
        }
    }

    private fun ViewModelStore.viewModel(repository: EnrollmentRepository): EnrollmentViewModel =
        ViewModelProvider(this, EnrollmentViewModel.Factory(repository))[EnrollmentViewModel::class.java]

    private class FakeEnrollmentRepository : EnrollmentRepository {
        override val sharedKey = MutableStateFlow<SharedKey?>(null)
        var securityLevel = SecurityLevel.TRUSTED_ENVIRONMENT
        var enrollGate = CompletableDeferred<Unit>().apply { complete(Unit) }
        var deleteGate = CompletableDeferred<Unit>().apply { complete(Unit) }
        var enrollFailure: Exception? = null
        var lastPrompt: EnrollmentPrompt? = null
        var probeCalls = 0
        val enrollRequests = Channel<EnrollmentRequest>(Channel.UNLIMITED)

        override fun probeSecurityLevel(): SecurityLevel {
            probeCalls++
            return securityLevel
        }

        override suspend fun enrollSharedKey(
            request: EnrollmentRequest,
            prompt: EnrollmentPrompt,
        ): SharedKey {
            lastPrompt = prompt
            enrollRequests.send(request)
            enrollGate.await()
            enrollFailure?.let { throw it }
            return SharedKey("public-key", securityLevel, request.deviceName).also { sharedKey.value = it }
        }

        override suspend fun deleteSharedKey() {
            deleteGate.await()
            sharedKey.value = null
        }
    }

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
}
