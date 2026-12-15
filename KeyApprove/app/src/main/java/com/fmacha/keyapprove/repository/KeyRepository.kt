package com.fmacha.keyapprove.repository

import android.content.Context
import com.fmacha.keyapprove.storage.KeyRegistryStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

interface KeyRepository {
    val registrations: Flow<List<KeyRegistration>>
    val activeDeviceName: Flow<String?>

    suspend fun findByVaultAndSafe(vaultName: String, safeName: String): KeyRegistration?

    suspend fun findByDeviceName(deviceName: String): List<KeyRegistration>

    suspend fun addRegistration(registration: KeyRegistration)

    suspend fun deleteRegistration(vaultName: String, safeName: String)
}

class DataStoreKeyRepository internal constructor(
    private val store: KeyRegistryStore,
) : KeyRepository {
    constructor(context: Context) : this(KeyRegistryStore(context))

    override val registrations: Flow<List<KeyRegistration>> = store.registrations
    override val activeDeviceName: Flow<String?> = registrations.map { it.lastOrNull()?.deviceName }

    override suspend fun findByVaultAndSafe(vaultName: String, safeName: String): KeyRegistration? =
        store.findByVaultAndSafe(vaultName, safeName)

    override suspend fun findByDeviceName(deviceName: String): List<KeyRegistration> =
        store.findByDeviceName(deviceName)

    override suspend fun addRegistration(registration: KeyRegistration) {
        store.add(registration)
    }

    override suspend fun deleteRegistration(vaultName: String, safeName: String) {
        store.delete(vaultName, safeName)
    }
}
