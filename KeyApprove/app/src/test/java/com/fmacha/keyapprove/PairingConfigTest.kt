package com.fmacha.keyapprove

import com.fmacha.keyapprove.core.Protocol
import com.fmacha.keyapprove.core.Refused
import com.fmacha.keyapprove.pairing.PairingConfig
import com.fmacha.keyapprove.pairing.PairingParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Test

class PairingConfigTest {
    @Test
    fun parsesRequiredFieldsAndUsesLastOccurrenceLikePairScript() {
        val config = PairingParser.parse(
            """
            # ignored comment
            NTFY=https://old.example
            TOPIC=old-topic-123
            HOST_LABEL=old
            NTFY=https://ntfy.example:443   # inline comment
            TOPIC=Topic-1234
            HOST_LABEL=Main-Server
            """.trimIndent(),
        )

        assertEquals("https://ntfy.example:443", config.ntfy)
        assertEquals("Topic-1234", config.topic)
        assertEquals("Main-Server", config.hostLabel)
    }

    @Test
    fun ignoresKeysWithLeadingWhitespaceAndDoesNotTrimValuePrefix() {
        assertThrows(Refused::class.java) {
            PairingParser.parse(
                " NTFY=https://ntfy.example\nTOPIC=topic-1234\nHOST_LABEL=main",
            )
        }
        assertThrows(Refused::class.java) {
            PairingParser.parse(
                "NTFY=https://ntfy.example\nTOPIC= topic-1234\nHOST_LABEL=main",
            )
        }
    }

    @Test
    fun validationErrorNeverContainsTheTopicValue() {
        val secretTopic = "bad_topic-1234"
        assertFalse(Protocol.isValidName("topic", secretTopic))
        val error = assertThrows(Refused::class.java) {
            PairingParser.parse(
                "NTFY=https://ntfy.example\nTOPIC=$secretTopic\nHOST_LABEL=main",
            )
        }

        assertFalse(error.message.orEmpty().contains(secretTopic))
    }

    @Test
    fun rejectsInvalidNtfyHostAndServerLabel() {
        assertThrows(Refused::class.java) {
            PairingParser.parse("NTFY=http://ntfy.example\nTOPIC=topic-1234\nHOST_LABEL=main")
        }
        assertThrows(Refused::class.java) {
            PairingParser.parse("NTFY=https://ntfy.example\nTOPIC=topic-1234\nHOST_LABEL=bad_label")
        }
    }

    @Test
    fun configToStringRedactsTopic() {
        val config = config("main", "topic-1234")

        assertFalse(config.toString().contains(config.topic))
    }

    private fun config(label: String, topic: String): PairingConfig =
        PairingParser.parse(
            "NTFY=https://ntfy.example\nTOPIC=$topic\nHOST_LABEL=$label\n",
        )
}
