package com.fmacha.keyapprove.pairing

import com.fmacha.keyapprove.core.Protocol
import com.fmacha.keyapprove.core.Refused

/** Validated pairing settings imported from the server's unlock.conf. */
data class PairingConfig(
    val ntfy: String,
    val topic: String,
    val hostLabel: String,
    val deviceName: String? = null,
) {
    override fun toString(): String =
        "PairingConfig(ntfy=$ntfy, topic=<redacted>, hostLabel=$hostLabel, deviceName=$deviceName)"
}

object PairingParser {
    /** Parses unlock.conf text using the same key and value rules as the server's `pair` script. */
    fun parse(text: String): PairingConfig {
        var ntfy: String? = null
        var topic: String? = null
        var hostLabel: String? = null

        for (line in text.lineSequence()) {
            val separator = line.indexOf('=')
            if (separator < 0) continue

            val key = line.substring(0, separator)
            var value = line.substring(separator + 1)
            value = value.replace(Regex("[ \\t]+#.*$"), "")
                .trimEnd(' ', '\t', '\r')

            when (key) {
                "NTFY" -> ntfy = value
                "TOPIC" -> topic = value
                "HOST_LABEL" -> hostLabel = value
            }
        }

        val parsedNtfy = ntfy ?: throw Refused("Missing or invalid NTFY in pairing config")
        val parsedTopic = topic ?: throw Refused("Missing or invalid TOPIC in pairing config")
        val parsedLabel = hostLabel ?: throw Refused("Missing or invalid HOST_LABEL in pairing config")
        return validate(PairingConfig(parsedNtfy, parsedTopic, parsedLabel))
    }

    fun validate(config: PairingConfig): PairingConfig {
        if (!Protocol.isValidName("ntfy", config.ntfy)) {
            throw Refused("NTFY must be https://host[:port] with no path")
        }
        if (!Protocol.isValidName("topic", config.topic)) {
            throw Refused("TOPIC must be 8-100 letters, digits, or hyphens")
        }
        if (!Protocol.isValidName("label", config.hostLabel)) {
            throw Refused("HOST_LABEL must be 1-24 letters, digits, or hyphens")
        }
        config.deviceName?.let { deviceName ->
            if (!Protocol.isValidName("device", deviceName)) {
                throw Refused("Device name must be 1-31 lowercase letters, digits, or hyphens")
            }
        }
        return config
    }
}
