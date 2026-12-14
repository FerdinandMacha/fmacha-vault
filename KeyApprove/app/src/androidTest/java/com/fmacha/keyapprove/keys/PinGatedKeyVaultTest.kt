package com.fmacha.keyapprove.keys

import android.app.KeyguardManager
import android.content.pm.ApplicationInfo
import android.security.keystore.KeyProperties
import android.util.Log
import androidx.fragment.app.FragmentActivity
import androidx.fragment.app.testing.EmptyFragmentActivity
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.security.KeyStore
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kage.Age
import kage.crypto.x25519.X25519Identity
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

private const val TAG = "PinGatedKeyVaultTest"
private const val PIN_TIMEOUT_SECONDS = 120L

internal val targetContext get() = InstrumentationRegistry.getInstrumentation().targetContext
internal val manualScenario: String? get() = InstrumentationRegistry.getArguments().getString("manual")
internal val minimumLevel: SecurityLevel
    get() = InstrumentationRegistry.getArguments().getString("minLevel")
        ?.let { SecurityLevel.valueOf(it) } ?: SecurityLevel.TRUSTED_ENVIRONMENT

internal fun requireScreenLock() {
    val keyguard = targetContext.getSystemService(KeyguardManager::class.java)
    assumeTrue("Set a PIN on the test phone first.", keyguard.isDeviceSecure)
}

internal fun <T> awaitWithActivity(start: (FragmentActivity, (Result<T>) -> Unit) -> Unit): Result<T> {
    val latch = CountDownLatch(1)
    var result: Result<T>? = null
    ActivityScenario.launch(EmptyFragmentActivity::class.java).use { scenario ->
        scenario.onActivity { activity ->
            start(activity) {
                result = it
                latch.countDown()
            }
        }
        assertTrue("No answer within $PIN_TIMEOUT_SECONDS s", latch.await(PIN_TIMEOUT_SECONDS, TimeUnit.SECONDS))
    }
    return result!!
}

private fun ByteArray.isZeroed() = all { it == 0.toByte() }

@RunWith(AndroidJUnit4::class)
class PinGatedKeyVaultTest {

    private val vault = PinGatedKeyVault(
        targetContext,
        "vault_test_${UUID.randomUUID()}",
        minimumLevel
    )

    @Before
    fun setUp() = requireScreenLock()

    @After
    fun tearDown() = vault.reset()

    // ---- automatic: no human needed

    @Test
    fun keyRequiresPinForEveryUse() {
        vault.generateKey()
        val info = vault.keyInfo()
        assertTrue(info.isUserAuthenticationRequired)
        assertTrue(info.userAuthenticationValidityDurationSeconds <= 0)
        assertEquals(KeyProperties.AUTH_DEVICE_CREDENTIAL, info.userAuthenticationType)
        if (minimumLevel != SecurityLevel.SOFTWARE) {
            assertTrue(info.isUserAuthenticationRequirementEnforcedBySecureHardware)
        }
    }

    @Test
    fun keyIsHardwareBacked() {
        assumeTrue("Skipped: software keys are accepted in this run", minimumLevel != SecurityLevel.SOFTWARE)
        val level = vault.generateKey()
        Log.i(TAG, "securityLevel=$level")
        assertTrue(level == SecurityLevel.TRUSTED_ENVIRONMENT || level == SecurityLevel.STRONGBOX)
    }

    @Test
    fun capabilityProbeRemovesItsTemporaryKey() {
        val level = vault.probeSecurityLevel()
        val keyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }

        assertTrue(level in SecurityLevel.entries)
        assertFalse(vault.hasKey())
        assertFalse(keyStore.aliases().toList().any { it.startsWith("${vault.alias}.probe.") })
    }

    @Test
    fun keyIsUnusableWithoutPin() {
        vault.generateKey()
        val outcome = runCatching { vault.encryptCipher().doFinal(ByteArray(16)) }
        Log.i(TAG, "use without PIN failed with: ${outcome.exceptionOrNull()}")
        assertTrue("The key worked without a PIN", outcome.isFailure)
    }

    @Test
    fun generateRefusesToOverwriteAnExistingKey() {
        vault.generateKey()
        assertThrows(KeyVaultException.AlreadyEnrolled::class.java) { vault.generateKey() }
    }

    @Test
    fun useSecretOnEmptyVaultReportsNotEnrolled() {
        val result = awaitWithActivity<ByteArray> { activity, done ->
            vault.useSecret(activity, "Approve", null, { it.copyOf() }, done)
        }
        assertTrue(result.exceptionOrNull() is KeyVaultException.NotEnrolled)
    }

    @Test
    fun backupIsDisabled() {
        assertEquals(0, targetContext.applicationInfo.flags and ApplicationInfo.FLAG_ALLOW_BACKUP)
    }

    // ---- manual: run with -e manual pin, enter the PIN twice when asked

    @Test
    fun enrollThenUnlockRoundTripWithKage() {
        assumeTrue(manualScenario == "pin")
        val identity = X25519Identity.new()
        val secret = identity.encodeToString().toByteArray(Charsets.UTF_8)
        val expected = secret.copyOf()
        val publicKey = identity.recipient().encodeToString()

        Log.w(TAG, "PIN prompt 1 of 2: enrollment")
        val level = awaitWithActivity<SecurityLevel> { activity, done ->
            vault.enroll(activity, secret, publicKey, done)
        }.getOrThrow()
        Log.i(TAG, "enrolled, securityLevel=$level")

        assertTrue("enroll must zero the caller's array", secret.isZeroed())
        assertEquals(publicKey, vault.publicKey())
        val blobText = String(vault.blobFile.readBytes(), Charsets.ISO_8859_1)
        assertFalse("secret visible in the blob", blobText.contains("AGE-SECRET-KEY-"))

        val plaintext = "approve-check".toByteArray(Charsets.UTF_8)
        var handedOut: ByteArray? = null
        var seenByBlock: ByteArray? = null

        Log.w(TAG, "PIN prompt 2 of 2: approval")
        val roundTrip = awaitWithActivity<ByteArray> { activity, done ->
            vault.useSecret(activity, "Approve", "Release safe test", { secret ->
                handedOut = secret
                seenByBlock = secret.copyOf()
                val restored = X25519Identity.decode(String(secret, Charsets.UTF_8))
                val armored = ByteArrayOutputStream().also {
                    Age.encryptStream(listOf(restored.recipient()), ByteArrayInputStream(plaintext), it, generateArmor = true)
                }.toByteArray()
                ByteArrayOutputStream().also {
                    Age.decryptStream(listOf(restored), ByteArrayInputStream(armored), it)
                }.toByteArray()
            }, done)
        }.getOrThrow()

        assertArrayEquals(expected, seenByBlock)
        assertArrayEquals(plaintext, roundTrip)
        assertTrue("useSecret must zero the array after the block", handedOut!!.isZeroed())
    }

    // ---- manual: run with -e manual cancel, dismiss the PIN prompt with Back

    @Test
    fun cancellingThePinLeavesNothingEnrolled() {
        assumeTrue(manualScenario == "cancel")
        Log.w(TAG, "Dismiss the PIN prompt with Back")
        val result = awaitWithActivity<SecurityLevel> { activity, done ->
            vault.enroll(activity, ByteArray(32) { 1 }, "age1placeholder", done)
        }
        assertTrue("Expected Cancelled, got $result", result.exceptionOrNull() is KeyVaultException.Cancelled)
        assertFalse(vault.hasKey())
        assertFalse(vault.blobFile.exists())
    }
}

/**
 * Two phases, because the key must survive between them. Run through `adb shell am instrument`,
 * since Gradle uninstalls the app (and its keys) after a run.
 *   phase 1: -e manual invalidate-enroll   (enter the PIN once)
 *   in between: Settings, remove the screen lock, then set a new PIN
 *   phase 2: -e manual invalidate-verify   (no PIN prompt is expected)
 */
@RunWith(AndroidJUnit4::class)
class KeyInvalidationManualTest {

    private val vault = PinGatedKeyVault(
        targetContext,
        "invalidation_probe",
        minimumLevel
    )

    @Before
    fun setUp() = requireScreenLock()

    @Test
    fun phase1EnrollProbe() {
        assumeTrue(manualScenario == "invalidate-enroll")
        vault.reset()
        val identity = X25519Identity.new()
        awaitWithActivity<SecurityLevel> { activity, done ->
            vault.enroll(activity, identity.encodeToString().toByteArray(Charsets.UTF_8), identity.recipient().encodeToString(), done)
        }.getOrThrow()
        assertTrue(vault.isEnrolled())
    }

    @Test
    fun phase2ProbeIsInvalidAfterScreenLockChange() {
        assumeTrue(manualScenario == "invalidate-verify")
        val result = awaitWithActivity<ByteArray> { activity, done ->
            vault.useSecret(activity, "Approve", null, { it.copyOf() }, done)
        }
        Log.i(TAG, "phase 2 outcome: ${result.exceptionOrNull()}")
        assertTrue(result.exceptionOrNull() is KeyVaultException.KeyInvalidated)
    }
}
