package com.fmacha.keyapprove.storage

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.dataStore
import com.fmacha.keyapprove.keys.SecurityLevel
import com.fmacha.keyapprove.repository.SharedKey
import com.fmacha.keyapprove.storage.proto.KeySecurityLevelProto
import com.fmacha.keyapprove.storage.proto.SharedKeyProto
import com.fmacha.keyapprove.storage.proto.SharedKeyRegistryProto
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.sharedKeyDataStore by dataStore(
    fileName = "shared_key.pb",
    serializer = SharedKeySerializer,
)

class SharedKeyStore internal constructor(
    private val dataStore: DataStore<SharedKeyRegistryProto>,
) {
    constructor(context: Context) : this(context.applicationContext.sharedKeyDataStore)

    val sharedKey: Flow<SharedKey?> = dataStore.data.map { registry ->
        if (registry.hasSharedKey()) registry.sharedKey.toDomain() else null
    }

    suspend fun save(sharedKey: SharedKey) {
        dataStore.updateData { registry ->
            registry.toBuilder()
                .setSharedKey(sharedKey.toProto())
                .build()
        }
    }

    suspend fun clear() {
        dataStore.updateData { registry ->
            registry.toBuilder()
                .clearSharedKey()
                .build()
        }
    }
}

private fun SharedKeyProto.toDomain() = SharedKey(
    publicKey = publicKey,
    securityLevel = securityLevel.toDomain(),
    deviceName = deviceName,
)

private fun SharedKey.toProto() = SharedKeyProto.newBuilder()
    .setPublicKey(publicKey)
    .setSecurityLevel(securityLevel.toProto())
    .setDeviceName(deviceName)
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
