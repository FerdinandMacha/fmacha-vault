package com.fmacha.keyapprove.keys

import androidx.fragment.app.FragmentActivity
import com.fmacha.keyapprove.repository.registrationKeyAlias
import kotlinx.coroutines.suspendCancellableCoroutine

interface KeyVaultDataSource {
    fun probeSecurityLevel(vaultName: String, safeName: String): SecurityLevel

    suspend fun enroll(
        activity: FragmentActivity,
        vaultName: String,
        safeName: String,
        secret: ByteArray,
        publicKey: String,
        acceptSoftwareFallback: Boolean,
    ): SecurityLevel

    fun reset(vaultName: String, safeName: String)
}

class AndroidKeyVaultDataSource(context: android.content.Context) : KeyVaultDataSource {
    private val applicationContext = context.applicationContext

    override fun probeSecurityLevel(vaultName: String, safeName: String): SecurityLevel =
        vaultFor(vaultName, safeName).probeSecurityLevel()

    override suspend fun enroll(
        activity: FragmentActivity,
        vaultName: String,
        safeName: String,
        secret: ByteArray,
        publicKey: String,
        acceptSoftwareFallback: Boolean,
    ): SecurityLevel {
        val vault = vaultFor(vaultName, safeName)
        return suspendCancellableCoroutine { continuation ->
            vault.enroll(
                activity = activity,
                secret = secret,
                publicKey = publicKey,
                acceptSoftwareFallback = acceptSoftwareFallback,
            ) { result ->
                if (continuation.isActive) {
                    continuation.resumeWith(result)
                } else if (result.isSuccess) {
                    vault.reset()
                }
            }
        }
    }

    override fun reset(vaultName: String, safeName: String) {
        vaultFor(vaultName, safeName).reset()
    }

    private fun vaultFor(vaultName: String, safeName: String): PinGatedKeyVault =
        PinGatedKeyVault(applicationContext, registrationKeyAlias(vaultName, safeName))
}
