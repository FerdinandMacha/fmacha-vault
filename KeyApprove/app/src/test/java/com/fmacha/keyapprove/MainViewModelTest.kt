package com.fmacha.keyapprove

import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import com.fmacha.keyapprove.keys.KeyVaultException
import com.fmacha.keyapprove.keys.PinGatedKeyVault
import com.fmacha.keyapprove.keys.SecurityLevel
import com.fmacha.keyapprove.repository.EnrollmentRepository
import com.fmacha.keyapprove.repository.EnrollmentRequest
import com.fmacha.keyapprove.repository.KeyRegistration
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestDispatcher
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TestWatcher
import org.junit.runner.Description

@OptIn(ExperimentalCoroutinesApi::class)
class MainViewModelTest {
    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    @Test
    fun observesAndValidatesActiveDeviceName() = runTest(mainDispatcherRule.dispatcher) {
        val repository = FakeEnrollmentRepository()
        val viewModelStore = ViewModelStore()
        val viewModel = viewModelStore.viewModel(repository) {
            throw IllegalStateException("Test vault initialization failure")
        }

        try {
            repository.activeDeviceName.value = "phone-one"
            assertEquals("phone-one", viewModel.uiState.first { it.activeDeviceName != null }.activeDeviceName)

            repository.activeDeviceName.value = "Invalid Name"
            val state = viewModel.uiState.first { it.activeDeviceName == null }
            assertNull(state.activeDeviceError)
        } finally {
            viewModelStore.clear()
        }
    }

    @Test
    fun createsKeyVaultOffMainAndPublishesInitializationFailure() = runTest(mainDispatcherRule.dispatcher) {
        val repository = FakeEnrollmentRepository()
        var creationThread: String? = null
        val viewModelStore = ViewModelStore()
        val viewModel = viewModelStore.viewModel(repository) {
            creationThread = Thread.currentThread().name
            throw IllegalStateException("Keystore unavailable")
        }

        try {
            val status = viewModel.uiState.first { it.keyStoreStatus !is KeyStoreStatus.Checking }
            assertEquals(KeyStoreStatus.Unavailable("Keystore unavailable"), status.keyStoreStatus)
            assertTrue(creationThread != Thread.currentThread().name)
            assertNull(viewModel.keyVault.value)
        } finally {
            viewModelStore.clear()
        }
    }

    @Test
    fun reportsMissingScreenLockSeparatelyFromOtherKeyStoreFailures() = runTest(mainDispatcherRule.dispatcher) {
        val repository = FakeEnrollmentRepository()
        val screenLockStore = ViewModelStore()
        val screenLockViewModel = screenLockStore.viewModel(repository) {
            throw KeyVaultException.NoScreenLock()
        }
        try {
            assertEquals(
                KeyStoreStatus.ScreenLockRequired,
                screenLockViewModel.uiState.first { it.keyStoreStatus != KeyStoreStatus.Checking }.keyStoreStatus,
            )
        } finally {
            screenLockStore.clear()
        }

        val unavailableStore = ViewModelStore()
        val unavailableViewModel = unavailableStore.viewModel(repository) {
            throw IllegalStateException("Keystore unavailable")
        }
        try {
            assertEquals(
                KeyStoreStatus.Unavailable("Keystore unavailable"),
                unavailableViewModel.uiState.first { it.keyStoreStatus !is KeyStoreStatus.Checking }.keyStoreStatus,
            )
        } finally {
            unavailableStore.clear()
        }
    }

    private fun ViewModelStore.viewModel(
        repository: EnrollmentRepository,
        createVault: () -> PinGatedKeyVault,
    ): MainViewModel =
        ViewModelProvider(this, MainViewModel.Factory(repository, createVault))[MainViewModel::class.java]

    private class FakeEnrollmentRepository : EnrollmentRepository {
        override val registrations = MutableStateFlow<List<KeyRegistration>>(emptyList())
        override val activeDeviceName = MutableStateFlow<String?>(null)

        override fun probeSecurityLevel(vaultName: String, safeName: String): SecurityLevel =
            error("Not used by MainViewModel.")

        override suspend fun addRegistration(
            request: EnrollmentRequest,
            prompt: com.fmacha.keyapprove.keys.EnrollmentPrompt,
        ): KeyRegistration = error("Not used by MainViewModel.")

        override suspend fun deleteRegistration(vaultName: String, safeName: String) {
            error("Not used by MainViewModel.")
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
