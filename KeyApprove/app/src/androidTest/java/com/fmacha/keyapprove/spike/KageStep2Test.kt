package com.fmacha.keyapprove.spike

import androidx.test.ext.junit.runners.AndroidJUnit4
import kage.Age
import kage.Identity
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File

@RunWith(AndroidJUnit4::class)
class KageStep2Test {

    private val fixtureDir = File("/data/local/tmp/kage-spike")

    private fun readIdentityFile(file: File): Identity =
        file.bufferedReader(Charsets.UTF_8).use { reader ->
            Age.parseIdentities(reader).first()
        }

    private fun decryptBytes(ciphertext: ByteArray, identity: Identity): ByteArray {
        val out = ByteArrayOutputStream()
        Age.decryptStream(listOf(identity), ByteArrayInputStream(ciphertext), out)
        return out.toByteArray()
    }

    @Test
    fun decrypts_44_byte_binary_slot_and_244_byte_vault_slot() {
        val identity = readIdentityFile(File(fixtureDir, "test-identity.txt"))
        val expected44 = File(fixtureDir, "secret44.bin").readBytes()
        assertEquals(44, expected44.size)

        val slot44Ciphertext = File(fixtureDir, "slot44.age").readBytes()
        val actual44 = decryptBytes(slot44Ciphertext, identity)
        assertArrayEquals(expected44, actual44)

        val vault244Ciphertext = File(fixtureDir, "vault244.slot").readBytes()
        assertEquals(244, vault244Ciphertext.size)
        val actual244 = decryptBytes(vault244Ciphertext, identity)
        // Assert expected plaintext length/content for your real vault slot
        assert(actual244.isNotEmpty())
    }

    @Test
    fun decrypts_armored_lf_and_crlf_with_trailing_newline() {
        val identity = readIdentityFile(File(fixtureDir, "test-identity.txt"))
        val expected44 = File(fixtureDir, "secret44.bin").readBytes()

        val armoredLf = File(fixtureDir, "armored44.age").readBytes()
        assertArrayEquals(expected44, decryptBytes(armoredLf, identity))

        val armoredCrlf = File(fixtureDir, "armored44_crlf.age").readBytes()
        assertArrayEquals(expected44, decryptBytes(armoredCrlf, identity))
    }

    @Test
    fun fails_cleanly_on_junk_and_wrong_key() {
        val rightIdentity = readIdentityFile(File(fixtureDir, "test-identity.txt"))
        val slot44Ciphertext = File(fixtureDir, "slot44.age").readBytes()

        // 1. Random/truncated/non-age junk
        val junkCases = listOf(
            ByteArray(0),
            "not an age file\n".toByteArray(Charsets.UTF_8),
            slot44Ciphertext.copyOf(slot44Ciphertext.size / 2),
            slot44Ciphertext.copyOf().also { it[it.lastIndex] = (it[it.lastIndex].toInt() xor 0xFF).toByte() }
        )
        for (junk in junkCases) {
            try {
                decryptBytes(junk, rightIdentity)
                fail("Expected clean failure for junk input")
            } catch (_: Exception) {
                // Expected controlled failure (not an uncaught process crash)
            }
        }

        // 2. Valid age ciphertext decrypted with a different keypair
        // Generate a second identity via age-keygen on Fedora, push as wrong-identity.txt, and test
        val wrongIdentityFile = File(fixtureDir, "wrong-identity.txt")
        if (wrongIdentityFile.exists()) {
            val wrongIdentity = readIdentityFile(wrongIdentityFile)
            try {
                decryptBytes(slot44Ciphertext, wrongIdentity)
                fail("Expected failure when decrypting with wrong key")
            } catch (_: Exception) {
                // Expected controlled failure
            }
        }
    }
}