package com.fmacha.keyapprove.transport

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import org.json.JSONException
import org.json.JSONObject

/** The transport failed (network, HTTP error, unexpected answer). Never mentions the topic. */
class TransportException(message: String) : Exception(message)

/** The fields of an ntfy message event that the protocol uses. Its id is ntfy's own, not the request id. */
data class NtfyEvent(val id: String, val message: String, val tags: List<String>)

/** A dumb pipe for one topic: it publishes text and returns what it finds, nothing more. */
interface MessageTopic {
    /** One look at the topic. `since` is a duration ("15m"), a unix time, a message id or "latest". Oldest first. */
    fun poll(since: String): List<NtfyEvent>

    fun publish(body: String, tags: String? = null): NtfyEvent
}

/**
 * ntfy over HttpURLConnection. Calls block, so run them off the main thread.
 * Redirects are not followed, answers are size-limited, and the topic never appears in an error.
 */
class NtfyTransport(
    private val base: String,
    topic: String,
    private val timeoutMs: Int = 15_000,
) : MessageTopic {

    private val url = "$base/$topic"

    override fun poll(since: String): List<NtfyEvent> {
        val answer = request("GET", "$url/json?poll=1&since=${URLEncoder.encode(since, "UTF-8")}", null, null)
        return answer.lineSequence()
            .filter { it.isNotBlank() }
            .map { parseObject(it) }
            .filter { it.optString("event") == "message" }
            .map { toEvent(it) }
            .toList()
    }

    override fun publish(body: String, tags: String?): NtfyEvent {
        val answer = request("POST", url, body.toByteArray(Charsets.UTF_8), tags)
        val event = try {
            toEvent(JSONObject(answer))
        } catch (e: JSONException) {
            throw TransportException("$base answered something that is not JSON")
        }
        if (event.id.isEmpty()) throw TransportException("$base answered without a message id")
        return event
    }

    private fun request(method: String, address: String, body: ByteArray?, tags: String?): String {
        val connection = try {
            URL(address).openConnection() as HttpURLConnection
        } catch (e: IOException) {
            throw TransportException("cannot reach $base: ${e.javaClass.simpleName}")
        }
        try {
            connection.requestMethod = method
            connection.connectTimeout = timeoutMs
            connection.readTimeout = timeoutMs
            connection.instanceFollowRedirects = false
            if (tags != null) connection.setRequestProperty("Tags", tags)
            if (body != null) {
                connection.doOutput = true
                connection.setFixedLengthStreamingMode(body.size)
                connection.outputStream.use { it.write(body) }
            }
            val code = connection.responseCode
            if (code !in 200..299) {
                throw TransportException("$base answered HTTP $code ${connection.responseMessage.orEmpty()}")
            }
            return connection.inputStream.use { readLimited(it) }
        } catch (e: IOException) {
            throw TransportException("cannot reach $base: ${e.javaClass.simpleName}")
        } finally {
            connection.disconnect()
        }
    }

    private fun readLimited(stream: InputStream): String {
        val out = ByteArrayOutputStream()
        val chunk = ByteArray(8192)
        while (true) {
            val count = stream.read(chunk)
            if (count < 0) break
            out.write(chunk, 0, count)
            if (out.size() > MAX_ANSWER_BYTES) {
                throw TransportException("$base sent more than $MAX_ANSWER_BYTES bytes; aborting")
            }
        }
        return String(out.toByteArray(), Charsets.UTF_8)
    }

    private fun parseObject(line: String): JSONObject = try {
        JSONObject(line)
    } catch (e: JSONException) {
        throw TransportException("$base sent a line that is not JSON")
    }

    private fun toEvent(obj: JSONObject): NtfyEvent {
        val tags = obj.optJSONArray("tags")?.let { array -> (0 until array.length()).map { array.optString(it) } }
        return NtfyEvent(obj.optString("id"), obj.optString("message", ""), tags ?: emptyList())
    }

    companion object {
        const val MAX_ANSWER_BYTES = 1_048_576
    }
}