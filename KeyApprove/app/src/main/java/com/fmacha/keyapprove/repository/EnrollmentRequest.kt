package com.fmacha.keyapprove.repository

/** Values required to register one vault/safe/device slot. */
data class EnrollmentRequest(
    val vaultName: String,
    val safeName: String,
    val deviceName: String,
    val acceptSoftwareFallback: Boolean = false,
)
