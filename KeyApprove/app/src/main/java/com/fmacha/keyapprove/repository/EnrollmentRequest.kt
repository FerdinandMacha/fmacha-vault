package com.fmacha.keyapprove.repository

/** Options for enrolling the app's single shared device key. */
data class EnrollmentRequest(
    val acceptSoftwareFallback: Boolean = false,
)
