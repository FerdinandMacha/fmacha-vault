package com.fmacha.keyapprove.transport

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.fmacha.keyapprove.pairing.PairingConfig
import java.net.ServerSocket
import java.util.UUID
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.text.get

@RunWith(AndroidJUnit4::class)
class TransportTest {

    private val topic = "secret-topic-${UUID.randomUUID()}"
    private val servers = mutableListOf<FakeHttpServer>()

    private fun server(respond: (RecordedRequest) -> FakeResponse) =
        FakeHttpServer(respond).also { servers += it }

    private fun transport(server: FakeHttpServer, timeoutMs: Int = 2_000) =
        NtfyTransport(server.baseUrl, topic, timeoutMs)

    private fun failure(block: () -> Unit): String =
        assertThrows(TransportException::class.java) { block() }.message.orEmpty()

    private fun message(id: String, text: String, tags: String = "[]") =
        """{"id":"$id","time":1,"event":"message","topic":"t","message":"$text","tags":$tags}"""

    @After
    fun tearDown() = servers.forEach { it.close() }

    // ---- poll

    @Test
    fun pollAsksForTheLatestMessageAndParsesIt() {
        val fake = server { FakeResponse(body = message("a1", "hello", """["t1"]""") + "\n") }

        val events = transport(fake).poll("latest")

        assertEquals(listOf(NtfyEvent("a1", "hello", listOf("t1"))), events)
        val request = fake.requests.single()
        assertEquals("GET", request.method)
        assertEquals("/$topic/json?poll=1&since=latest", request.path)
    }

    @Test
    fun pollKeepsTheOrderOfMessages() {
        val fake = server { FakeResponse(body = message("a1", "one") + "\n" + message("a2", "two") + "\n") }
        assertEquals(listOf("a1", "a2"), transport(fake).poll("15m").map { it.id })
    }

    @Test
    fun pollEncodesTheSinceValue() {
        val fake = server { FakeResponse() }
        transport(fake).poll("a b&c")
        val path = fake.requests.single().path
        assertTrue(path, path.endsWith("since=a+b%26c"))
    }

    @Test
    fun pollSkipsOpenAndKeepaliveEventsAndBlankLines() {
        val body = """{"id":"x","event":"open"}""" + "\n\n" + message("a1", "hello") + "\n" +
                """{"id":"y","event":"keepalive"}""" + "\n"
        val events = transport(server { FakeResponse(body = body) }).poll("latest")
        assertEquals(listOf("a1"), events.map { it.id })
    }

    @Test
    fun pollOfAnEmptyTopicIsAnEmptyList() {
        assertTrue(transport(server { FakeResponse() }).poll("latest").isEmpty())
    }

    @Test
    fun pollRefusesALineThatIsNotJson() {
        val text = failure { transport(server { FakeResponse(body = "this is not json\n") }).poll("latest") }
        assertTrue(text, text.contains("not JSON"))
    }

    @Test
    fun pollReportsAnHttpErrorWithoutTheTopic() {
        val text = failure { transport(server { FakeResponse(code = 429) }).poll("latest") }
        assertTrue(text, text.contains("429"))
        assertFalse(text, text.contains(topic))
    }

    @Test
    fun redirectsAreNotFollowed() {
        val fake = server { FakeResponse(code = 302, headers = mapOf("Location" to "http://127.0.0.1:1/elsewhere")) }
        val text = failure { transport(fake).poll("latest") }
        assertTrue(text, text.contains("302"))
        assertEquals(1, fake.requests.size)
    }

    @Test
    fun anUnreachableServerGivesACleanErrorWithoutTheTopic() {
        val port = ServerSocket(0).use { it.localPort }
        val text = failure { NtfyTransport("http://127.0.0.1:$port", topic, 1_000).poll("latest") }
        assertTrue(text, text.contains("cannot reach"))
        assertFalse(text, text.contains(topic))
    }

    @Test
    fun aSlowServerEndsInATimeoutNotAHang() {
        val fake = server { FakeResponse(body = message("a1", "late"), delayMs = 3_000) }
        val started = System.currentTimeMillis()
        failure { transport(fake, timeoutMs = 300).poll("latest") }
        assertTrue("took too long", System.currentTimeMillis() - started < 2_500)
    }

    @Test
    fun anOversizedAnswerIsRefused() {
        val fake = server { FakeResponse(body = "x".repeat(NtfyTransport.MAX_ANSWER_BYTES + 100_000)) }
        val text = failure { transport(fake).poll("latest") }
        assertTrue(text, text.contains("more than"))
    }

    // ---- publish

    @Test
    fun publishPostsTheBodyWithTheTagsHeader() {
        val fake = server { FakeResponse(body = message("m1", "ignored")) }

        val event = transport(fake).publish("-----BEGIN AGE ENCRYPTED FILE-----\nabc\n", tags = "0123456789abcdef0123456789abcdef")

        assertEquals("m1", event.id)
        val request = fake.requests.single()
        assertEquals("POST", request.method)
        assertEquals("/$topic", request.path)
        assertEquals("-----BEGIN AGE ENCRYPTED FILE-----\nabc\n", request.body)
        assertEquals("0123456789abcdef0123456789abcdef", request.headers["tags"])
    }

    @Test
    fun publishWithoutTagsSendsNoTagsHeader() {
        val fake = server { FakeResponse(body = message("m1", "x")) }
        transport(fake).publish("plain")
        assertNull(fake.requests.single().headers["tags"])
    }

    @Test
    fun publishRefusesAnAnswerThatIsNotJson() {
        val text = failure { transport(server { FakeResponse(body = "OK") }).publish("x") }
        assertTrue(text, text.contains("not JSON"))
        assertFalse(text, text.contains(topic))
    }

    @Test
    fun publishRefusesAnAnswerWithoutAMessageId() {
        val text = failure { transport(server { FakeResponse(body = "{}") }).publish("x") }
        assertTrue(text, text.contains("message id"))
    }

    @Test
    fun publishReportsAnHttpError() {
        val text = failure { transport(server { FakeResponse(code = 500) }).publish("x") }
        assertTrue(text, text.contains("500"))
        assertFalse(text, text.contains(topic))
    }

    // ---- the topic stays a secret

    @Test
    fun aPairingNeverPrintsItsTopic() {
        val pairing = PairingConfig("https://ntfy.sh", topic, "myserver")
        assertFalse(pairing.toString().contains(topic))
        assertTrue(pairing.toString().contains("myserver"))
    }
}