package com.fmacha.keyapprove.storage

import androidx.datastore.core.CorruptionException
import androidx.datastore.core.Serializer
import com.fmacha.keyapprove.storage.proto.PairingRegistryProto
import com.google.protobuf.InvalidProtocolBufferException
import java.io.InputStream
import java.io.OutputStream

internal object PairingRegistrySerializer : Serializer<PairingRegistryProto> {
    override val defaultValue: PairingRegistryProto = PairingRegistryProto.getDefaultInstance()

    override suspend fun readFrom(input: InputStream): PairingRegistryProto = try {
        PairingRegistryProto.parseFrom(input)
    } catch (exception: InvalidProtocolBufferException) {
        throw CorruptionException("Unable to read the pairing registry.", exception)
    }

    override suspend fun writeTo(t: PairingRegistryProto, output: OutputStream) {
        t.writeTo(output)
    }
}
