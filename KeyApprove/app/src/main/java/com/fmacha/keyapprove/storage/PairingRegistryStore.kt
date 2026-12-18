package com.fmacha.keyapprove.storage

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.dataStore
import com.fmacha.keyapprove.core.Protocol
import com.fmacha.keyapprove.core.Refused
import com.fmacha.keyapprove.pairing.PairingConfig
import com.fmacha.keyapprove.pairing.PairingParser
import com.fmacha.keyapprove.storage.proto.PairingConfigProto
import com.fmacha.keyapprove.storage.proto.PairingRegistryProto
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.pairingRegistryDataStore by dataStore(
    fileName = "pairing_registry.pb",
    serializer = PairingRegistrySerializer,
)

class PairingRegistryStore internal constructor(
    private val dataStore: DataStore<PairingRegistryProto>,
) {
    constructor(context: Context) : this(context.applicationContext.pairingRegistryDataStore)

    val pairings: Flow<List<PairingConfig>> = dataStore.data.map { registry ->
        registry.pairingsList.map(PairingConfigProto::toDomain)
    }

    suspend fun add(config: PairingConfig) {
        val validatedConfig = PairingParser.validate(config)
        dataStore.updateData { registry ->
            if (registry.pairingsList.any { it.hostLabel == validatedConfig.hostLabel }) {
                throw Refused("A server labelled '${validatedConfig.hostLabel}' is already paired")
            }
            registry.pairingsList.firstOrNull { it.topic == validatedConfig.topic }?.let { topicOwner ->
                throw Refused("This TOPIC is already paired as '${topicOwner.hostLabel}'")
            }
            registry.toBuilder()
                .addPairings(validatedConfig.toProto())
                .build()
        }
    }

    suspend fun updateDeviceName(hostLabel: String, deviceName: String) {
        val validatedDeviceName = deviceName.trim().lowercase()
        if (!Protocol.isValidName("device", validatedDeviceName)) {
            throw Refused("Device name must be 1-31 lowercase letters, digits, or hyphens")
        }
        dataStore.updateData { registry ->
            val index = registry.pairingsList.indexOfFirst { it.hostLabel == hostLabel }
            if (index < 0) throw Refused("Server '$hostLabel' is not paired")
            registry.toBuilder()
                .setPairings(index, registry.getPairings(index).toBuilder().setDeviceName(validatedDeviceName))
                .build()
        }
    }

    suspend fun delete(hostLabel: String) {
        dataStore.updateData { registry ->
            val remaining = registry.pairingsList.filterNot { it.hostLabel == hostLabel }
            if (remaining.size == registry.pairingsCount) {
                registry
            } else {
                registry.toBuilder()
                    .clearPairings()
                    .addAllPairings(remaining)
                    .build()
            }
        }
    }
}

private fun PairingConfigProto.toDomain(): PairingConfig = PairingParser.validate(
    PairingConfig(
        ntfy = ntfy,
        topic = topic,
        hostLabel = hostLabel,
        deviceName = deviceName.takeIf { it.isNotEmpty() },
    ),
)

private fun PairingConfig.toProto(): PairingConfigProto = PairingConfigProto.newBuilder()
    .setNtfy(ntfy)
    .setTopic(topic)
    .setHostLabel(hostLabel)
    .setDeviceName(deviceName.orEmpty())
    .build()
