package com.fmacha.keyapprove.repository

import com.fmacha.keyapprove.keys.SecurityLevel
import java.security.MessageDigest

/** A public registration record; its private material remains in Android Keystore. */
data class KeyRegistration(
    val vaultName: String,
    val safeName: String,
    val deviceName: String,
    val publicKey: String,
    val securityLevel: SecurityLevel,
) {
    val keyAlias: String
        get() = registrationKeyAlias(vaultName, safeName)
}

internal fun registrationKeyAlias(vaultName: String, safeName: String): String {
    val identity = "$vaultName\u0000$safeName".toByteArray(Charsets.UTF_8)
    val digest = MessageDigest.getInstance("SHA-256").digest(identity)
    return "keyapprove_${digest.joinToString("") { "%02x".format(it.toInt() and 0xff) }}"
}

enum class RegistrationConflict {
    VAULT_AND_SAFE,
    DEVICE_NAME,
}

class DuplicateRegistrationException(
    val conflict: RegistrationConflict,
) : IllegalArgumentException(
    when (conflict) {
        RegistrationConflict.VAULT_AND_SAFE -> "A key is already registered for this vault and safe."
        RegistrationConflict.DEVICE_NAME -> "This device name is already in use."
    },
)
