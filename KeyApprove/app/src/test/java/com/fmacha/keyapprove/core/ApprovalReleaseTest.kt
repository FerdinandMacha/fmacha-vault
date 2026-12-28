package com.fmacha.keyapprove.core

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import kage.Age
import kage.crypto.x25519.X25519Identity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/** The step where the device key opens its slot and the password leaves the phone, re-encrypted. */
class ApprovalReleaseTest {

    private val device = X25519Identity.new()
    private val lockbox = X25519Identity.new()
    private val password = "c2VjcmV0LXBhc3N3b3JkLTAxMjM0NTY3ODlhYmNkZWY="

    private fun encryptTo(identity: X25519Identity, secret: ByteArray): ByteArray =
        ByteArrayOutputStream().also {
            Age.encryptStream(listOf(identity.recipient()), ByteArrayInputStream(secret), it, generateArmor = false)
        }.toByteArray()

    private fun prepared(
        slot: ByteArray,
        box: String = lockbox.recipient().encodeToString(),
    ) = PreparedApproval(
        request = ApprovalRequest(
            server = "vault-host",
            safe = "prod-vault",
            id = REQUEST_ID,
            exp = 1_800_000_000L,
            box = box,
            slots = mapOf("phone-one" to "unused"),
        ),
        device = "phone-one",
        slot = slot,
        alerts = emptyList(),
    )

    private fun open(reply: ReplyMessage, identity: X25519Identity): String =
        String(
            ByteArrayOutputStream().also {
                Age.decryptStream(
                    listOf(identity),
                    ByteArrayInputStream(reply.body.toByteArray(Charsets.US_ASCII)),
                    it,
                )
            }.toByteArray(),
            Charsets.UTF_8,
        )

    private fun refusal(block: () -> Unit): String =
        assertThrows(Refused::class.java) { block() }.message.orEmpty()

    // ---- the good path

    @Test
    fun theReplyHoldsThePasswordForTheLockboxAndIsTaggedWithTheRequestId() {
        val reply = Approval.release(prepared(encryptTo(device, password.toByteArray())), device)

        assertEquals(REQUEST_ID, reply.tag)
        assertTrue(reply.body.startsWith("-----BEGIN AGE ENCRYPTED FILE-----"))
        assertEquals(password, open(reply, lockbox))
    }

    @Test
    fun theReplyCannotBeOpenedWithTheDeviceKeyOrAnyOtherKey() {
        val reply = Approval.release(prepared(encryptTo(device, password.toByteArray())), device)

        assertThrows(Exception::class.java) { open(reply, device) }
        assertThrows(Exception::class.java) { open(reply, X25519Identity.new()) }
    }

    // ---- refusals

    @Test
    fun aSlotMadeForAnotherKeyIsRefusedWithoutLeakingAnything() {
        val slot = encryptTo(X25519Identity.new(), password.toByteArray())

        val text = refusal { Approval.release(prepared(slot), device) }

        assertTrue(text, text.contains("cannot open its slot"))
        assertFalse(text.contains(password))
    }

    @Test
    fun aSlotHoldingAnEmptyPasswordIsRefused() {
        val text = refusal { Approval.release(prepared(encryptTo(device, ByteArray(0))), device) }
        assertTrue(text, text.contains("empty password"))
    }

    @Test
    fun aSlotLargerThanTheSecretLimitIsRefusedInsteadOfBuffered() {
        val tooBig = ByteArray(300) { 'a'.code.toByte() }
        val text = refusal { Approval.release(prepared(encryptTo(device, tooBig)), device) }
        assertTrue(text, text.contains("cannot open its slot"))
    }

    @Test
    fun aLockboxKeyThatIsNotAValidAgeKeyIsRefusedAndNothingIsReturned() {
        val slot = encryptTo(device, password.toByteArray())
        val text = refusal { Approval.release(prepared(slot, box = "age1" + "q".repeat(58)), device) }
        assertTrue(text, text.contains("could not encrypt the reply"))
        assertFalse(text.contains(password))
    }

    // ---- the buffer that holds the password

    @Test
    fun secretSinkRefusesToGrowPastItsCapacity() {
        val sink = SecretSink(capacity = 4)
        sink.write(byteArrayOf(1, 2, 3, 4))
        assertEquals(4, sink.size)
        assertThrows(IOException::class.java) { sink.write(5) }
    }

    @Test
    fun wipeZeroesTheBufferAndForgetsTheSize() {
        val sink = SecretSink(capacity = 8)
        sink.write(byteArrayOf(9, 8, 7, 6))

        sink.wipe()

        assertEquals(0, sink.size)
        val buffer = SecretSink::class.java.getDeclaredField("buffer")
            .apply { isAccessible = true }
            .get(sink) as ByteArray
        assertTrue(buffer.all { it == 0.toByte() })
    }

    private companion object {
        const val REQUEST_ID = "0123456789abcdef0123456789abcdef"
    }
}
