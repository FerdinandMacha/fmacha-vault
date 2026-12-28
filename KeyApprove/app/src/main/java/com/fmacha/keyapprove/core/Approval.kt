package com.fmacha.keyapprove.core

import androidx.fragment.app.FragmentActivity
import com.fmacha.keyapprove.keys.PinGatedKeyVault
import com.fmacha.keyapprove.pairing.PairingConfig
import com.fmacha.keyapprove.transport.MessageTopic
import com.fmacha.keyapprove.transport.NtfyTransport
import com.fmacha.keyapprove.transport.TransportException
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.OutputStream
import java.util.Base64
import kage.Age
import kage.crypto.x25519.X25519Identity
import kage.crypto.x25519.X25519Recipient

/** A request that passed every check and is waiting for the owner's decision. */
class PreparedApproval(
    val request: ApprovalRequest,
    val device: String,
    val slot: ByteArray,
    val alerts: List<String>,
) {
    val fingerprint: String get() = Protocol.showFingerprint(Protocol.fingerprint(request))

    fun secondsLeft(nowSeconds: Long = System.currentTimeMillis() / 1000): Long = request.exp - nowSeconds
}

/** What gets published: the armored ciphertext as the message body, the request id as the tag. */
data class ReplyMessage(val body: String, val tag: String)

/** Holds a secret in an array we can zero. A ByteArrayOutputStream could not be wiped. */
class SecretSink(private val capacity: Int) : OutputStream() {
    private val buffer = ByteArray(capacity)
    var size = 0
        private set

    override fun write(b: Int) {
        ensureRoom(1)
        buffer[size++] = b.toByte()
    }

    override fun write(b: ByteArray, off: Int, len: Int) {
        ensureRoom(len)
        b.copyInto(buffer, size, off, off + len)
        size += len
    }

    private fun ensureRoom(count: Int) {
        if (size + count > capacity) throw IOException("secret is larger than $capacity bytes")
    }

    fun asInputStream() = ByteArrayInputStream(buffer, 0, size)

    fun wipe() {
        buffer.fill(0)
        size = 0
    }
}

object Approval {
    private const val INTRUSION = "Treat this as a possible intrusion: consider rotating the topic."
    private const val MAX_SECRET_BYTES = 256

    /**
     * Mirrors approve.py for one message: the two values the owner typed from the vault terminal
     * select the request, and anything that does not fit is refused as a possible intrusion.
     */
    fun prepare(
        message: String,
        pairedLabels: Set<String>,
        typedSafe: String,
        typedFingerprint: String,
        device: String,
        nowSeconds: Long = System.currentTimeMillis() / 1000,
    ): PreparedApproval {
        Protocol.checkName("device", device, "device name")
        val safe = Protocol.checkName("safe", typedSafe, "safe name")
        val typed = Protocol.normalizeFingerprint(typedFingerprint)
        if (!Protocol.isValidTypedFingerprint(typed)) {
            throw Refused("fingerprint '${typedFingerprint.take(40)}' is not 16 hex characters")
        }

        val req = try {
            Protocol.parseRequest(message)
        } catch (e: Refused) {
            throw Refused("the latest message is not a valid request (already answered, junk or attack): ${e.message}. $INTRUSION")
        }
        if (req.server !in pairedLabels) {
            throw Refused("the request comes from server '${req.server}', which this phone is not paired with. $INTRUSION")
        }
        if (Protocol.fingerprint(req) != typed) {
            throw Refused("the request does not have the fingerprint you typed (stale, substituted or mistyped). $INTRUSION")
        }
        if (req.safe != safe) {
            throw Refused("the request is for safe '${req.safe}', you named '$safe': the two values come from different requests. $INTRUSION")
        }

        val alerts = if (req.exp <= nowSeconds) {
            listOf("the request looks expired by this phone's clock: the server has probably stopped waiting, or the clocks differ")
        } else {
            emptyList()
        }
        return PreparedApproval(req, device, ownSlot(req, device), alerts)
    }

    /** The request the owner meant, and the pairing whose topic it came from (the reply goes back there). */
    class Selection(val prepared: PreparedApproval, val pairing: PairingConfig)

    /**
     * One look at the latest message of every paired topic. The owner's typed fingerprint selects
     * the request; the owner never picks by eye. [deviceName] is the name of this phone's enrolled
     * key: it picks this device's slot in the request. Blocks on the network, so call it off the
     * main thread.
     */
    fun prepareFromTopics(
        pairings: List<PairingConfig>,
        deviceName: String,
        typedSafe: String,
        typedFingerprint: String,
        nowSeconds: Long = System.currentTimeMillis() / 1000,
        topicFor: (PairingConfig) -> MessageTopic = { NtfyTransport(it.ntfy, it.topic) },
    ): Selection {
        if (pairings.isEmpty()) throw Refused("no paired server: pair this phone with a vault first")
        Protocol.checkName("device", deviceName, "device name")
        Protocol.checkName("safe", typedSafe, "safe name")
        val typed = Protocol.normalizeFingerprint(typedFingerprint)
        if (!Protocol.isValidTypedFingerprint(typed)) {
            throw Refused("fingerprint '${typedFingerprint.take(40)}' is not 16 hex characters")
        }

        val found = mutableListOf<Triple<ApprovalRequest, String, PairingConfig>>()
        var withoutRequest = 0
        for (pairing in pairings) {
            val events = try {
                topicFor(pairing).poll("latest")
            } catch (e: TransportException) {
                throw Refused("cannot read the topic of server '${pairing.hostLabel}' (${e.message})")
            }
            val message = events.lastOrNull()?.message
            val request = message?.let { runCatching { Protocol.parseRequest(it) }.getOrNull() }
            if (message != null && request != null && request.server == pairing.hostLabel) {
                found += Triple(request, message, pairing)
            } else {
                withoutRequest++
            }
        }

        val match = found.firstOrNull { Protocol.fingerprint(it.first) == typed }
        if (match == null) {
            if (found.isEmpty()) {
                throw Refused("the latest message on every paired topic is not a valid request (already answered, junk or attack). $INTRUSION")
            }
            throw Refused(
                "${found.size} valid request(s) found ($withoutRequest topic(s) without one), but none has " +
                        "the fingerprint you typed (stale, substituted or mistyped). $INTRUSION"
            )
        }
        val (_, message, pairing) = match
        return Selection(
            prepare(message, setOf(pairing.hostLabel), typedSafe, typedFingerprint, deviceName, nowSeconds),
            pairing,
        )
    }

    /** Publishes the reply, tagged with the request id. Blocks on the network. */
    fun publishReply(topic: MessageTopic, reply: ReplyMessage) {
        try {
            topic.publish(reply.body, reply.tag)
        } catch (e: TransportException) {
            throw Refused("publishing the reply failed (${e.message}); check the vault terminal before approving again")
        }
    }

    private fun ownSlot(req: ApprovalRequest, device: String): ByteArray {
        val encoded = req.slots[device] ?: throw Refused(
            "this request has no slot for this device ('$device'); it has slots for ${req.slots.keys.sorted().take(10)}"
        )
        if (encoded.length % 4 != 0) throw Refused("this device's slot is not valid base64")
        return try {
            Base64.getDecoder().decode(encoded)
        } catch (e: IllegalArgumentException) {
            throw Refused("this device's slot is not valid base64")
        }
    }

    /** Opens the slot with the device identity and re-encrypts the password to the one-time lockbox. */
    fun release(prepared: PreparedApproval, identity: X25519Identity): ReplyMessage {
        val password = SecretSink(MAX_SECRET_BYTES)
        try {
            try {
                Age.decryptStream(listOf(identity), ByteArrayInputStream(prepared.slot), password)
            } catch (e: Exception) {
                throw Refused("this device's key cannot open its slot in the request (${e.javaClass.simpleName})")
            }
            if (password.size == 0) throw Refused("the slot holds an empty password")

            val armored = ByteArrayOutputStream()
            try {
                val lockbox = X25519Recipient.decode(prepared.request.box)
                Age.encryptStream(listOf(lockbox), password.asInputStream(), armored, generateArmor = true)
            } catch (e: Exception) {
                throw Refused("could not encrypt the reply to the lockbox (${e.javaClass.simpleName})")
            }
            return ReplyMessage(String(armored.toByteArray(), Charsets.US_ASCII), prepared.request.id)
        } finally {
            password.wipe()
        }
    }

    /**
     * The owner's "yes" is the screen-lock prompt itself. The device key exists in memory only
     * inside the vault's callback. A Refused raised inside it reaches onResult wrapped in a
     * KeyVaultException.Failed whose cause is the Refused.
     */
    fun approve(
        activity: FragmentActivity,
        vault: PinGatedKeyVault,
        prepared: PreparedApproval,
        alertsAccepted: Boolean,
        onResult: (Result<ReplyMessage>) -> Unit,
    ) {
        if (prepared.alerts.isNotEmpty() && !alertsAccepted) {
            return onResult(Result.failure(Refused("aborted by owner: the alerts were not accepted")))
        }
        vault.useSecret(
            activity,
            "Approve unlock",
            "Release safe '${prepared.request.safe}' to server '${prepared.request.server}'",
            { secret -> release(prepared, X25519Identity.decode(String(secret, Charsets.UTF_8))) },
            onResult,
        )
    }
}