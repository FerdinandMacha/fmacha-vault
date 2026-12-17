package com.fmacha.keyapprove

import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.fmacha.keyapprove.core.DefaultApprovalWorkflow
import com.fmacha.keyapprove.keys.PinGatedKeyVault
import com.fmacha.keyapprove.keys.SecurityLevel
import com.fmacha.keyapprove.repository.DefaultEnrollmentRepository
import com.fmacha.keyapprove.repository.DefaultPairingRepository
import com.fmacha.keyapprove.repository.EnrollmentRepository
import com.fmacha.keyapprove.repository.PairingRepository
import com.fmacha.keyapprove.pairing.AndroidPairingConfigReader
import com.fmacha.keyapprove.ui.ApprovalScreen
import com.fmacha.keyapprove.ui.ApprovalViewModel
import com.fmacha.keyapprove.ui.EnrollmentScreen
import com.fmacha.keyapprove.ui.EnrollmentViewModel
import com.fmacha.keyapprove.ui.PairingScreen
import com.fmacha.keyapprove.ui.PairingViewModel
import com.fmacha.keyapprove.ui.theme.KeyApproveTheme
import kotlinx.coroutines.launch

private val destinations = listOf("Register", "Pair", "Approve")

class MainActivity : FragmentActivity() {
    @OptIn(ExperimentalMaterial3Api::class)
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        val appContext = applicationContext
        val enrollmentRepository: EnrollmentRepository = DefaultEnrollmentRepository(appContext)
        val mainViewModel = ViewModelProvider(
            this,
            MainViewModel.Factory(enrollmentRepository) { PinGatedKeyVault(appContext) },
        )[MainViewModel::class.java]
        val enrollmentViewModel = ViewModelProvider(
            this,
            EnrollmentViewModel.Factory(enrollmentRepository),
        )[EnrollmentViewModel::class.java]
        val pairingRepository: PairingRepository = DefaultPairingRepository(appContext)
        val approvalViewModel = ViewModelProvider(
            this,
            ApprovalViewModel.Factory(pairingRepository, DefaultApprovalWorkflow()),
        )[ApprovalViewModel::class.java]
        val pairingViewModel = ViewModelProvider(
            this,
            PairingViewModel.Factory(
                pairingRepository,
                AndroidPairingConfigReader(appContext),
            ),
        )[PairingViewModel::class.java]
        setContent {
            val mainUiState by mainViewModel.uiState.collectAsStateWithLifecycle()
            val vault by mainViewModel.keyVault.collectAsStateWithLifecycle()
            val keyStoreStatus = when (val status = mainUiState.keyStoreStatus) {
                KeyStoreStatus.Checking -> "Checking…"
                KeyStoreStatus.ScreenLockRequired -> "Screen lock not set"
                is KeyStoreStatus.Available -> when (status.level) {
                    SecurityLevel.STRONGBOX -> "StrongBox available"
                    SecurityLevel.TRUSTED_ENVIRONMENT -> "TEE available"
                    SecurityLevel.SOFTWARE -> "Software only"
                }
                is KeyStoreStatus.Unavailable -> "Unavailable"
            }
            val keyStoreStatusError =
                (mainUiState.keyStoreStatus as? KeyStoreStatus.Unavailable)?.message
            KeyApproveTheme {
                val pagerState = rememberPagerState(
                    initialPage = 2,
                    pageCount = { destinations.size },
                )
                val coroutineScope = rememberCoroutineScope()
                Scaffold(
                    modifier = Modifier.fillMaxSize(),
                    topBar = {
                        TopAppBar(
                            title = {
                                Column {
                                    Text("fmacha-vault")
                                    Text(
                                        "Android Authenticator",
                                        style = MaterialTheme.typography.bodySmall,
                                    )
                                    Text(
                                        "Key backing capability: $keyStoreStatus",
                                        style = MaterialTheme.typography.bodySmall,
                                    )
                                    keyStoreStatusError?.let {
                                        Text(it, style = MaterialTheme.typography.bodySmall)
                                    }
                                    mainUiState.activeDeviceError?.let {
                                        Text(it, style = MaterialTheme.typography.bodySmall)
                                    }
                                }
                            },
                        )
                    },
                    bottomBar = {
                        NavigationBar {
                            destinations.forEachIndexed { index, destination ->
                                NavigationBarItem(
                                    selected = pagerState.currentPage == index,
                                    onClick = {
                                        coroutineScope.launch { pagerState.animateScrollToPage(index) }
                                    },
                                    icon = { Text(destination.take(1)) },
                                    label = { Text(destination) },
                                )
                            }
                        }
                    },
                ) { innerPadding ->
                    HorizontalPager(
                        state = pagerState,
                        modifier = Modifier.fillMaxSize().padding(innerPadding),
                        beyondViewportPageCount = 0,
                    ) { page ->
                        when (page) {
                            0 -> EnrollmentScreen(
                                activity = this@MainActivity,
                                viewModel = enrollmentViewModel,
                                modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
                            )
                            1 -> PairingScreen(
                                viewModel = pairingViewModel,
                                modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
                                isActive = pagerState.currentPage == 1,
                            )
                            2 -> {
                                val readyVault = vault
                                if (readyVault == null) {
                                    KeyVaultInitializationContent(
                                        status = mainUiState.keyStoreStatus,
                                        modifier = Modifier.fillMaxSize(),
                                    )
                                } else {
                                    ApprovalScreen(
                                        activity = this@MainActivity,
                                        vault = readyVault,
                                        device = mainUiState.activeDeviceName ?: "(not enrolled)",
                                        viewModel = approvalViewModel,
                                        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
                                        isActive = pagerState.currentPage == 2,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

}

@Composable
private fun KeyVaultInitializationContent(
    status: KeyStoreStatus,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
    ) {
        when (status) {
            KeyStoreStatus.Checking -> {
                CircularProgressIndicator()
                Text("Loading secure storage…")
            }
            KeyStoreStatus.ScreenLockRequired -> Text("Set a screen lock to use secure storage.")
            is KeyStoreStatus.Available -> Text("Secure storage is not ready yet.")
            is KeyStoreStatus.Unavailable -> Text(status.message ?: "Secure storage is unavailable.")
        }
    }
}
