package com.fmacha.keyapprove.repository

import com.fmacha.keyapprove.keys.EnrollmentPrompt
import com.fmacha.keyapprove.keys.KeyVaultDataSource
import com.fmacha.keyapprove.keys.SecurityLevel
import kage.crypto.x25519.X25519Identity
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

interface EnrollmentRepository {
    val sharedKey: Flow<SharedKey?>

    fun probeSecurityLevel(): SecurityLevel

    suspend fun enrollSharedKey(
        request: EnrollmentRequest,
        prompt: EnrollmentPrompt,
    ): SharedKey

    suspend fun deleteSharedKey()
}

class DefaultEnrollmentRepository internal constructor(
    private val keyRepository: SharedKeyRepository,
    private val keyVaultDataSource: KeyVaultDataSource,
) : EnrollmentRepository {
    constructor(context: android.content.Context) : this(
        DataStoreSharedKeyRepository(context),
        com.fmacha.keyapprove.keys.AndroidKeyVaultDataSource(context),
    )

    private val keyMutex = Mutex()

    override val sharedKey: Flow<SharedKey?> = keyRepository.sharedKey

    override fun probeSecurityLevel(): SecurityLevel = keyVaultDataSource.probeSecurityLevel()

    override suspend fun enrollSharedKey(
        request: EnrollmentRequest,
        prompt: EnrollmentPrompt,
    ): SharedKey = keyMutex.withLock {
        if (keyRepository.sharedKey.first() != null) {
            throw IllegalStateException("The shared device key is already enrolled.")
        }

        val identity = X25519Identity.new()
        val secret = identity.encodeToString().toByteArray(Charsets.UTF_8)
        val publicKey = identity.recipient().encodeToString()
        val securityLevel = try {
            keyVaultDataSource.enroll(
                secret = secret,
                publicKey = publicKey,
                acceptSoftwareFallback = request.acceptSoftwareFallback,
                prompt = prompt,
            )
        } finally {
            secret.fill(0)
        }

        val sharedKey = SharedKey(
            publicKey = publicKey,
            securityLevel = securityLevel,
            deviceName = request.deviceName,
        )
        try {
            withContext(NonCancellable) {
                keyRepository.save(sharedKey)
            }
        } catch (failure: Exception) {
            withContext(NonCancellable) {
                try {
                    keyVaultDataSource.reset()
                } catch (cleanupFailure: Exception) {
                    failure.addSuppressed(cleanupFailure)
                }
            }
            throw failure
        }
        sharedKey
    }

    override suspend fun deleteSharedKey() {
        keyMutex.withLock {
            if (keyRepository.sharedKey.first() == null) return
            keyVaultDataSource.reset()
            keyRepository.clear()
        }
    }
}
