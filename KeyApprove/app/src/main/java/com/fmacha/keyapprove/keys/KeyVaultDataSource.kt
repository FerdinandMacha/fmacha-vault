package com.fmacha.keyapprove.keys

import com.fmacha.keyapprove.repository.registrationKeyAlias

interface KeyVaultDataSource {
    fun probeSecurityLevel(vaultName: String, safeName: String): SecurityLevel

    suspend fun enroll(
        vaultName: String,
        safeName: String,
        secret: ByteArray,
        publicKey: String,
        acceptSoftwareFallback: Boolean,
        prompt: EnrollmentPrompt,
    ): SecurityLevel

    fun reset(vaultName: String, safeName: String)
}

class AndroidKeyVaultDataSource(context: android.content.Context) : KeyVaultDataSource {
    private val applicationContext = context.applicationContext

    override fun probeSecurityLevel(vaultName: String, safeName: String): SecurityLevel =
        vaultFor(vaultName, safeName).probeSecurityLevel()

    override suspend fun enroll(
        vaultName: String,
        safeName: String,
        secret: ByteArray,
        publicKey: String,
        acceptSoftwareFallback: Boolean,
        prompt: EnrollmentPrompt,
    ): SecurityLevel = prompt.enroll(
        vault = vaultFor(vaultName, safeName),
        secret = secret,
        publicKey = publicKey,
        acceptSoftwareFallback = acceptSoftwareFallback,
    )

    override fun reset(vaultName: String, safeName: String) {
        vaultFor(vaultName, safeName).reset()
    }

    private fun vaultFor(vaultName: String, safeName: String): PinGatedKeyVault =
        PinGatedKeyVault(applicationContext, registrationKeyAlias(vaultName, safeName))
}
