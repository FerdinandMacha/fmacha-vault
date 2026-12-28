package com.fmacha.keyapprove.storage

import androidx.datastore.core.CorruptionException
import androidx.datastore.core.Serializer
import com.fmacha.keyapprove.storage.proto.SharedKeyRegistryProto
import com.google.protobuf.InvalidProtocolBufferException
import java.io.InputStream
import java.io.OutputStream

internal object SharedKeySerializer : Serializer<SharedKeyRegistryProto> {
    override val defaultValue: SharedKeyRegistryProto = SharedKeyRegistryProto.getDefaultInstance()

    override suspend fun readFrom(input: InputStream): SharedKeyRegistryProto = try {
        SharedKeyRegistryProto.parseFrom(input)
    } catch (exception: InvalidProtocolBufferException) {
        throw CorruptionException("Unable to read the shared-key registry.", exception)
    }

    override suspend fun writeTo(t: SharedKeyRegistryProto, output: OutputStream) {
        t.writeTo(output)
    }
}
