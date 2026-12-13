package com.fmacha.keystoretestspike

import android.os.Bundle
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Scaffold
import androidx.compose.ui.Modifier
import com.fmacha.keystoretestspike.ui.pairing.PairingScreen
import com.fmacha.keystoretestspike.ui.theme.KeyStoreTestSpikeTheme
import java.security.KeyPairGenerator
import java.security.spec.ECGenParameterSpec

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        val keyStoreStatus = probeX25519Keystore()
        setContent {
            KeyStoreTestSpikeTheme {
                Scaffold(modifier = Modifier.fillMaxSize()) { innerPadding ->
                    PairingScreen(
                        keyStoreStatus = keyStoreStatus,
                        modifier = Modifier.padding(innerPadding),
                    )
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
