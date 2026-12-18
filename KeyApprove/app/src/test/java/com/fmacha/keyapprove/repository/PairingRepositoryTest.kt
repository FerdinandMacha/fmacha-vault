package com.fmacha.keyapprove.repository

import androidx.datastore.core.DataStoreFactory
import com.fmacha.keyapprove.core.Refused
import com.fmacha.keyapprove.pairing.PairingConfig
import com.fmacha.keyapprove.storage.PairingRegistrySerializer
import com.fmacha.keyapprove.storage.PairingRegistryStore
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class PairingRepositoryTest {
    @get:Rule
    val temporaryFolder = TemporaryFolder()

    @Test
    fun addsAndPersistsPairingsInTheRegistry() = runBlocking {
        val file = temporaryFolder.newFile("pairing-registry.pb")
        val config = config("main", "topic-1234")

        withRepository(file) { repository ->
            assertEquals(config, repository.addConfigText(config.toUnlockConf()))
            assertEquals(listOf(config), repository.pairings.first())
            assertFalse(config.toString().contains(config.topic))
        }
        withRepository(file) { repository ->
            assertEquals(listOf(config), repository.pairings.first())
        }
    }

    @Test
    fun rejectsDuplicateLabelsAndTopicsWithoutChangingTheRegistry() = runBlocking {
        withRepository(temporaryFolder.newFile("pairing-registry.pb")) { repository ->
            val first = config("main", "topic-1234")
            repository.addConfigText(first.toUnlockConf())

            expectRefused {
                repository.addConfigText(config("main", "topic-5678").toUnlockConf())
            }
            val duplicateTopicError = expectRefused {
                repository.addConfigText(config("other", "topic-1234").toUnlockConf())
            }

            assertFalse(duplicateTopicError.message.orEmpty().contains(first.topic))
            assertEquals(listOf(first), repository.pairings.first())
        }
    }

    @Test
    fun deviceNamesBelongToPairingsAndCanBeReusedAcrossVaults() = runBlocking {
        withRepository(temporaryFolder.newFile("pairing-registry.pb")) { repository ->
            val first = repository.addConfigText(config("main", "topic-1234").toUnlockConf())
            val second = repository.addConfigText(config("backup", "topic-5678").toUnlockConf())

            repository.updateDeviceName(first.hostLabel, "phone-one")
            repository.updateDeviceName(second.hostLabel, "phone-one")

            assertEquals(
                listOf(first.copy(deviceName = "phone-one"), second.copy(deviceName = "phone-one")),
                repository.pairings.first(),
            )
        }
    }

    @Test
    fun deletingPairingDoesNotDeleteOtherPairings() = runBlocking {
        withRepository(temporaryFolder.newFile("pairing-registry.pb")) { repository ->
            val first = repository.addConfigText(config("main", "topic-1234").toUnlockConf())
            val second = repository.addConfigText(config("backup", "topic-5678").toUnlockConf())

            repository.deletePairing(first.hostLabel)

            assertEquals(listOf(second), repository.pairings.first())
        }
    }

    private suspend fun withRepository(file: File, block: suspend (PairingRepository) -> Unit) {
        val dataStoreScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val dataStore = DataStoreFactory.create(
                serializer = PairingRegistrySerializer,
                scope = dataStoreScope,
                produceFile = { file },
            )
            block(DefaultPairingRepository(PairingRegistryStore(dataStore)))
        } finally {
            dataStoreScope.cancel()
        }
    }

    private suspend fun expectRefused(operation: suspend () -> Unit): Refused = try {
        operation()
        throw AssertionError("Expected pairing config to be refused.")
    } catch (exception: Refused) {
        exception
    }

    private fun config(label: String, topic: String) = PairingConfig(
        ntfy = "https://ntfy.example",
        topic = topic,
        hostLabel = label,
    )

    private fun PairingConfig.toUnlockConf(): String =
        "NTFY=$ntfy\nTOPIC=$topic\nHOST_LABEL=$hostLabel\n"
}
