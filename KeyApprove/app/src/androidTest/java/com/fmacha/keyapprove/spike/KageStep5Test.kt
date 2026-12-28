package com.fmacha.keyapprove.spike

import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyInfo
import android.security.keystore.KeyProperties
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.security.KeyFactory
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.SecretKeyFactory
import java.security.Signature
import javax.crypto.spec.GCMParameterSpec
import kage.Age
import kage.crypto.x25519.X25519Identity
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.security.KeyPairGenerator

@RunWith(AndroidJUnit4::class)
class KageStep5Test {

    @Test
    fun wrapsAndUnwrapsKageIdentityWithFreshKeystoreKey() {
        val alias = "${DEFAULT_ALIAS}_aes_${UUID.randomUUID()}"
        val secretKey = generateFreshAesGcmKey(alias)
        logKeyHardwareInfo(alias, secretKey)

        val identity = X25519Identity.new()
        val encodedSecretBytes = identity.encodeToString().toByteArray(Charsets.UTF_8)

        val (iv, ciphertext) = encryptWithKeystoreAesGcm(secretKey, encodedSecretBytes)
        val decryptedSecretBytes = decryptWithKeystoreAesGcm(secretKey, iv, ciphertext)
        assertArrayEquals(encodedSecretBytes, decryptedSecretBytes)

        val restoredIdentity = X25519Identity.decode(decryptedSecretBytes.toString(Charsets.UTF_8))
        val plaintext = "step-5-android-12-keystore-kage-check".toByteArray(Charsets.UTF_8)

        val encryptedAge = ByteArrayOutputStream().use { out ->
            Age.encryptStream(
                listOf(restoredIdentity.recipient()),
                ByteArrayInputStream(plaintext),
                out,
                generateArmor = true,
            )
            out.toByteArray()
        }

        val decryptedAge = ByteArrayOutputStream().use { out ->
            Age.decryptStream(
                listOf(restoredIdentity),
                ByteArrayInputStream(encryptedAge),
                out,
            )
            out.toByteArray()
        }

        assertEquals(plaintext.toString(Charsets.UTF_8), decryptedAge.toString(Charsets.UTF_8))
        assertTrue(encryptedAge.toString(Charsets.UTF_8).startsWith("-----BEGIN AGE ENCRYPTED FILE-----"))
    }

    @Test
    fun checksEcSigningKeyHardwareLevel() {
        val alias = "${DEFAULT_ALIAS}_ec_${UUID.randomUUID()}"
        val kpg = KeyPairGenerator.getInstance(
            KeyProperties.KEY_ALGORITHM_EC,
            KEYSTORE_PROVIDER,
        )
        val spec = KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_SIGN)
            .setDigests(KeyProperties.DIGEST_SHA256)
            .build()
        kpg.initialize(spec)
        val keyPair = kpg.generateKeyPair()

        val factory = KeyFactory.getInstance(keyPair.private.algorithm, KEYSTORE_PROVIDER)
        val info = factory.getKeySpec(keyPair.private, KeyInfo::class.java) as KeyInfo
        logKeyInfo(alias, info)

        val signer = Signature.getInstance("SHA256withECDSA").apply {
            initSign(keyPair.private)
            update("ec-check".toByteArray(Charsets.UTF_8))
        }
        assertTrue(signer.sign().isNotEmpty())
    }

    private fun generateFreshAesGcmKey(alias: String): SecretKey {
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE_PROVIDER)
        val spec = KeyGenParameterSpec.Builder(
            alias,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build()

        generator.init(spec)
        return generator.generateKey()
    }

    private fun logKeyHardwareInfo(alias: String, secretKey: SecretKey) {
        val factory = SecretKeyFactory.getInstance(secretKey.algorithm, KEYSTORE_PROVIDER)
        val info = factory.getKeySpec(secretKey, KeyInfo::class.java) as KeyInfo
        logKeyInfo(alias, info)
    }

    private fun logKeyInfo(alias: String, info: KeyInfo) {
        @Suppress("DEPRECATION")
        val insideSecureHardware = info.isInsideSecureHardware
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            Log.i(
                TAG,
                "alias=$alias securityLevel=${info.securityLevel} (${securityLevelName(info.securityLevel)}) isInsideSecureHardware=$insideSecureHardware",
            )
        } else {
            Log.i(TAG, "alias=$alias isInsideSecureHardware=$insideSecureHardware")
        }
    }

    private fun securityLevelName(level: Int): String = when (level) {
        KeyProperties.SECURITY_LEVEL_SOFTWARE -> "SOFTWARE"
        KeyProperties.SECURITY_LEVEL_TRUSTED_ENVIRONMENT -> "TRUSTED_ENVIRONMENT"
        KeyProperties.SECURITY_LEVEL_STRONGBOX -> "STRONGBOX"
        else -> "UNKNOWN($level)"
    }

    private fun encryptWithKeystoreAesGcm(key: SecretKey, plainBytes: ByteArray): Pair<ByteArray, ByteArray> {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key)
        val ciphertext = cipher.doFinal(plainBytes)
        return Pair(cipher.iv, ciphertext)
    }

    private fun decryptWithKeystoreAesGcm(key: SecretKey, iv: ByteArray, cipherBytes: ByteArray): ByteArray {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        val spec = GCMParameterSpec(128, iv)
        cipher.init(Cipher.DECRYPT_MODE, key, spec)
        return cipher.doFinal(cipherBytes)
    }

    companion object {
        private const val TAG = "KageStep5Test"
        private const val KEYSTORE_PROVIDER = "AndroidKeyStore"
        private const val DEFAULT_ALIAS = "step5_kage_box_wrapper"
    }
}