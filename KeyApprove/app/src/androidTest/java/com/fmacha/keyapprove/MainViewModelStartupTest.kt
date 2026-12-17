package com.fmacha.keyapprove

import android.os.SystemClock
import android.util.Log
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.fmacha.keyapprove.keys.PinGatedKeyVault
import com.fmacha.keyapprove.repository.DefaultEnrollmentRepository
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

private const val STARTUP_TIMEOUT_MS = 60_000L
private const val TAG = "MainViewModelStartupTest"

@RunWith(AndroidJUnit4::class)
class MainViewModelStartupTest {
    @Test
    fun initializesWithDeviceKeystoreAndReportsElapsedTime() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val appContext = instrumentation.targetContext.applicationContext
        val repository = DefaultEnrollmentRepository(appContext)
        val owner = object : ViewModelStoreOwner {
            override val viewModelStore = ViewModelStore()
        }
        val startedAt = SystemClock.elapsedRealtimeNanos()
        val mainThreadName = AtomicReference<String>()
        val creationThreadName = AtomicReference<String>()
        lateinit var viewModel: MainViewModel

        instrumentation.runOnMainSync {
            mainThreadName.set(Thread.currentThread().name)
            viewModel = ViewModelProvider(
                owner,
                MainViewModel.Factory(repository) {
                    creationThreadName.set(Thread.currentThread().name)
                    PinGatedKeyVault(appContext)
                },
            )[MainViewModel::class.java]
        }

        try {
            val state = runBlocking {
                withTimeout(STARTUP_TIMEOUT_MS) {
                    viewModel.uiState.first { it.keyStoreStatus != KeyStoreStatus.Checking }
                }
            }
            val elapsedMs = (SystemClock.elapsedRealtimeNanos() - startedAt) / 1_000_000

            Log.i(TAG, "MainViewModel key-vault initialization took ${elapsedMs}ms; status=${state.keyStoreStatus}")
            assertNotEquals(mainThreadName.get(), creationThreadName.get())
            assertTrue(
                state.keyStoreStatus is KeyStoreStatus.Unavailable || viewModel.keyVault.value != null,
            )
        } finally {
            instrumentation.runOnMainSync { owner.viewModelStore.clear() }
        }
    }
}
