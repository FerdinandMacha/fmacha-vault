package com.fmacha.keyapprove.spike

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import kage.Age
import kage.crypto.x25519.X25519Identity
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.security.SecureRandom
import java.util.Base64

@RunWith(AndroidJUnit4::class)
class KageStep3Test {

    private val fixtureDir = File("/data/local/tmp/kage-spike")
    private val outputDir
        get() = InstrumentationRegistry.getInstrumentation().targetContext.cacheDir

    @Test
    fun generatesKeyAndEncryptsArmoredForFedoraVerification() {
        val fedoraRecipientLine = File(fixtureDir, "pubkey.txt").readText().trim()
        val boxKeyBytes = ByteArray(32).also { SecureRandom().nextBytes(it) }
        File(outputDir, "original-box-key.bin").writeBytes(boxKeyBytes)

        val generatedIdentity = X25519Identity.new()
        val generatedSecretText = generatedIdentity.encodeToString() + "\n"
        val generatedPublicKeyText = generatedIdentity.recipient().encodeToString() + "\n"

        File(outputDir, "kage-generated-secret.txt").writeText(generatedSecretText)
        File(outputDir, "kage-generated-pubkey.txt").writeText(generatedPublicKeyText)

        val recipients = Age.parseRecipients(fedoraRecipientLine.reader().buffered())
        val rawCiphertext = ByteArrayOutputStream().use { out ->
            Age.encryptStream(
                recipients,
                ByteArrayInputStream(boxKeyBytes),
                out
            )
            out.toByteArray()
        }

        val armoredText = armorAgeBytes(rawCiphertext)
        File(outputDir, "from-kage-armored.age").writeText(armoredText)

        assertTrue(armoredText.startsWith("-----BEGIN AGE ENCRYPTED FILE-----\n"))
    }

    private fun armorAgeBytes(bytes: ByteArray): String {
        val b64 = Base64.getEncoder().encodeToString(bytes)
        val lines = b64.chunked(64).joinToString("\n")
        return "-----BEGIN AGE ENCRYPTED FILE-----\n$lines\n-----END AGE ENCRYPTED FILE-----\n"
    }
}