package com.fmacha.keyapprove.ui

import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import com.fmacha.keyapprove.keys.EnrollmentPrompt
import com.fmacha.keyapprove.keys.PinGatedKeyVault
import com.fmacha.keyapprove.keys.SecurityLevel
import com.fmacha.keyapprove.repository.EnrollmentRepository
import com.fmacha.keyapprove.repository.EnrollmentRequest
import com.fmacha.keyapprove.repository.KeyRegistration
import java.util.concurrent.atomic.AtomicInteger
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
    fun collectsRegistrationsAndTracksNameValidation() = runTest(mainDispatcherRule.dispatcher) {
        val repository = FakeEnrollmentRepository()
        val viewModelStore = ViewModelStore()
        val viewModel = viewModelStore.viewModel(repository)

        try {
            viewModel.uiState.first { !it.isLoadingRegistrations }
            viewModel.onVaultNameChanged("Main Vault")
            viewModel.onSafeNameChanged("Production-Safe")
            viewModel.onDeviceNameChanged("Pixel-Phone")

            val registration = registration()
            repository.registrations.value = listOf(registration)

            val state = viewModel.uiState.first { it.registrations.isNotEmpty() }
            assertEquals("Main Vault", state.vaultName)
            assertEquals("production-safe", state.safeName)
            assertEquals("pixel-phone", state.deviceName)
            assertFalse(state.isSafeNameInvalid)
            assertFalse(state.isDeviceNameInvalid)
            assertTrue(state.canAddRegistration)
            assertEquals(listOf(registration), state.registrations)
        } finally {
            viewModelStore.clear()
        }
    }

    @Test
    fun successfulEnrollmentPassesRequestAndPromptThenClearsForm() = runTest(mainDispatcherRule.dispatcher) {
        val repository = FakeEnrollmentRepository().apply {
            addGate = CompletableDeferred()
        }
        val viewModelStore = ViewModelStore()
        val viewModel = viewModelStore.viewModel(repository)

        try {
            viewModel.uiState.first { !it.isLoadingRegistrations }
            fillForm(viewModel)
            viewModel.onAddRegistration(prompt)

            val request = repository.addRequests.receive()
            assertEquals(EnrollmentRequest("Main Vault", "production-safe", "pixel-phone"), request)
            assertSame(prompt, repository.lastPrompt)
            assertTrue(viewModel.uiState.value.isAddingRegistration)

            repository.addGate.complete(Unit)
            val state = viewModel.uiState.first { !it.isAddingRegistration && it.vaultName.isEmpty() }
            assertEquals("", state.safeName)
            assertEquals("", state.deviceName)
            assertEquals(null, state.error)
        } finally {
            viewModelStore.clear()
        }
    }

    @Test
    fun softwareBackedEnrollmentWaitsForConsentAndIncludesItInRequest() = runTest(mainDispatcherRule.dispatcher) {
        val repository = FakeEnrollmentRepository().apply {
            securityLevel = SecurityLevel.SOFTWARE
            addGate = CompletableDeferred()
        }
        val viewModelStore = ViewModelStore()
        val viewModel = viewModelStore.viewModel(repository)

        try {
            viewModel.uiState.first { !it.isLoadingRegistrations }
            fillForm(viewModel)
            viewModel.onAddRegistration(prompt)

            viewModel.uiState.first { it.showSoftwareFallbackDialog }
            assertTrue(repository.addRequests.tryReceive().isFailure)

            viewModel.onSoftwareFallbackConfirmed(prompt)
            val request = repository.addRequests.receive()
            assertTrue(request.acceptSoftwareFallback)
            assertEquals(1, repository.probeCalls.get())

            repository.addGate.complete(Unit)
            viewModel.uiState.first { !it.isAddingRegistration && it.vaultName.isEmpty() }
        } finally {
            viewModelStore.clear()
        }
    }

    @Test
    fun dismissingSoftwareFallbackDoesNotEnrollOrDiscardForm() = runTest(mainDispatcherRule.dispatcher) {
        val repository = FakeEnrollmentRepository().apply {
            securityLevel = SecurityLevel.SOFTWARE
        }
        val viewModelStore = ViewModelStore()
        val viewModel = viewModelStore.viewModel(repository)

        try {
            viewModel.uiState.first { !it.isLoadingRegistrations }
            fillForm(viewModel)
            viewModel.onAddRegistration(prompt)
            viewModel.uiState.first { it.showSoftwareFallbackDialog }

            viewModel.onSoftwareFallbackDismissed()

            val state = viewModel.uiState.first { !it.showSoftwareFallbackDialog && !it.isAddingRegistration }
            assertEquals("Main Vault", state.vaultName)
            assertEquals("production-safe", state.safeName)
            assertEquals("pixel-phone", state.deviceName)
            assertTrue(repository.addRequests.tryReceive().isFailure)
        } finally {
            viewModelStore.clear()
        }
    }

    @Test
    fun deleteTracksTheRegistrationUntilRepositoryCompletes() = runTest(mainDispatcherRule.dispatcher) {
        val repository = FakeEnrollmentRepository().apply {
            deleteGate = CompletableDeferred()
        }
        val registration = registration()
        repository.registrations.value = listOf(registration)
        val viewModelStore = ViewModelStore()
        val viewModel = viewModelStore.viewModel(repository)

        try {
            viewModel.uiState.first { it.registrations.isNotEmpty() }
            viewModel.onDeleteRegistration(registration)
            assertEquals(registration.vaultName to registration.safeName, repository.deleteRequests.receive())
            assertTrue(registration.keyAlias in viewModel.uiState.value.deletingRegistrationKeys)

            repository.deleteGate.complete(Unit)
            val state = viewModel.uiState.first { registration.keyAlias !in it.deletingRegistrationKeys }
            assertTrue(state.error == null)
        } finally {
            viewModelStore.clear()
        }
    }

    @Test
    fun enrollmentFailureIsExposedAndKeepsTheForm() = runTest(mainDispatcherRule.dispatcher) {
        val repository = FakeEnrollmentRepository().apply {
            addFailure = IllegalStateException("Enrollment failed")
        }
        val viewModelStore = ViewModelStore()
        val viewModel = viewModelStore.viewModel(repository)

        try {
            viewModel.uiState.first { !it.isLoadingRegistrations }
            fillForm(viewModel)
            viewModel.onAddRegistration(prompt)
            repository.addRequests.receive()

            val state = viewModel.uiState.first { it.error != null }
            assertEquals("Enrollment failed", state.error)
            assertEquals("Main Vault", state.vaultName)
            assertEquals("production-safe", state.safeName)
            assertEquals("pixel-phone", state.deviceName)
            assertFalse(state.isAddingRegistration)
        } finally {
            viewModelStore.clear()
        }
    }

    private fun fillForm(viewModel: EnrollmentViewModel) {
        viewModel.onVaultNameChanged("Main Vault")
        viewModel.onSafeNameChanged("Production-Safe")
        viewModel.onDeviceNameChanged("Pixel-Phone")
    }

    private fun registration() = KeyRegistration(
        vaultName = "Main Vault",
        safeName = "production-safe",
        deviceName = "pixel-phone",
        publicKey = "test-public-key",
        securityLevel = SecurityLevel.TRUSTED_ENVIRONMENT,
    )

    private fun ViewModelStore.viewModel(repository: EnrollmentRepository): EnrollmentViewModel =
        ViewModelProvider(this, EnrollmentViewModel.Factory(repository))[EnrollmentViewModel::class.java]

    private class FakeEnrollmentRepository : EnrollmentRepository {
        override val registrations = MutableStateFlow<List<KeyRegistration>>(emptyList())
        override val activeDeviceName = MutableStateFlow<String?>(null)
        var securityLevel = SecurityLevel.TRUSTED_ENVIRONMENT
        var addGate = CompletableDeferred<Unit>().apply { complete(Unit) }
        var deleteGate = CompletableDeferred<Unit>().apply { complete(Unit) }
        var addFailure: Exception? = null
        var lastPrompt: EnrollmentPrompt? = null
        val probeCalls = AtomicInteger()
        val addRequests = Channel<EnrollmentRequest>(Channel.UNLIMITED)
        val deleteRequests = Channel<Pair<String, String>>(Channel.UNLIMITED)

        override fun probeSecurityLevel(vaultName: String, safeName: String): SecurityLevel {
            probeCalls.incrementAndGet()
            return securityLevel
        }

        override suspend fun addRegistration(
            request: EnrollmentRequest,
            prompt: EnrollmentPrompt,
        ): KeyRegistration {
            lastPrompt = prompt
            addRequests.send(request)
            addGate.await()
            addFailure?.let { throw it }
            return KeyRegistration(
                vaultName = request.vaultName,
                safeName = request.safeName,
                deviceName = request.deviceName,
                publicKey = "test-public-key",
                securityLevel = securityLevel,
            )
        }

        override suspend fun deleteRegistration(vaultName: String, safeName: String) {
            deleteRequests.send(vaultName to safeName)
            deleteGate.await()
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
