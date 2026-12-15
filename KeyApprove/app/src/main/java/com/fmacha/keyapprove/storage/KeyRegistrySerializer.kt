package com.fmacha.keyapprove.storage

import androidx.datastore.core.CorruptionException
import androidx.datastore.core.Serializer
import com.fmacha.keyapprove.storage.proto.KeyRegistryProto
import com.google.protobuf.InvalidProtocolBufferException
import java.io.InputStream
import java.io.OutputStream

internal object KeyRegistrySerializer : Serializer<KeyRegistryProto> {
    override val defaultValue: KeyRegistryProto = KeyRegistryProto.getDefaultInstance()

    override suspend fun readFrom(input: InputStream): KeyRegistryProto = try {
        KeyRegistryProto.parseFrom(input)
    } catch (exception: InvalidProtocolBufferException) {
        throw CorruptionException("Unable to read the key registry.", exception)
    }

    override suspend fun writeTo(t: KeyRegistryProto, output: OutputStream) {
        t.writeTo(output)
    }
}
