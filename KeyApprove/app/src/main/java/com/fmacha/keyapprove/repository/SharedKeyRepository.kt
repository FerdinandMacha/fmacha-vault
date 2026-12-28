package com.fmacha.keyapprove.repository

import android.content.Context
import com.fmacha.keyapprove.storage.SharedKeyStore
import kotlinx.coroutines.flow.Flow

interface SharedKeyRepository {
    val sharedKey: Flow<SharedKey?>

    suspend fun save(sharedKey: SharedKey)

    suspend fun clear()
}

class DataStoreSharedKeyRepository internal constructor(
    private val store: SharedKeyStore,
) : SharedKeyRepository {
    constructor(context: Context) : this(SharedKeyStore(context))

    override val sharedKey: Flow<SharedKey?> = store.sharedKey

    override suspend fun save(sharedKey: SharedKey) {
        store.save(sharedKey)
    }

    override suspend fun clear() {
        store.clear()
    }
}
