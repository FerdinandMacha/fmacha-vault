package com.fmacha.keyapprove.keys

interface EnrollmentPrompt {
    suspend fun enroll(
        vault: PinGatedKeyVault,
        secret: ByteArray,
        publicKey: String,
        acceptSoftwareFallback: Boolean,
    ): SecurityLevel
}
