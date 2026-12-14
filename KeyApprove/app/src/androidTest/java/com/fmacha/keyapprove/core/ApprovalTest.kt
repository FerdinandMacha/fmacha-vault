package com.fmacha.keyapprove.core

import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.fmacha.keyapprove.keys.PinGatedKeyVault
import com.fmacha.keyapprove.keys.awaitWithActivity
import com.fmacha.keyapprove.keys.manualScenario
import com.fmacha.keyapprove.keys.minimumLevel
import com.fmacha.keyapprove.keys.requireScreenLock
import com.fmacha.keyapprove.keys.targetContext
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.UUID
import kage.Age
import kage.crypto.x25519.X25519Identity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.collections.iterator

private const val APPROVAL_TAG = "ApprovalTest"

@RunWith(AndroidJUnit4::class)
class ApprovalTest {

    private val fx = ApprovalFixtures
    private val paired = setOf(fx.SERVER)
    private val beforeExpiry = fx.EXP - 1_000

    private fun prepare(
        message: String = fx.MESSAGE,
        typedFingerprint: String = fx.FINGERPRINT_SHOWN,
        typedSafe: String = fx.SAFE,
        device: String = fx.DEVICE_NAME,
        now: Long = beforeExpiry,
        pairedLabels: Set<String> = paired,
    ) = Approval.prepare(message, pairedLabels, typedSafe, typedFingerprint, device, now)

    private fun refusal(block: () -> Unit): String =
        assertThrows(Refused::class.java) { block() }.message.orEmpty()

    private fun open(armored: String, secret: String): ByteArray =
        ByteArrayOutputStream().also {
            Age.decryptStream(
                listOf(X25519Identity.decode(secret)),
                ByteArrayInputStream(armored.toByteArray(Charsets.US_ASCII)),
                it,
            )
        }.toByteArray()

    // ---- protocol: same answers as lib/protocol.py

    @Test
    fun fingerprintMatchesPython() {
        val req = Protocol.parseRequest(fx.MESSAGE)
        assertEquals(fx.FINGERPRINT, Protocol.fingerprint(req))
        assertEquals(fx.FINGERPRINT_SHOWN, Protocol.showFingerprint(Protocol.fingerprint(req)))
    }

    @Test
    fun deviceFingerprintMatchesPython() {
        assertEquals(fx.DEVICE_FINGERPRINT, Protocol.deviceFingerprint(fx.DEVICE_PUBLIC))
    }

    @Test
    fun typedFingerprintAcceptsAnyCaseAndSeparators() {
        assertEquals("e282dbd7bfa20d2f", Protocol.normalizeFingerprint("E282 DBD7-bfa2 0D2F"))
    }

    @Test
    fun parseReadsEveryField() {
        val req = Protocol.parseRequest(fx.MESSAGE)
        assertEquals(fx.SERVER, req.server)
        assertEquals(fx.SAFE, req.safe)
        assertEquals(fx.REQUEST_ID, req.id)
        assertEquals(fx.EXP, req.exp)
        assertEquals(setOf(fx.DEVICE_NAME), req.slots.keys)
    }

    @Test
    fun parseIgnoresTextAroundTheJson() {
        val req = Protocol.parseRequest("Unlock request: ${fx.MESSAGE}  (copied)")
        assertEquals(fx.FINGERPRINT, Protocol.fingerprint(req))
    }

    @Test
    fun parseRefusesWhatTheServerWouldNeverSend() {
        val cases = mapOf(
            "junk" to "hello",
            "wrong version" to fx.MESSAGE.replace("\"v\":1", "\"v\":2"),
            "bad safe name" to fx.MESSAGE.replace("\"safe\":\"${fx.SAFE}\"", "\"safe\":\"Bad_Safe\""),
            "bad id" to fx.MESSAGE.replace(fx.REQUEST_ID, "xyz"),
            "float expiry" to fx.MESSAGE.replace("\"exp\":${fx.EXP}", "\"exp\":${fx.EXP}.5"),
            "string expiry" to fx.MESSAGE.replace("\"exp\":${fx.EXP}", "\"exp\":\"${fx.EXP}\""),
            "missing box" to fx.MESSAGE.replace(Regex("\"box\":\"[^\"]*\","), ""),
            "bad box" to fx.MESSAGE.replace(Regex("\"box\":\"[^\"]*\""), "\"box\":\"age1short\""),
            "bad slot device name" to fx.MESSAGE.replace("\"${fx.DEVICE_NAME}\":", "\"Bad Name\":"),
            "slots not an object" to fx.MESSAGE.replace(Regex("\"slots\":\\{.*\\}\\}"), "\"slots\":[]}"),
        )
        for ((name, message) in cases) {
            assertThrows("should refuse: $name", Refused::class.java) { Protocol.parseRequest(message) }
        }
    }

    // ---- selecting the request, as approve.py does

    @Test
    fun prepareAcceptsTheMatchingRequest() {
        val prepared = prepare()
        assertTrue(prepared.alerts.isEmpty())
        assertEquals(fx.FINGERPRINT_SHOWN, prepared.fingerprint)
        assertTrue(String(prepared.slot, Charsets.ISO_8859_1).startsWith("age-encryption.org/v1"))
    }

    @Test
    fun prepareAcceptsTheFingerprintTypedLoosely() {
        prepare(typedFingerprint = "E282DBD7 bfa2-0d2f")
    }

    @Test
    fun prepareRefusesAWrongFingerprint() {
        assertTrue(refusal { prepare(typedFingerprint = "0000-0000-0000-0000") }.contains("fingerprint"))
    }

    @Test
    fun prepareRefusesAMalformedFingerprint() {
        assertTrue(refusal { prepare(typedFingerprint = "e282") }.contains("16 hex"))
    }

    @Test
    fun prepareRefusesAnotherSafe() {
        assertTrue(refusal { prepare(typedSafe = "other-safe") }.contains("different requests"))
    }

    @Test
    fun prepareRefusesAnUnpairedServer() {
        assertTrue(refusal { prepare(pairedLabels = setOf("elsewhere")) }.contains("not paired"))
    }

    @Test
    fun prepareRefusesWhenThereIsNoSlotForThisDevice() {
        assertTrue(refusal { prepare(device = "phone9") }.contains("no slot"))
    }

    @Test
    fun prepareRefusesJunkAsTheLatestMessage() {
        assertTrue(refusal { prepare(message = "-----BEGIN AGE ENCRYPTED FILE-----") }.contains("not a valid request"))
    }

    @Test
    fun prepareRaisesAnAlertForAnExpiredRequest() {
        val prepared = prepare(now = fx.EXP + 1)
        assertEquals(1, prepared.alerts.size)
    }

    // ---- the reply

    @Test
    fun replyCanBeOpenedOnlyByTheLockbox() {
        val reply = Approval.release(prepare(), X25519Identity.decode(fx.DEVICE_SECRET))

        assertTrue(reply.body.startsWith("-----BEGIN AGE ENCRYPTED FILE-----"))
        assertEquals(fx.REQUEST_ID, reply.tag)
        assertEquals(fx.PASSWORD, String(open(reply.body, fx.BOX_SECRET), Charsets.UTF_8))
        assertTrue(runCatching { open(reply.body, fx.DEVICE_SECRET) }.isFailure)
    }

    @Test
    fun releaseRefusesASlotMadeForAnotherKey() {
        val prepared = prepare(message = fx.MESSAGE_WRONG_SLOT)
        val message = refusal { Approval.release(prepared, X25519Identity.decode(fx.DEVICE_SECRET)) }
        assertTrue(message.contains("cannot open its slot"))
    }

    @Test
    fun approveWithUnacceptedAlertsNeverAsksForThePattern() {
        val prepared = prepare(now = fx.EXP + 1)
        val vault =
            PinGatedKeyVault(targetContext, "approval_alerts_${UUID.randomUUID()}", minimumLevel)
        val result = awaitWithActivity { activity, done ->
            Approval.approve(activity, vault, prepared, alertsAccepted = false, onResult = done)
        }
        assertTrue("Expected Refused, got $result", result.exceptionOrNull() is Refused)
    }

    // ---- manual: run with -e manual approve, answer the screen-lock prompt twice

    @Test
    fun approveThroughTheVaultWithTheFixtureKey() {
        assumeTrue(manualScenario == "approve")
        requireScreenLock()
        val vault =
            PinGatedKeyVault(targetContext, "approval_test_${UUID.randomUUID()}", minimumLevel)
        try {
            Log.w(APPROVAL_TAG, "Prompt 1 of 2: enrollment of the fixture key")
            awaitWithActivity { activity, done ->
                vault.enroll(
                    activity,
                    fx.DEVICE_SECRET.toByteArray(Charsets.UTF_8),
                    fx.DEVICE_PUBLIC,
                    done
                )
            }.getOrThrow()

            val prepared = prepare()
            Log.w(APPROVAL_TAG, "Prompt 2 of 2: approval of safe ${prepared.request.safe}")
            val reply = awaitWithActivity { activity, done ->
                Approval.approve(activity, vault, prepared, alertsAccepted = false, onResult = done)
            }.getOrThrow()

            assertEquals(fx.REQUEST_ID, reply.tag)
            assertEquals(fx.PASSWORD, String(open(reply.body, fx.BOX_SECRET), Charsets.UTF_8))
        } finally {
            vault.reset()
        }
    }
}
