package com.fmacha.keyapprove.keys

interface KeyVaultDataSource {
    fun probeSecurityLevel(): SecurityLevel

    suspend fun enroll(
        secret: ByteArray,
        publicKey: String,
        acceptSoftwareFallback: Boolean,
        prompt: EnrollmentPrompt,
    ): SecurityLevel

    fun reset()
}

class AndroidKeyVaultDataSource(context: android.content.Context) : KeyVaultDataSource {
    private val applicationContext = context.applicationContext

    override fun probeSecurityLevel(): SecurityLevel = sharedVault().probeSecurityLevel()

    override suspend fun enroll(
        secret: ByteArray,
        publicKey: String,
        acceptSoftwareFallback: Boolean,
        prompt: EnrollmentPrompt,
    ): SecurityLevel = prompt.enroll(
        vault = sharedVault(),
        secret = secret,
        publicKey = publicKey,
        acceptSoftwareFallback = acceptSoftwareFallback,
    )

    override fun reset() {
        sharedVault().reset()
    }

    private fun sharedVault() = PinGatedKeyVault(applicationContext)
}
