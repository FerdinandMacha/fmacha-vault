package com.fmacha.keystoretestspike

import android.content.pm.PackageManager
import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyInfo
import android.security.keystore.KeyProperties
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.cert.X509Certificate
import java.util.UUID
import javax.crypto.KeyGenerator
import javax.crypto.SecretKeyFactory
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Not a pass/fail test: it logs what the phone's Keystore does for each kind of key.
 * Read the result with:  adb logcat -d -s CapabilityProbe
 */
@RunWith(AndroidJUnit4::class)
class KeystoreCapabilityProbeTest {

    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val prefix = "probe_${UUID.randomUUID()}"
    private val keyStore = KeyStore.getInstance(PROVIDER).apply { load(null) }

    @After
    fun tearDown() {
        keyStore.aliases().toList().filter { it.startsWith(prefix) }.forEach { keyStore.deleteEntry(it) }
    }

    @Test
    fun probe() {
        logDevice()
        attempt("aes-plain") { describe(aesInfo("$prefix-aes-plain", authRequired = false, strongBox = false)) }
        attempt("aes-pin-per-use") { describe(aesInfo("$prefix-aes-pin", authRequired = true, strongBox = false)) }
        attempt("aes-strongbox") { describe(aesInfo("$prefix-aes-sb", authRequired = false, strongBox = true)) }
        attempt("ec-plain") { describe(ecInfo("$prefix-ec-plain", attest = false)) }
        attempt("ec-attested") { describe(ecInfo("$prefix-ec-attested", attest = true)) }
        attempt("ec-attestation-chain") { chainOf("$prefix-ec-attested") }
    }

    private fun logDevice() {
        val pm = context.packageManager
        Log.i(
            TAG,
            "device model=${Build.MODEL} hardware=${Build.HARDWARE} sdk=${Build.VERSION.SDK_INT} " +
                "patch=${Build.VERSION.SECURITY_PATCH} fingerprint=${Build.FINGERPRINT}",
        )
        Log.i(
            TAG,
            "features hardwareKeystore=${pm.hasSystemFeature("android.hardware.hardware_keystore")} " +
                "strongbox=${pm.hasSystemFeature(PackageManager.FEATURE_STRONGBOX_KEYSTORE)} " +
                "deviceIdAttestation=${pm.hasSystemFeature(PackageManager.FEATURE_DEVICE_ID_ATTESTATION)}",
        )
    }

    private fun attempt(name: String, block: () -> String) {
        val outcome = runCatching(block)
        Log.i(TAG, "$name -> ${outcome.getOrElse { "FAILED ${it.javaClass.simpleName}: ${it.message}" }}")
    }

    private fun aesInfo(alias: String, authRequired: Boolean, strongBox: Boolean): KeyInfo {
        val builder = KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .setIsStrongBoxBacked(strongBox)
        if (authRequired) {
            builder.setUserAuthenticationRequired(true)
                .setUserAuthenticationParameters(0, KeyProperties.AUTH_DEVICE_CREDENTIAL)
        }
        val key = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, PROVIDER)
            .apply { init(builder.build()) }
            .generateKey()
        return SecretKeyFactory.getInstance(key.algorithm, PROVIDER).getKeySpec(key, KeyInfo::class.java) as KeyInfo
    }

    private fun ecInfo(alias: String, attest: Boolean): KeyInfo {
        val builder = KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_SIGN)
            .setDigests(KeyProperties.DIGEST_SHA256)
        if (attest) builder.setAttestationChallenge("capability-probe".toByteArray())
        val pair = KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_EC, PROVIDER)
            .apply { initialize(builder.build()) }
            .generateKeyPair()
        return KeyFactory.getInstance(pair.private.algorithm, PROVIDER).getKeySpec(pair.private, KeyInfo::class.java) as KeyInfo
    }

    private fun chainOf(alias: String): String {
        val chain = keyStore.getCertificateChain(alias).map { it as X509Certificate }
        return "length=${chain.size}\n" + chain.mapIndexed { i, cert ->
            "  [$i] subject=${cert.subjectX500Principal.name} issuer=${cert.issuerX500Principal.name}"
        }.joinToString("\n")
    }

    @Suppress("DEPRECATION")
    private fun describe(info: KeyInfo): String =
        "level=${levelName(info.securityLevel)} insideSecureHardware=${info.isInsideSecureHardware} " +
            "authEnforcedByHardware=${info.isUserAuthenticationRequirementEnforcedBySecureHardware}"

    private fun levelName(level: Int) = when (level) {
        KeyProperties.SECURITY_LEVEL_SOFTWARE -> "SOFTWARE"
        KeyProperties.SECURITY_LEVEL_TRUSTED_ENVIRONMENT -> "TRUSTED_ENVIRONMENT"
        KeyProperties.SECURITY_LEVEL_STRONGBOX -> "STRONGBOX"
        KeyProperties.SECURITY_LEVEL_UNKNOWN_SECURE -> "UNKNOWN_SECURE"
        else -> "UNKNOWN($level)"
    }

    companion object {
        private const val TAG = "CapabilityProbe"
        private const val PROVIDER = "AndroidKeyStore"
    }
}
