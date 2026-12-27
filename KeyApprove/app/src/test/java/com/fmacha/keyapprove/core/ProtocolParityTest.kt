package com.fmacha.keyapprove.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The phone and the vault server compute the unlock fingerprint independently (this file's
 * Protocol.kt and the server's lib/protocol.py). The owner compares the two by eye, so they must
 * agree to the last character, and both must refuse the same hostile requests.
 *
 * The expected values below were produced by running lib/protocol.py. If one of them has to
 * change, change both implementations in the same commit.
 *
 * Uses org.json, added as a testImplementation dependency so this test runs on the JVM.
 */
class ProtocolParityTest {

    private val box = "age1" + "abcdefghij".repeat(5) + "abcdefgh"

    private val base =
        """{"v":1,"server":"myserver","safe":"sample","id":"0123456789abcdef0123456789abcdef",""" +
            """"exp":1763730000,"box":"$box","slots":{"phone-one":"AAAA"}}"""

    private fun fingerprintOf(message: String) = Protocol.fingerprint(Protocol.parseRequest(message))

    @Test
    fun requestFingerprintMatchesTheServer() {
        val fingerprint = fingerprintOf(base)
        assertEquals("6c4e049352c75f74", fingerprint)
        assertEquals("6c4e-0493-52c7-5f74", Protocol.showFingerprint(fingerprint))
    }

    @Test
    fun deviceFingerprintMatchesAuthInit() {
        val publicKey = "age1qpzry9x8gf2tvdw0s3jn54khce6mua7lqpzry9x8gf2tvdw0s3jn54khce"
        val fingerprint = Protocol.deviceFingerprint(publicKey)
        assertEquals("51961e61f515", fingerprint)
        assertEquals("5196-1e61-f515", Protocol.showFingerprint(fingerprint))
    }

    @Test
    fun fingerprintCoversExactlyServerSafeIdExpAndBox() {
        val golden = fingerprintOf(base)

        // Not part of the fingerprint: slots, unknown fields, and text around the JSON object.
        assertEquals(golden, fingerprintOf(base.replace(""""phone-one":"AAAA"""", """"other":"BBBB","phone-one":"AAAA"""")))
        assertEquals(golden, fingerprintOf(base.replace("{\"v\":1,", "{\"v\":1,\"note\":\"hello\",")))
        assertEquals(golden, fingerprintOf("notification title $base trailing text"))

        // Part of it: each of the five fields.
        val changed = listOf(
            base.replace("\"myserver\"", "\"otherserver\""),
            base.replace("\"sample\"", "\"sample2\""),
            base.replace("0123456789abcdef0123456789abcdef", "0123456789abcdef0123456789abcdee"),
            base.replace("1763730000", "1763730001"),
            base.replace("abcdefgh\"", "abcdefgg\""),
        )
        changed.forEach { assertNotEquals(it, golden, fingerprintOf(it)) }
    }

    @Test
    fun typedFingerprintsAreNormalizedLikeOnTheServer() {
        val typed = Protocol.normalizeFingerprint("6C4E-0493 52c7-5F74")
        assertEquals("6c4e049352c75f74", typed)
        assertTrue(Protocol.isValidTypedFingerprint(typed))
        assertTrue(!Protocol.isValidTypedFingerprint("6c4e-0493"))
    }

    @Test
    fun requestsTheServerCodeRefusesAreRefusedHereToo() {
        val hostile = mapOf(
            "version 2" to base.replace("\"v\":1", "\"v\":2"),
            "missing version" to base.replace("\"v\":1,", ""),
            "exp as a float" to base.replace("1763730000", "1.5"),
            "exp as a string" to base.replace("1763730000", "\"1763730000\""),
            "exp as a boolean" to base.replace("1763730000", "true"),
            "server label too long" to base.replace("myserver", "a".repeat(25)),
            "safe with a capital" to base.replace("\"sample\"", "\"Sample\""),
            "id with capitals" to base.replace("0123456789abcdef0123456789abcdef", "0123456789ABCDEF0123456789ABCDEF"),
            "box too short" to base.replace(box, "age1short"),
            "slots as a list" to base.replace("""{"phone-one":"AAAA"}""", "[]"),
            "slot of an invalid device" to base.replace("phone-one", "Bad Name"),
            "slot that is a number" to base.replace("\"AAAA\"", "5"),
            "no JSON at all" to "just some text",
        )

        val accepted = hostile.filter { (_, message) ->
            try {
                Protocol.parseRequest(message)
                true
            } catch (_: Refused) {
                false
            }
        }.keys
        assertTrue("accepted by the phone: $accepted", accepted.isEmpty())
    }
}
