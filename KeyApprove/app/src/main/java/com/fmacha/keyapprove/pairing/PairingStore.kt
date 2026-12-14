package com.fmacha.keyapprove.pairing

import com.fmacha.keyapprove.core.Protocol
import com.fmacha.keyapprove.core.Refused
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.UUID

/** Stores paired servers beneath the app-private files directory. */
class PairingStore(filesDir: File) {
    private val pairingsDir = File(filesDir, "pairings")

    @Throws(IOException::class, Refused::class)
    fun add(config: PairingConfig): PairingConfig = synchronized(addLock) {
        PairingParser.validate(config)
        val existing = list()

        if (existing.any { it.hostLabel == config.hostLabel }) {
            throw Refused("A server labelled '${config.hostLabel}' is already paired")
        }
        val topicOwner = existing.firstOrNull { it.topic == config.topic }
        if (topicOwner != null) {
            throw Refused("This TOPIC is already paired as '${topicOwner.hostLabel}'")
        }

        ensureDirectory()
        val target = File(pairingsDir, "${config.hostLabel}.conf")
        if (target.exists()) {
            throw Refused("A server labelled '${config.hostLabel}' is already paired")
        }

        val temporary = File(pairingsDir, ".${UUID.randomUUID()}.tmp")
        try {
            temporary.writeText(config.toUnlockConf(), Charsets.UTF_8)
            Files.move(temporary.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE)
        } catch (e: IOException) {
            Files.deleteIfExists(temporary.toPath())
            throw e
        }
        config
    }

    @Throws(IOException::class, Refused::class)
    fun list(): List<PairingConfig> {
        if (!pairingsDir.exists()) return emptyList()
        val files = pairingsDir.listFiles()
            ?: throw IOException("Could not read the app's pairing storage")
        return files.asSequence()
            .filter { it.isFile && it.extension == "conf" }
            .sortedBy { it.name }
            .map { PairingParser.parse(it.readText(Charsets.UTF_8)) }
            .toList()
    }

    @Throws(IOException::class, Refused::class)
    fun findByLabel(hostLabel: String): PairingConfig? {
        if (!Protocol.isValidName("label", hostLabel)) {
            throw Refused("HOST_LABEL is invalid")
        }
        return list().firstOrNull { it.hostLabel == hostLabel }
    }

    private fun ensureDirectory() {
        if (!pairingsDir.isDirectory && !pairingsDir.mkdirs() && !pairingsDir.isDirectory) {
            throw IOException("Could not create the app's pairing storage")
        }
    }

    private fun PairingConfig.toUnlockConf(): String =
        "NTFY=$ntfy\nTOPIC=$topic\nHOST_LABEL=$hostLabel\n"

    private companion object {
        val addLock = Any()
    }
}
