package com.fmacha.keyapprove.storage

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.dataStore
import com.fmacha.keyapprove.keys.SecurityLevel
import com.fmacha.keyapprove.repository.DuplicateRegistrationException
import com.fmacha.keyapprove.repository.KeyRegistration
import com.fmacha.keyapprove.repository.RegistrationConflict
import com.fmacha.keyapprove.storage.proto.KeyRegistrationProto
import com.fmacha.keyapprove.storage.proto.KeyRegistryProto
import com.fmacha.keyapprove.storage.proto.KeySecurityLevelProto
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val Context.keyRegistryDataStore by dataStore(
    fileName = "key_registry.pb",
    serializer = KeyRegistrySerializer,
)

class KeyRegistryStore internal constructor(
    private val dataStore: DataStore<KeyRegistryProto>,
) {
    constructor(context: Context) : this(context.applicationContext.keyRegistryDataStore)

    val registrations: Flow<List<KeyRegistration>> = dataStore.data.map { registry ->
        registry.registrationsList.map(KeyRegistrationProto::toDomain)
    }

    suspend fun findByVaultAndSafe(vaultName: String, safeName: String): KeyRegistration? =
        dataStore.data.first().registrationsList
            .firstOrNull { it.vaultName == vaultName && it.safeName == safeName }
            ?.toDomain()

    suspend fun findByDeviceName(deviceName: String): KeyRegistration? =
        dataStore.data.first().registrationsList
            .firstOrNull { it.deviceName == deviceName }
            ?.toDomain()

    suspend fun add(registration: KeyRegistration) {
        dataStore.updateData { registry ->
            when {
                registry.registrationsList.any {
                    it.vaultName == registration.vaultName && it.safeName == registration.safeName
                } -> throw DuplicateRegistrationException(RegistrationConflict.VAULT_AND_SAFE)
                registry.registrationsList.any { it.deviceName == registration.deviceName } ->
                    throw DuplicateRegistrationException(RegistrationConflict.DEVICE_NAME)
                else -> registry.toBuilder()
                    .addRegistrations(registration.toProto())
                    .build()
            }
        }
    }

    suspend fun delete(vaultName: String, safeName: String) {
        dataStore.updateData { registry ->
            val remaining = registry.registrationsList.filterNot {
                it.vaultName == vaultName && it.safeName == safeName
            }
            if (remaining.size == registry.registrationsCount) {
                registry
            } else {
                registry.toBuilder()
                    .clearRegistrations()
                    .addAllRegistrations(remaining)
                    .build()
            }
        }
    }
}

private fun KeyRegistrationProto.toDomain(): KeyRegistration = KeyRegistration(
    vaultName = vaultName,
    safeName = safeName,
    deviceName = deviceName,
    publicKey = publicKey,
    securityLevel = securityLevel.toDomain(),
)

private fun KeyRegistration.toProto(): KeyRegistrationProto = KeyRegistrationProto.newBuilder()
    .setVaultName(vaultName)
    .setSafeName(safeName)
    .setDeviceName(deviceName)
    .setPublicKey(publicKey)
    .setSecurityLevel(securityLevel.toProto())
    .build()

private fun SecurityLevel.toProto(): KeySecurityLevelProto = when (this) {
    SecurityLevel.SOFTWARE -> KeySecurityLevelProto.KEY_SECURITY_LEVEL_SOFTWARE
    SecurityLevel.TRUSTED_ENVIRONMENT -> KeySecurityLevelProto.KEY_SECURITY_LEVEL_TRUSTED_ENVIRONMENT
    SecurityLevel.STRONGBOX -> KeySecurityLevelProto.KEY_SECURITY_LEVEL_STRONGBOX
}

private fun KeySecurityLevelProto.toDomain(): SecurityLevel = when (this) {
    KeySecurityLevelProto.KEY_SECURITY_LEVEL_SOFTWARE -> SecurityLevel.SOFTWARE
    KeySecurityLevelProto.KEY_SECURITY_LEVEL_TRUSTED_ENVIRONMENT -> SecurityLevel.TRUSTED_ENVIRONMENT
    KeySecurityLevelProto.KEY_SECURITY_LEVEL_STRONGBOX -> SecurityLevel.STRONGBOX
    else -> throw IllegalStateException("The stored key has no recognized security level.")
}
