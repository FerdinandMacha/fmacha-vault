package com.fmacha.keyapprove.repository

import androidx.fragment.app.FragmentActivity
import com.fmacha.keyapprove.core.Protocol
import com.fmacha.keyapprove.keys.KeyVaultDataSource
import com.fmacha.keyapprove.keys.SecurityLevel
import kage.crypto.x25519.X25519Identity
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

interface EnrollmentRepository {
    val registrations: Flow<List<KeyRegistration>>
    val activeDeviceName: Flow<String?>

    fun probeSecurityLevel(vaultName: String, safeName: String): SecurityLevel

    suspend fun addRegistration(
        activity: FragmentActivity,
        vaultName: String,
        safeName: String,
        deviceName: String,
        acceptSoftwareFallback: Boolean,
    ): KeyRegistration

    suspend fun deleteRegistration(vaultName: String, safeName: String)
}

class DefaultEnrollmentRepository internal constructor(
    private val keyRepository: KeyRepository,
    private val keyVaultDataSource: KeyVaultDataSource,
) : EnrollmentRepository {
    constructor(context: android.content.Context) : this(
        DataStoreKeyRepository(context),
        com.fmacha.keyapprove.keys.AndroidKeyVaultDataSource(context),
    )

    private val registrationMutex = Mutex()

    override val registrations: Flow<List<KeyRegistration>> = keyRepository.registrations
    override val activeDeviceName: Flow<String?> = keyRepository.activeDeviceName

    override fun probeSecurityLevel(vaultName: String, safeName: String): SecurityLevel {
        val (normalizedVault, normalizedSafe) = validateVaultAndSafe(vaultName, safeName)
        return keyVaultDataSource.probeSecurityLevel(normalizedVault, normalizedSafe)
    }

    override suspend fun addRegistration(
        activity: FragmentActivity,
        vaultName: String,
        safeName: String,
        deviceName: String,
        acceptSoftwareFallback: Boolean,
    ): KeyRegistration = registrationMutex.withLock {
        val (normalizedVault, normalizedSafe) = validateVaultAndSafe(vaultName, safeName)
        val normalizedDeviceName = deviceName.trim().lowercase()
        Protocol.checkName("device", normalizedDeviceName, "Device name")

        if (keyRepository.findByVaultAndSafe(normalizedVault, normalizedSafe) != null) {
            throw DuplicateRegistrationException(RegistrationConflict.VAULT_AND_SAFE)
        }
        if (keyRepository.findByDeviceName(normalizedDeviceName) != null) {
            throw DuplicateRegistrationException(RegistrationConflict.DEVICE_NAME)
        }

        val identity = X25519Identity.new()
        val secret = identity.encodeToString().toByteArray(Charsets.UTF_8)
        val publicKey = identity.recipient().encodeToString()
        val securityLevel = try {
            keyVaultDataSource.enroll(
                activity = activity,
                vaultName = normalizedVault,
                safeName = normalizedSafe,
                secret = secret,
                publicKey = publicKey,
                acceptSoftwareFallback = acceptSoftwareFallback,
            )
        } finally {
            secret.fill(0)
        }

        val registration = KeyRegistration(
            vaultName = normalizedVault,
            safeName = normalizedSafe,
            deviceName = normalizedDeviceName,
            publicKey = publicKey,
            securityLevel = securityLevel,
        )
        try {
            withContext(NonCancellable) {
                keyRepository.addRegistration(registration)
            }
        } catch (failure: Exception) {
            withContext(NonCancellable) {
                try {
                    keyVaultDataSource.reset(normalizedVault, normalizedSafe)
                } catch (cleanupFailure: Exception) {
                    failure.addSuppressed(cleanupFailure)
                }
            }
            throw failure
        }
        registration
    }

    override suspend fun deleteRegistration(vaultName: String, safeName: String) {
        val (normalizedVault, normalizedSafe) = validateVaultAndSafe(vaultName, safeName)
        registrationMutex.withLock {
            if (keyRepository.findByVaultAndSafe(normalizedVault, normalizedSafe) == null) return
            keyVaultDataSource.reset(normalizedVault, normalizedSafe)
            keyRepository.deleteRegistration(normalizedVault, normalizedSafe)
        }
    }

    private fun validateVaultAndSafe(vaultName: String, safeName: String): Pair<String, String> {
        val normalizedVault = vaultName.trim()
        require(normalizedVault.isNotEmpty()) { "Vault name is required." }
        val normalizedSafe = safeName.trim()
        Protocol.checkName("safe", normalizedSafe, "Safe name")
        return normalizedVault to normalizedSafe
    }
}
