package com.fmacha.keyapprove.keys

import android.app.KeyguardManager
import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyInfo
import android.security.keystore.KeyPermanentlyInvalidatedException
import android.security.keystore.KeyProperties
import android.security.keystore.StrongBoxUnavailableException
import android.util.AtomicFile
import android.util.Log
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import java.io.File
import java.io.IOException
import java.security.KeyStore
import java.util.UUID
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec

enum class SecurityLevel { SOFTWARE, TRUSTED_ENVIRONMENT, STRONGBOX }

sealed class KeyVaultException(message: String, cause: Throwable? = null) : Exception(message, cause) {
    class NoScreenLock : KeyVaultException("Set a screen lock (PIN) on this phone first.")
    class SoftwareOnly : KeyVaultException("This phone cannot hold the key in secure hardware. Enrollment refused.")
    class AlreadyEnrolled : KeyVaultException("A key already exists. Reset it deliberately before enrolling again.")
    class NotEnrolled : KeyVaultException("Nothing is enrolled on this phone.")
    class KeyInvalidated(cause: Throwable? = null) :
        KeyVaultException("The key is gone (the screen lock was removed). Enroll this phone again.", cause)
    class Cancelled : KeyVaultException("Cancelled. The key is untouched.")
    class LockedOut : KeyVaultException("Too many wrong attempts. Try again later. The key is untouched.")
    class BlobCorrupt(cause: Throwable? = null) :
        KeyVaultException("The stored key blob is damaged or does not belong to this key.", cause)
    class Failed(message: String, cause: Throwable? = null) : KeyVaultException(message, cause)
}

/**
 * Holds one secret (the age private key) as an AES-GCM blob. The AES key lives in the Android
 * Keystore, is hardware-backed when available, and needs the screen-lock PIN for every single use.
 *
 * Results arrive on the main thread through callbacks, because the PIN prompt is asynchronous.
 */
class PinGatedKeyVault(
    private val context: Context,
    val alias: String = DEFAULT_ALIAS,
    private val minimumLevel: SecurityLevel = SecurityLevel.TRUSTED_ENVIRONMENT,
) {

    private val keyStore = KeyStore.getInstance(PROVIDER).apply { load(null) }
    val blobFile = File(context.filesDir, "$alias.blob")
    private val publicKeyFile = File(context.filesDir, "$alias.pub")

    fun hasKey(): Boolean = keyStore.containsAlias(alias)

    fun isEnrolled(): Boolean = hasKey() && blobFile.isFile

    fun publicKey(): String? = publicKeyFile.takeIf { it.isFile }?.readText()

    fun reset() {
        if (hasKey()) keyStore.deleteEntry(alias)
        AtomicFile(blobFile).delete()
        publicKeyFile.delete()
    }

    // ---- the key

    fun generateKey(): SecurityLevel = generateKey(minimumLevel)

    private fun generateKey(requiredLevel: SecurityLevel): SecurityLevel {
        val keyguard = context.getSystemService(KeyguardManager::class.java)
        if (!keyguard.isDeviceSecure) throw KeyVaultException.NoScreenLock()
        if (hasKey()) throw KeyVaultException.AlreadyEnrolled()

        try {
            createKey(alias, strongBox = true)
        } catch (_: StrongBoxUnavailableException) {
            createKey(alias, strongBox = false)
        }

        val level = securityLevel()

        Log.i("PinGatedKeyVault", "raw=${keyInfo().securityLevel} insideSecureHw=${keyInfo().isInsideSecureHardware}")

        if (level.ordinal < requiredLevel.ordinal) {
            reset()
            throw KeyVaultException.SoftwareOnly()
        }
        return level
    }

    fun probeSecurityLevel(): SecurityLevel {
        val keyguard = context.getSystemService(KeyguardManager::class.java)
        if (!keyguard.isDeviceSecure) throw KeyVaultException.NoScreenLock()

        val probeAlias = "$alias.probe.${UUID.randomUUID()}"
        try {
            try {
                createKey(probeAlias, strongBox = true)
            } catch (_: StrongBoxUnavailableException) {
                keyStore.deleteEntry(probeAlias)
                createKey(probeAlias, strongBox = false)
            }
            return securityLevel(probeAlias)
        } finally {
            keyStore.deleteEntry(probeAlias)
        }
    }

    private fun createKey(keyAlias: String, strongBox: Boolean) {
        val spec = KeyGenParameterSpec.Builder(
            keyAlias,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .setUserAuthenticationRequired(true)
            .setUserAuthenticationParameters(0, KeyProperties.AUTH_DEVICE_CREDENTIAL)
            .setIsStrongBoxBacked(strongBox)
            .build()
        KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, PROVIDER)
            .apply { init(spec) }
            .generateKey()
    }

    fun keyInfo(): KeyInfo = keyInfo(alias)

    private fun keyInfo(keyAlias: String): KeyInfo {
        val key = (keyStore.getKey(keyAlias, null) as? SecretKey) ?: throw KeyVaultException.NotEnrolled()
        val factory = SecretKeyFactory.getInstance(key.algorithm, PROVIDER)
        return factory.getKeySpec(key, KeyInfo::class.java) as KeyInfo
    }

    fun securityLevel(): SecurityLevel = securityLevel(alias)

    private fun securityLevel(keyAlias: String): SecurityLevel = when (keyInfo(keyAlias).securityLevel) {
        KeyProperties.SECURITY_LEVEL_STRONGBOX -> SecurityLevel.STRONGBOX
        KeyProperties.SECURITY_LEVEL_TRUSTED_ENVIRONMENT -> SecurityLevel.TRUSTED_ENVIRONMENT
        else -> SecurityLevel.SOFTWARE
    }

    // ---- ciphers and the PIN prompt

    fun encryptCipher(): Cipher = initCipher(Cipher.ENCRYPT_MODE, null)

    fun decryptCipher(iv: ByteArray): Cipher = initCipher(Cipher.DECRYPT_MODE, iv)

    private fun initCipher(mode: Int, iv: ByteArray?): Cipher {
        val key = (keyStore.getKey(alias, null) as? SecretKey)
            ?: throw if (blobFile.isFile) KeyVaultException.KeyInvalidated() else KeyVaultException.NotEnrolled()
        val cipher = Cipher.getInstance(TRANSFORMATION)
        try {
            if (iv == null) cipher.init(mode, key) else cipher.init(mode, key, GCMParameterSpec(TAG_BITS, iv))
        } catch (e: KeyPermanentlyInvalidatedException) {
            throw KeyVaultException.KeyInvalidated(e)
        }
        return cipher
    }

    fun authenticate(
        activity: FragmentActivity,
        cipher: Cipher,
        title: String,
        subtitle: String?,
        onResult: (Result<Cipher>) -> Unit,
    ) {
        val callback = object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                val authenticated = result.cryptoObject?.cipher
                onResult(
                    if (authenticated != null) Result.success(authenticated)
                    else Result.failure(KeyVaultException.Failed("The prompt returned no cipher.")),
                )
            }

            override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                onResult(Result.failure(mapPromptError(errorCode, errString)))
            }
        }
        val info = BiometricPrompt.PromptInfo.Builder()
            .setTitle(title)
            .apply { subtitle?.let { setSubtitle(it) } }
            .setAllowedAuthenticators(BiometricManager.Authenticators.DEVICE_CREDENTIAL)
            .build()
        BiometricPrompt(activity, ContextCompat.getMainExecutor(activity), callback)
            .authenticate(info, BiometricPrompt.CryptoObject(cipher))
    }

    private fun mapPromptError(code: Int, text: CharSequence): KeyVaultException = when (code) {
        BiometricPrompt.ERROR_USER_CANCELED,
        BiometricPrompt.ERROR_CANCELED,
        BiometricPrompt.ERROR_NEGATIVE_BUTTON,
            ->
            KeyVaultException.Cancelled()
        BiometricPrompt.ERROR_LOCKOUT,
        BiometricPrompt.ERROR_LOCKOUT_PERMANENT,
            ->
            KeyVaultException.LockedOut()
        else -> KeyVaultException.Failed("$text ($code)")
    }

    // ---- the two reusable operations

    /**
     * Generates the key, asks for the PIN, stores the encrypted secret and the public key.
     * `secret` is zeroed on every path. On any failure the key and blob are removed again,
     * except when a key already existed, which is left untouched.
     */
    fun enroll(
        activity: FragmentActivity,
        secret: ByteArray,
        publicKey: String,
        onResult: (Result<SecurityLevel>) -> Unit,
    ) = enroll(
        activity,
        secret,
        publicKey,
        acceptSoftwareFallback = false,
        onResult = onResult,
    )

    fun enroll(
        activity: FragmentActivity,
        secret: ByteArray,
        publicKey: String,
        acceptSoftwareFallback: Boolean,
        onResult: (Result<SecurityLevel>) -> Unit,
    ) {
        val level = try {
            val requiredLevel = if (
                acceptSoftwareFallback && minimumLevel == SecurityLevel.TRUSTED_ENVIRONMENT
            ) {
                SecurityLevel.SOFTWARE
            } else {
                minimumLevel
            }
            generateKey(requiredLevel)
        } catch (e: Exception) {
            secret.fill(0)
            return onResult(Result.failure(e.asVaultException()))
        }
        val cipher = try {
            encryptCipher()
        } catch (e: Exception) {
            secret.fill(0)
            reset()
            return onResult(Result.failure(e.asVaultException()))
        }
        authenticate(activity, cipher, "Enroll this phone", "Confirm with your screen lock") { auth ->
            val outcome = auth.mapCatching { authenticated ->
                write(seal(authenticated, secret), publicKey)
                level
            }.recoverCatching { throw it.asVaultException() }
            secret.fill(0)
            if (outcome.isFailure) reset()
            onResult(outcome)
        }
    }

    /**
     * Asks for the PIN, decrypts the secret and hands it to `block`. The array is zeroed as soon
     * as `block` returns, so `block` must not keep a reference to it.
     */
    fun <T> useSecret(
        activity: FragmentActivity,
        title: String,
        subtitle: String?,
        block: (ByteArray) -> T,
        onResult: (Result<T>) -> Unit,
    ) {
        val (blob, cipher) = try {
            if (!blobFile.isFile) throw KeyVaultException.NotEnrolled()
            val stored = AtomicFile(blobFile).readFully()
            Pair(stored, decryptCipher(blobIv(stored)))
        } catch (e: Exception) {
            return onResult(Result.failure(e.asVaultException()))
        }
        authenticate(activity, cipher, title, subtitle) { auth ->
            onResult(
                auth.mapCatching { authenticated ->
                    val secret = open(authenticated, blob)
                    try {
                        block(secret)
                    } finally {
                        secret.fill(0)
                    }
                }.recoverCatching { throw it.asVaultException() },
            )
        }
    }

    // ---- blob format: [iv length (1 byte)] [iv] [ciphertext + GCM tag]

    private fun seal(cipher: Cipher, secret: ByteArray): ByteArray {
        val iv = cipher.iv
        return byteArrayOf(iv.size.toByte()) + iv + cipher.doFinal(secret)
    }

    private fun blobIv(blob: ByteArray): ByteArray {
        val length = if (blob.isEmpty()) 0 else blob[0].toInt() and 0xFF
        val headerSize = 1 + length
        if (length == 0) throw KeyVaultException.BlobCorrupt()
        if (blob.size <= headerSize) throw KeyVaultException.BlobCorrupt()
        return blob.copyOfRange(1, headerSize)
    }

    private fun open(cipher: Cipher, blob: ByteArray): ByteArray {
        val offset = 1 + (blob[0].toInt() and 0xFF)
        return try {
            cipher.doFinal(blob, offset, blob.size - offset)
        } catch (e: AEADBadTagException) {
            throw KeyVaultException.BlobCorrupt(e)
        }
    }

    private fun write(blob: ByteArray, publicKey: String) {
        val atomicFile = AtomicFile(blobFile)
        val stream = atomicFile.startWrite()
        try {
            stream.write(blob)
            atomicFile.finishWrite(stream)
        } catch (e: IOException) {
            atomicFile.failWrite(stream)
            throw e
        }
        publicKeyFile.writeText(publicKey)
    }

    private fun Throwable.asVaultException(): KeyVaultException =
        (this as? KeyVaultException) ?: KeyVaultException.Failed(message ?: "unexpected failure", this)

    companion object {
        const val DEFAULT_ALIAS = "authenticator_identity_wrapper"
        private const val PROVIDER = "AndroidKeyStore"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val TAG_BITS = 128
    }
}
