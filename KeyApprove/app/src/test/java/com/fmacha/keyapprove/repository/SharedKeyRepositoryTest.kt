package com.fmacha.keyapprove.repository

import androidx.datastore.core.DataStoreFactory
import com.fmacha.keyapprove.keys.SecurityLevel
import com.fmacha.keyapprove.storage.SharedKeySerializer
import com.fmacha.keyapprove.storage.SharedKeyStore
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SharedKeyRepositoryTest {
    @get:Rule
    val temporaryFolder = TemporaryFolder()

    @Test
    fun persistsOneSharedKeyAndCanClearIt() = runBlocking {
        withRepository { repository ->
            val sharedKey = SharedKey(
                publicKey = "age-public-key",
                securityLevel = SecurityLevel.TRUSTED_ENVIRONMENT,
                deviceName = "pixel-9-pro",
            )

            repository.save(sharedKey)
            assertEquals(sharedKey, repository.sharedKey.first())

            repository.clear()
            assertNull(repository.sharedKey.first())
        }
    }

    private suspend fun withRepository(block: suspend (SharedKeyRepository) -> Unit) {
        val dataStoreScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val file = temporaryFolder.newFile("shared-key.pb")
            val dataStore = DataStoreFactory.create(
                serializer = SharedKeySerializer,
                scope = dataStoreScope,
                produceFile = { file },
            )
            block(DataStoreSharedKeyRepository(SharedKeyStore(dataStore)))
        } finally {
            dataStoreScope.cancel()
        }
    }
}
