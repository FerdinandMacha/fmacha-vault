package com.fmacha.keyapprove

import android.os.Bundle
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.fragment.app.FragmentActivity
import com.fmacha.keyapprove.core.Protocol
import com.fmacha.keyapprove.keys.PinGatedKeyVault
import com.fmacha.keyapprove.repository.DefaultEnrollmentRepository
import com.fmacha.keyapprove.repository.EnrollmentRepository
import com.fmacha.keyapprove.repository.DefaultPairingRepository
import com.fmacha.keyapprove.repository.PairingRepository
import com.fmacha.keyapprove.ui.ApprovalScreen
import com.fmacha.keyapprove.ui.EnrollmentScreen
import com.fmacha.keyapprove.ui.PairingScreen
import com.fmacha.keyapprove.ui.theme.KeyApproveTheme
import java.security.KeyPairGenerator
import java.security.spec.ECGenParameterSpec
import kotlinx.coroutines.flow.first

class MainActivity : FragmentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        val keyStoreStatus = probeX25519Keystore()
        val vault = PinGatedKeyVault(this)
        val enrollmentRepository: EnrollmentRepository = DefaultEnrollmentRepository(applicationContext)
        val pairingRepository: PairingRepository = DefaultPairingRepository(applicationContext)
        setContent {
            var deviceName by remember { mutableStateOf<String?>(null) }
            LaunchedEffect(Unit) {
                deviceName = enrollmentRepository.activeDeviceName.first()
                    ?.takeIf { Protocol.isValidName("device", it) }
            }
            KeyApproveTheme {
                Scaffold(modifier = Modifier.fillMaxSize()) { innerPadding ->
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(innerPadding)
                            .verticalScroll(rememberScrollState()),
                    ) {
                        EnrollmentScreen(
                            activity = this@MainActivity,
                            repository = enrollmentRepository,
                            onDeviceNameChanged = { deviceName = it },
                            modifier = Modifier.fillMaxWidth(),
                        )
                        HorizontalDivider()
                        PairingScreen(
                            keyStoreStatus = keyStoreStatus,
                            repository = pairingRepository,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        HorizontalDivider()
                        ApprovalScreen(
                            activity = this@MainActivity,
                            vault = vault,
                            device = deviceName ?: "(not enrolled)",
                            pairingRepository = pairingRepository,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            }
        }
    }

    private fun probeX25519Keystore(): String {
        val alias = "x25519_support_probe"
        return try {
            val keyPairGenerator = KeyPairGenerator.getInstance("XDH", "AndroidKeyStore")
            val spec = KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_AGREE_KEY)
                .setAlgorithmParameterSpec(ECGenParameterSpec("x25519"))
                .build()
            keyPairGenerator.initialize(spec)
            keyPairGenerator.generateKeyPair()
            "Supported: true"
        } catch (e: Exception) {
            "Supported: false (${e::class.simpleName}: ${e.message})"
        }
    }
}
