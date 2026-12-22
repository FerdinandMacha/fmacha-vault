package com.fmacha.keyapprove.transport

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.fmacha.keyapprove.core.Approval
import com.fmacha.keyapprove.core.ApprovalFixtures
import com.fmacha.keyapprove.core.Refused
import com.fmacha.keyapprove.core.ReplyMessage
import com.fmacha.keyapprove.pairing.PairingConfig
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.UUID
import kage.Age
import kage.crypto.x25519.X25519Identity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

private fun openReply(armored: String, secret: String): String =
    String(
        ByteArrayOutputStream().also {
            Age.decryptStream(
                listOf(X25519Identity.decode(secret)),
                ByteArrayInputStream(armored.toByteArray(Charsets.US_ASCII)),
                it,
            )
        }.toByteArray(),
        Charsets.UTF_8,
    )

private class FakeTopic(
    var latest: List<NtfyEvent> = emptyList(),
    private val failure: TransportException? = null,
) : MessageTopic {
    var pollCalls = 0
    val published = mutableListOf<Pair<String, String?>>()

    override fun poll(since: String): List<NtfyEvent> {
        pollCalls++
        failure?.let { throw it }
        return latest
    }

    override fun publish(body: String, tags: String?): NtfyEvent {
        failure?.let { throw it }
        published += body to tags
        return NtfyEvent("m1", body, listOfNotNull(tags))
    }
}

@RunWith(AndroidJUnit4::class)
class TopicApprovalTest {

    private val fx = ApprovalFixtures
    private val beforeExpiry = fx.EXP - 1_000
    private val home = PairingConfig("https://ntfy.sh", "topic-home-1234", fx.SERVER)
    private val elsewhere = PairingConfig("https://ntfy.sh", "topic-else-5678", "elsewhere")

    private fun event(message: String) = NtfyEvent("e1", message, emptyList())

    private fun select(
        topics: Map<PairingConfig, FakeTopic>,
        typedFingerprint: String = fx.FINGERPRINT_SHOWN,
        typedSafe: String = fx.SAFE,
        deviceName: String = fx.DEVICE_NAME,
    ) = Approval.prepareFromTopics(
        pairings = topics.keys.toList(),
        deviceName = deviceName,
        typedSafe = typedSafe,
        typedFingerprint = typedFingerprint,
        nowSeconds = beforeExpiry,
        topicFor = { topics.getValue(it) },
    )

    private fun refusal(block: () -> Unit): String =
        assertThrows(Refused::class.java) { block() }.message.orEmpty()

    // ---- choosing the request

    @Test
    fun findsTheRequestAmongSeveralPairedTopics() {
        val topics = mapOf(
            elsewhere to FakeTopic(listOf(event("-----BEGIN AGE ENCRYPTED FILE-----"))),
            home to FakeTopic(listOf(event("older"), event(fx.MESSAGE))),
        )
        val selection = select(topics)
        assertEquals(home, selection.pairing)
        assertEquals(fx.FINGERPRINT_SHOWN, selection.prepared.fingerprint)
        assertEquals(fx.DEVICE_NAME, selection.prepared.device)
    }

    @Test
    fun onlyTheLatestMessageOfATopicCounts() {
        val topic = FakeTopic(listOf(event(fx.MESSAGE), event("a newer message that is not a request")))
        assertTrue(refusal { select(mapOf(home to topic)) }.contains("not a valid request"))
    }

    @Test
    fun aRequestOnATopicOfAnotherServerLabelIsNotOffered() {
        val topics = mapOf(elsewhere to FakeTopic(listOf(event(fx.MESSAGE))))
        assertTrue(refusal { select(topics) }.contains("not a valid request"))
    }

    @Test
    fun refusesWhenNoTopicHasAValidRequest() {
        val topics = mapOf(home to FakeTopic(), elsewhere to FakeTopic(listOf(event("junk"))))
        assertTrue(refusal { select(topics) }.contains("every paired topic"))
    }

    @Test
    fun refusesWhenNoRequestHasTheTypedFingerprint() {
        val topics = mapOf(home to FakeTopic(listOf(event(fx.MESSAGE))))
        val text = refusal { select(topics, typedFingerprint = "0000-0000-0000-0000") }
        assertTrue(text, text.contains("none has the fingerprint"))
    }

    @Test
    fun refusesAnotherSafeEvenWhenTheFingerprintMatches() {
        val topics = mapOf(home to FakeTopic(listOf(event(fx.MESSAGE))))
        assertTrue(refusal { select(topics, typedSafe = "other-safe") }.contains("different requests"))
    }

    @Test
    fun refusesWithoutAnyPairing() {
        assertTrue(refusal { select(emptyMap()) }.contains("no paired server"))
    }

    @Test
    fun anInvalidDeviceNameIsRefusedBeforeAnyNetworkCall() {
        val topic = FakeTopic(listOf(event(fx.MESSAGE)))
        val text = refusal { select(mapOf(home to topic), deviceName = "Bad Name") }
        assertTrue(text, text.contains("device name"))
        assertEquals(0, topic.pollCalls)
    }

    @Test
    fun aMalformedFingerprintIsRefusedBeforeAnyNetworkCall() {
        val topic = FakeTopic(listOf(event(fx.MESSAGE)))
        refusal { select(mapOf(home to topic), typedFingerprint = "e282") }
        assertEquals(0, topic.pollCalls)
    }

    @Test
    fun anUnreadableTopicIsRefusedWithoutTheTopicName() {
        val topic = FakeTopic(failure = TransportException("https://ntfy.sh answered HTTP 500 Internal Server Error"))
        val text = refusal { select(mapOf(home to topic)) }
        assertTrue(text, text.contains("cannot read the topic of server 'myserver'"))
        assertFalse(text, text.contains(home.topic))
    }

    // ---- the reply

    @Test
    fun publishReplyUsesTheRequestIdAsTheTag() {
        val topic = FakeTopic()
        val reply = ReplyMessage("-----BEGIN AGE ENCRYPTED FILE-----\nabc\n", fx.REQUEST_ID)
        Approval.publishReply(topic, reply)
        assertEquals(listOf(reply.body to fx.REQUEST_ID), topic.published)
    }

    @Test
    fun aFailedPublishIsReportedAsRefused() {
        val topic = FakeTopic(failure = TransportException("cannot reach https://ntfy.sh: SocketTimeoutException"))
        val text = refusal { Approval.publishReply(topic, ReplyMessage("body", fx.REQUEST_ID)) }
        assertTrue(text, text.contains("publishing the reply failed"))
    }

    @Test
    fun wholeFlowWithoutTheVaultEndsWithAReplyOnlyTheLockboxCanOpen() {
        val topic = FakeTopic(listOf(event(fx.MESSAGE)))
        val selection = select(mapOf(home to topic))

        val reply = Approval.release(selection.prepared, X25519Identity.decode(fx.DEVICE_SECRET))
        Approval.publishReply(topic, reply)

        val (body, tags) = topic.published.single()
        assertEquals(fx.REQUEST_ID, tags)
        assertEquals(fx.PASSWORD, openReply(body, fx.BOX_SECRET))
    }
}

/** Needs the Internet: run with -e live true. A random topic on ntfy.sh carries a request and its reply. */
@RunWith(AndroidJUnit4::class)
class NtfyLiveTest {

    private val fx = ApprovalFixtures

    private fun <T : Any> eventually(attempts: Int = 6, block: () -> T?): T {
        repeat(attempts) {
            block()?.let { return it }
            Thread.sleep(500)
        }
        throw AssertionError("nothing arrived after $attempts attempts")
    }

    @Test
    fun requestAndReplyTravelThroughTheRealNtfyServer() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("live") == "true")
        val pairing = PairingConfig(
            "https://ntfy.sh",
            "fmacha-vault-test-${UUID.randomUUID()}",
            fx.SERVER,
        )
        val transport = NtfyTransport(pairing.ntfy, pairing.topic)

        val sent = transport.publish(fx.MESSAGE)
        val readBack = eventually { transport.poll("latest").lastOrNull() }
        assertEquals(sent.id, readBack.id)
        assertEquals(fx.MESSAGE, readBack.message)

        val selection = Approval.prepareFromTopics(
            pairings = listOf(pairing),
            deviceName = fx.DEVICE_NAME,
            typedSafe = fx.SAFE,
            typedFingerprint = fx.FINGERPRINT_SHOWN,
            nowSeconds = fx.EXP - 1_000,
        )
        val reply = Approval.release(selection.prepared, X25519Identity.decode(fx.DEVICE_SECRET))
        Approval.publishReply(transport, reply)

        val replyEvent = eventually { transport.poll("latest").lastOrNull()?.takeIf { fx.REQUEST_ID in it.tags } }
        assertEquals(fx.PASSWORD, openReply(replyEvent.message, fx.BOX_SECRET))

        val again = assertThrows(Refused::class.java) {
            Approval.prepareFromTopics(
                pairings = listOf(pairing),
                deviceName = fx.DEVICE_NAME,
                typedSafe = fx.SAFE,
                typedFingerprint = fx.FINGERPRINT_SHOWN,
                nowSeconds = fx.EXP - 1_000,
            )
        }
        assertTrue(again.message.orEmpty().contains("not a valid request"))
    }
}