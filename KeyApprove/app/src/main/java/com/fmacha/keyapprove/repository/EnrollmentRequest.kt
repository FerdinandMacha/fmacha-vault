package com.fmacha.keyapprove.repository

/** Options for enrolling the app's single shared device key. */
data class EnrollmentRequest(
    val deviceName: String = "",
    val acceptSoftwareFallback: Boolean = false,
)
