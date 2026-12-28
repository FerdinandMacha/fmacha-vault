package com.fmacha.keyapprove.core

import java.security.MessageDigest
import org.json.JSONException
import org.json.JSONObject

/** A rule was broken. The message says what and why. Fail closed. */
class Refused(message: String) : Exception(message)

data class ApprovalRequest(
    val server: String,
    val safe: String,
    val id: String,
    val exp: Long,
    val box: String,
    val slots: Map<String, String>,
)

/** The rules shared with the Python scripts (lib/protocol.py). Keep both in step. */
object Protocol {
    const val VERSION = 1
    private const val FINGERPRINT_LEN = 16
    private const val DEVICE_FINGERPRINT_LEN = 12

    private val rules = mapOf(
        "safe" to "[a-z0-9][a-z0-9-]{0,30}",
        "device" to "[a-z0-9][a-z0-9-]{0,30}",
        "label" to "[A-Za-z0-9-]{1,24}",
        "pubkey" to "age1[a-z0-9]{58}",
        "id" to "[a-f0-9]{32}",
        "ntfy" to "https://[A-Za-z0-9.-]+(:[0-9]{1,5})?",
        "topic" to "[A-Za-z0-9-]{8,100}",
        "idle" to "([0-9]+[hms])+",
    ).mapValues { Regex(it.value) }

    private val typedFingerprint = Regex("[a-f0-9]{$FINGERPRINT_LEN}")

    fun isValidName(rule: String, value: String): Boolean = rules.getValue(rule).matches(value)

    fun checkName(rule: String, value: String, what: String = rule): String {
        val pattern = rules.getValue(rule)
        if (!pattern.matches(value)) {
            throw Refused("$what: '${value.take(60)}' breaks the rule ${pattern.pattern}")
        }
        return value
    }

    // ---- reading a request

    fun parseRequest(text: String): ApprovalRequest {
        val start = text.indexOf('{')
        val end = text.lastIndexOf('}')
        if (start < 0 || end < start) throw Refused("no JSON object found in the input")
        val obj = try {
            JSONObject(text.substring(start, end + 1))
        } catch (e: JSONException) {
            throw Refused("input is not valid JSON")
        }

        val version = obj.opt("v")
        if (version != VERSION) {
            throw Refused("request speaks protocol v${version?.toString()?.take(40) ?: "missing"}, this app speaks v$VERSION")
        }
        val exp = when (val raw = obj.opt("exp")) {
            null -> throw Refused("request: required field 'exp' is missing")
            is Int -> raw.toLong()
            is Long -> raw
            else -> throw Refused("request: field 'exp' should be an integer")
        }
        val slotsObject = obj.opt("slots") as? JSONObject
            ?: throw Refused("request: field 'slots' should be an object")
        val slots = slotsObject.keys().asSequence().associate { device ->
            checkName("device", device, "request: key in 'slots'")
            val slot = slotsObject.opt(device) as? String
                ?: throw Refused("request: the slot of '$device' should be a string")
            device to slot
        }
        return ApprovalRequest(
            server = obj.stringField("server", "label"),
            safe = obj.stringField("safe", "safe"),
            id = obj.stringField("id", "id"),
            exp = exp,
            box = obj.stringField("box", "pubkey"),
            slots = slots,
        )
    }

    private fun JSONObject.stringField(name: String, rule: String): String {
        val value = opt(name) ?: throw Refused("request: required field '$name' is missing")
        if (value !is String) throw Refused("request: field '$name' should be a string")
        return checkName(rule, value, "request: field '$name'")
    }

    // ---- fingerprints

    /** Derived from the request itself, never taken from the message. Order matters. */
    fun fingerprint(req: ApprovalRequest): String {
        val text = listOf(req.server, req.safe, req.id, req.exp.toString(), req.box)
            .joinToString("") { "$it\n" }
        return sha256Hex(text).take(FINGERPRINT_LEN)
    }

    fun showFingerprint(fp: String): String = fp.chunked(4).joinToString("-")

    /** What the owner typed: any case, with or without spaces and hyphens. */
    fun normalizeFingerprint(text: String): String = text.lowercase().replace(Regex("[ -]"), "")

    fun isValidTypedFingerprint(normalized: String): Boolean = typedFingerprint.matches(normalized)

    /** What auth-init prints and device-register.py recomputes for a device public key. */
    fun deviceFingerprint(pubkey: String): String {
        checkName("pubkey", pubkey, "public key")
        return sha256Hex(pubkey).take(DEVICE_FINGERPRINT_LEN)
    }

    private fun sha256Hex(text: String): String =
        MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
}