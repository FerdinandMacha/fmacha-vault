package com.fmacha.keyapprove.storage

import android.os.SystemClock
import android.util.Log
import androidx.datastore.core.DataStoreFactory
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

private const val WARM_READ_COUNT = 12
private const val READ_TIMEOUT_MS = 60_000L
private const val TAG = "SharedKeyReadTimingTest"

@RunWith(AndroidJUnit4::class)
class SharedKeyDataStoreReadTimingTest {
    @Test
    fun comparesInitialAndWarmReadsUsingPersistedRegistryData() {
        runBlocking {
            val context = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext
            val persistedFile = File(context.filesDir, "shared_key.pb")
            val measuredFile = File(context.cacheDir, "shared_key_${UUID.randomUUID()}.pb")
            if (persistedFile.isFile) {
                persistedFile.copyTo(measuredFile, overwrite = true)
            }

            val dataStoreScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
            try {
                val coldStart = SystemClock.elapsedRealtimeNanos()
                val dataStore = DataStoreFactory.create(
                    serializer = SharedKeySerializer,
                    scope = dataStoreScope,
                    produceFile = { measuredFile },
                )
                val sharedKeyStore = SharedKeyStore(dataStore)
                val firstRead = withTimeout(READ_TIMEOUT_MS) {
                    withContext(Dispatchers.Main.immediate) {
                        sharedKeyStore.sharedKey.first()
                    }
                }
                val coldReadNanos = SystemClock.elapsedRealtimeNanos() - coldStart

                val warmReadNanos = List(WARM_READ_COUNT) {
                    val warmStart = SystemClock.elapsedRealtimeNanos()
                    val sharedKey = withTimeout(READ_TIMEOUT_MS) {
                        withContext(Dispatchers.Main.immediate) {
                            sharedKeyStore.sharedKey.first()
                        }
                    }
                    assertEquals(firstRead, sharedKey)
                    SystemClock.elapsedRealtimeNanos() - warmStart
                }
                val warmMedianNanos = warmReadNanos.sorted()[WARM_READ_COUNT / 2]

                Log.i(
                    TAG,
                    "fileBytes=${measuredFile.length()}, hasSharedKey=${firstRead != null}, " +
                        "initialStoreAndReadMs=${coldReadNanos / 1_000_000.0}, " +
                        "warmReadMedianMs=${warmMedianNanos / 1_000_000.0}, " +
                        "warmSamples=$WARM_READ_COUNT",
                )
            } finally {
                dataStoreScope.cancel()
                measuredFile.delete()
            }
        }
    }
}
