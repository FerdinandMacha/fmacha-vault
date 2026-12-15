package com.fmacha.keyapprove.repository

import androidx.datastore.core.DataStoreFactory
import com.fmacha.keyapprove.keys.SecurityLevel
import com.fmacha.keyapprove.storage.KeyRegistrySerializer
import com.fmacha.keyapprove.storage.KeyRegistryStore
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class KeyRepositoryTest {
    @get:Rule
    val temporaryFolder = TemporaryFolder()

    @Test
    fun registrationIsFindableByVaultSafeAndDeviceName() = runBlocking {
        withRepository { repository ->
            val primary = registration("vault-a", "safe-a", "phone-a", "age-public-key-a")
            val secondary = registration("vault-b", "safe-b", "phone-b", "age-public-key-b")

            repository.addRegistration(primary)
            repository.addRegistration(secondary)

            val byStorageIdentity = repository.findByVaultAndSafe("vault-a", "safe-a")
            val byApprovalIdentity = repository.findByDeviceName("phone-a")

            assertEquals(primary, byStorageIdentity)
            assertEquals(listOf(primary), byApprovalIdentity)
            assertEquals(primary.keyAlias, byApprovalIdentity.single().keyAlias)
            assertNotEquals(primary.keyAlias, secondary.keyAlias)
            assertEquals(listOf(primary, secondary), repository.registrations.first())
        }
    }

    @Test
    fun rejectsDuplicateVaultSafePairsWithoutReplacingRecords() = runBlocking {
        withRepository { repository ->
            val primary = registration("vault-a", "safe-a", "phone-a", "age-public-key-a")
            repository.addRegistration(primary)

            assertDuplicate(RegistrationConflict.VAULT_AND_SAFE) {
                repository.addRegistration(registration("vault-a", "safe-a", "phone-b", "other-key"))
            }
            assertEquals(listOf(primary), repository.registrations.first())
        }
    }

    @Test
    fun sameDeviceNameCanIdentifyRegistrationsForDifferentSafes() = runBlocking {
        withRepository { repository ->
            val primary = registration("vault-a", "safe-a", "phone-a", "age-public-key-a")
            val secondary = registration("vault-a", "safe-b", "phone-a", "age-public-key-b")

            repository.addRegistration(primary)
            repository.addRegistration(secondary)

            assertEquals(listOf(primary, secondary), repository.findByDeviceName("phone-a"))
            assertEquals(primary, repository.findByVaultAndSafe("vault-a", "safe-a"))
            assertEquals(secondary, repository.findByVaultAndSafe("vault-a", "safe-b"))
        }
    }

    @Test
    fun deletingOneRegistrationLeavesOthersAndUpdatesActiveDeviceName() = runBlocking {
        withRepository { repository ->
            val primary = registration("vault-a", "safe-a", "phone-a", "age-public-key-a")
            val secondary = registration("vault-b", "safe-b", "phone-b", "age-public-key-b")
            repository.addRegistration(primary)
            repository.addRegistration(secondary)

            repository.deleteRegistration("vault-b", "safe-b")

            assertNull(repository.findByVaultAndSafe("vault-b", "safe-b"))
            assertEquals(listOf(primary), repository.findByDeviceName("phone-a"))
            assertEquals("phone-a", repository.activeDeviceName.first())
        }
    }

    private suspend fun withRepository(block: suspend (KeyRepository) -> Unit) {
        val dataStoreScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val file = temporaryFolder.newFile("key-registry.pb")
            val dataStore = DataStoreFactory.create(
                serializer = KeyRegistrySerializer,
                scope = dataStoreScope,
                produceFile = { file },
            )
            block(DataStoreKeyRepository(KeyRegistryStore(dataStore)))
        } finally {
            dataStoreScope.cancel()
        }
    }

    private suspend fun assertDuplicate(
        expectedConflict: RegistrationConflict,
        operation: suspend () -> Unit,
    ) {
        try {
            operation()
            throw AssertionError("Expected duplicate registration to be rejected.")
        } catch (exception: DuplicateRegistrationException) {
            assertEquals(expectedConflict, exception.conflict)
        }
    }

    private fun registration(
        vault: String,
        safe: String,
        deviceName: String,
        publicKey: String,
    ) = KeyRegistration(
        vaultName = vault,
        safeName = safe,
        deviceName = deviceName,
        publicKey = publicKey,
        securityLevel = SecurityLevel.TRUSTED_ENVIRONMENT,
    )
}
