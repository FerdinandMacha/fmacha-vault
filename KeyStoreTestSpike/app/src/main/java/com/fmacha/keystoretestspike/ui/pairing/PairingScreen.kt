package com.fmacha.keystoretestspike.ui.pairing

import android.content.Context
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.fmacha.keystoretestspike.PairingConfig
import com.fmacha.keystoretestspike.PairingParser
import com.fmacha.keystoretestspike.PairingStore
import com.fmacha.keystoretestspike.Refused
import com.fmacha.keystoretestspike.pairing.scan.PairingQrScanner
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun PairingScreen(keyStoreStatus: String, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val store = remember(context) { PairingStore(context.filesDir) }
    val scope = rememberCoroutineScope()
    var pairings by remember { mutableStateOf<List<PairingConfig>>(emptyList()) }
    var isScanning by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }

    suspend fun saveConfigText(text: String) {
        val config = withContext(Dispatchers.IO) { PairingParser.parse(text) }
        withContext(Dispatchers.IO) { store.add(config) }
        pairings = withContext(Dispatchers.IO) { store.list() }
        status = "Paired with ${config.hostLabel}."
        error = null
        isScanning = false
    }

    fun importConfig(uri: Uri) {
        scope.launch {
            error = null
            status = null
            try {
                val text = withContext(Dispatchers.IO) { readConfigText(context, uri) }
                saveConfigText(text)
            } catch (e: Refused) {
                error = e.message ?: "Pairing config refused."
            } catch (_: IOException) {
                error = "Could not read or store the pairing config."
            } catch (_: SecurityException) {
                error = "The selected config could not be accessed."
            }
        }
    }

    val configPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) importConfig(uri)
    }

    LaunchedEffect(store) {
        try {
            pairings = withContext(Dispatchers.IO) { store.list() }
        } catch (e: Refused) {
            error = "A saved pairing config is invalid: ${e.message}"
        } catch (_: IOException) {
            error = "Could not read saved pairing configs."
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("Authenticator")
        Text("Device key store: $keyStoreStatus")
        HorizontalDivider()
        Text("Paired servers")

        if (pairings.isEmpty()) {
            Text("No servers paired yet.")
        } else {
            pairings.forEach { config -> Text(config.hostLabel) }
        }

        if (isScanning) {
            PairingQrScanner(
                onScannedText = { text ->
                    isScanning = false
                    scope.launch {
                        error = null
                        status = null
                        try {
                            saveConfigText(text)
                        } catch (e: Refused) {
                            error = e.message ?: "Pairing config refused."
                        } catch (_: IOException) {
                            error = "Could not store the pairing config."
                        }
                    }
                },
                onFailure = {
                    isScanning = false
                    error = "QR scanning failed. Try again or import the config file."
                },
                onCancel = { isScanning = false },
                modifier = Modifier.fillMaxWidth(),
            )
        } else {
            Button(onClick = {
                error = null
                status = null
                isScanning = true
            }) {
                Text("Scan pairing QR code")
            }
            OutlinedButton(onClick = { configPicker.launch(arrayOf("*/*")) }) {
                Text("Import unlock.conf")
            }
        }

        status?.let { Text(it) }
        error?.let { Text(it) }
        Spacer(Modifier.height(8.dp))
    }
}

private fun readConfigText(context: Context, uri: Uri): String {
    val stream = context.contentResolver.openInputStream(uri)
        ?: throw IOException("Could not open selected pairing config")
    return stream.bufferedReader(Charsets.UTF_8).use { it.readText() }
}
