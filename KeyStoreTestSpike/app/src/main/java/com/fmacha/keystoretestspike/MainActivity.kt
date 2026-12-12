package com.fmacha.keystoretestspike

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import com.fmacha.keystoretestspike.ui.theme.KeyStoreTestSpikeTheme

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Log
import java.security.KeyPairGenerator
import java.security.spec.ECGenParameterSpec

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        val probeResult = probeX25519Keystore()

        setContent {
            KeyStoreTestSpikeTheme {
                Scaffold(modifier = Modifier.fillMaxSize()) { innerPadding ->
                    Greeting(
                        message = probeResult,
                        modifier = Modifier.padding(innerPadding)
                    )
                }
            }
        }
    }

    private fun probeX25519Keystore(): String {
        val alias = "x25519_support_probe"
        return try {
            val kpg = KeyPairGenerator.getInstance("XDH", "AndroidKeyStore")
            val spec = KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_AGREE_KEY)
                .setAlgorithmParameterSpec(ECGenParameterSpec("x25519"))
                .build()
            kpg.initialize(spec)
            kpg.generateKeyPair()
            "Supported: true"
        } catch (e: Exception) {
            "Supported: false (${e::class.simpleName}: ${e.message})"
        }
    }
}

@Composable
fun Greeting(message: String, modifier: Modifier = Modifier) {
    Text(
        text = message,
        modifier = modifier
    )
}

@Preview(showBackground = true)
@Composable
fun GreetingPreview() {
    KeyStoreTestSpikeTheme {
        Greeting(message = "Supported: false (NoSuchAlgorithmException: ...)")
    }
}