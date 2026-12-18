package com.fmacha.keyapprove.repository

import android.content.Context
import com.fmacha.keyapprove.pairing.PairingConfig
import com.fmacha.keyapprove.pairing.PairingParser
import com.fmacha.keyapprove.storage.PairingRegistryStore
import kotlinx.coroutines.flow.Flow

interface PairingRepository {
    val pairings: Flow<List<PairingConfig>>

    suspend fun addConfigText(text: String): PairingConfig

    suspend fun updateDeviceName(hostLabel: String, deviceName: String)

    suspend fun deletePairing(hostLabel: String)
}

class DefaultPairingRepository internal constructor(
    private val store: PairingRegistryStore,
) : PairingRepository {
    constructor(context: Context) : this(PairingRegistryStore(context))

    override val pairings: Flow<List<PairingConfig>> = store.pairings

    override suspend fun addConfigText(text: String): PairingConfig {
        val config = PairingParser.parse(text)
        store.add(config)
        return config
    }

    override suspend fun updateDeviceName(hostLabel: String, deviceName: String) {
        store.updateDeviceName(hostLabel, deviceName)
    }

    override suspend fun deletePairing(hostLabel: String) {
        store.delete(hostLabel)
    }
}
