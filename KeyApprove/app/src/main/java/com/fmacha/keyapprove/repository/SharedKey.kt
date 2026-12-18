package com.fmacha.keyapprove.repository

import com.fmacha.keyapprove.keys.SecurityLevel

data class SharedKey(
    val publicKey: String,
    val securityLevel: SecurityLevel,
    val deviceName: String = "",
)
