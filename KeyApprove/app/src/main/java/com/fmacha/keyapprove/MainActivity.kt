package com.fmacha.keyapprove

import android.os.Build
import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.fmacha.keyapprove.core.DefaultApprovalWorkflow
import com.fmacha.keyapprove.keys.PinGatedKeyVault
import com.fmacha.keyapprove.repository.DefaultEnrollmentRepository
import com.fmacha.keyapprove.repository.DefaultPairingRepository
import com.fmacha.keyapprove.repository.EnrollmentRepository
import com.fmacha.keyapprove.repository.PairingRepository
import com.fmacha.keyapprove.pairing.AndroidPairingConfigReader
import com.fmacha.keyapprove.ui.ApprovalScreen
import com.fmacha.keyapprove.ui.ApprovalStep
import com.fmacha.keyapprove.ui.ApprovalViewModel
import com.fmacha.keyapprove.ui.BusyCard
import com.fmacha.keyapprove.ui.CenteredMessageCard
import com.fmacha.keyapprove.ui.EnrollmentScreen
import com.fmacha.keyapprove.ui.EnrollmentUiState
import com.fmacha.keyapprove.ui.EnrollmentViewModel
import com.fmacha.keyapprove.ui.defaultDeviceNameFromModel
import com.fmacha.keyapprove.ui.PairingScreen
import com.fmacha.keyapprove.ui.PairingUiState
import com.fmacha.keyapprove.ui.PairingViewModel
import com.fmacha.keyapprove.ui.theme.KeyApproveTheme
import kotlinx.coroutines.launch

class MainActivity : FragmentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        val appContext = applicationContext

        val enrollmentRepository: EnrollmentRepository = DefaultEnrollmentRepository(appContext)

        val mainViewModel = ViewModelProvider(
            this,
            MainViewModel.Factory { PinGatedKeyVault(appContext) },
        )[MainViewModel::class.java]

        val enrollmentViewModel = ViewModelProvider(
            this,
            EnrollmentViewModel.Factory(
                repository = enrollmentRepository,
                defaultDeviceName = defaultDeviceNameFromModel(Build.MODEL),
            ),
        )[EnrollmentViewModel::class.java]

        val pairingRepository: PairingRepository = DefaultPairingRepository(appContext)

        val approvalViewModel = ViewModelProvider(
            this,
            ApprovalViewModel.Factory(
                pairingRepository,
                enrollmentRepository.sharedKey,
                DefaultApprovalWorkflow(),
            ),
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
            val approvalState by approvalViewModel.uiState.collectAsStateWithLifecycle()
            val pairingState by pairingViewModel.uiState.collectAsStateWithLifecycle()
            val enrollmentState by enrollmentViewModel.uiState.collectAsStateWithLifecycle()

            KeyApproveTheme {
                val pagerState = rememberPagerState(
                    initialPage = AppPages.APPROVE,
                    pageCount = { AppPages.COUNT },
                )
                val coroutineScope = rememberCoroutineScope()

                val headerContent = appHeaderContent(
                    currentPage = pagerState.currentPage,
                    approvalStep = approvalState.step,
                    pairingState = pairingState,
                    enrollmentState = enrollmentState,
                )

                Scaffold(
                    modifier = Modifier.fillMaxSize(),
                    topBar = { AppHeader(content = headerContent) },
                    bottomBar = {
                        AppBottomBar(
                            currentPage = pagerState.currentPage,
                            onSelectPage = { page ->
                                coroutineScope.launch { pagerState.animateScrollToPage(page) }
                            },
                        )
                    },
                ) { innerPadding ->
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(innerPadding),
                    ) {
                        HorizontalPager(
                            state = pagerState,
                            modifier = Modifier.weight(1f),
                            beyondViewportPageCount = 0,
                        ) { page ->
                            when (page) {
                                AppPages.APPROVE -> {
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
                                            viewModel = approvalViewModel,
                                            modifier = Modifier
                                                .fillMaxSize()
                                                .verticalScroll(rememberScrollState()),
                                            isActive = pagerState.currentPage == AppPages.APPROVE,
                                        )
                                    }
                                }

                                AppPages.SERVERS -> PairingScreen(
                                    viewModel = pairingViewModel,
                                    enrollmentState = enrollmentState,
                                    onGoToEnrollment = {
                                        coroutineScope.launch {
                                            pagerState.animateScrollToPage(AppPages.ENROLLMENT)
                                        }
                                    },
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .verticalScroll(rememberScrollState()),
                                    isActive = pagerState.currentPage == AppPages.SERVERS,
                                )

                                AppPages.ENROLLMENT -> EnrollmentScreen(
                                    activity = this@MainActivity,
                                    viewModel = enrollmentViewModel,
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .verticalScroll(rememberScrollState()),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun appHeaderContent(
    currentPage: Int,
    approvalStep: ApprovalStep,
    pairingState: PairingUiState,
    enrollmentState: EnrollmentUiState,
): AppHeaderContent = when (currentPage) {
    AppPages.APPROVE -> {
        val terminalStage = if (approvalStep is ApprovalStep.Denied) "Denied" else "Done"

        val selectedStage = when (approvalStep) {
            ApprovalStep.Entry, ApprovalStep.Looking -> "Entry"
            is ApprovalStep.Ready, ApprovalStep.Releasing -> "Ready"
            is ApprovalStep.Done -> "Done"
            is ApprovalStep.Denied -> "Denied"
        }

        AppHeaderContent(
            subtitle = "Approve unlock",
            stages = listOf("Entry", "Ready", terminalStage),
            selectedStage = selectedStage,
        )
    }

    AppPages.SERVERS -> AppHeaderContent(
        subtitle = "Paired servers",
        badge = when {
            pairingState.isLoadingPairings || enrollmentState.isLoadingSharedKey -> null
            pairingState.error != null -> AppHeaderBadge(
                label = "Error",
                tone = AppHeaderBadgeTone.Error,
            )
            pairingState.pairings.isEmpty() -> AppHeaderBadge(
                label = "Not paired",
                tone = AppHeaderBadgeTone.Error,
            )
            else -> AppHeaderBadge(
                label = "Paired",
                tone = AppHeaderBadgeTone.Success,
            )
        },
    )

    AppPages.ENROLLMENT -> AppHeaderContent(
        subtitle = "Authenticator enrollment",
        badge = when {
            enrollmentState.isLoadingSharedKey || enrollmentState.error != null -> null
            enrollmentState.sharedKey == null -> AppHeaderBadge(
                label = "Not enrolled",
                tone = AppHeaderBadgeTone.Error,
            )
            else -> AppHeaderBadge(
                label = "Enrolled",
                tone = AppHeaderBadgeTone.Success,
            )
        },
    )

    else -> error("Unknown app page: $currentPage")
}

@Composable
private fun KeyVaultInitializationContent(
    status: KeyStoreStatus,
    modifier: Modifier = Modifier,
) {
    val colorScheme = MaterialTheme.colorScheme
    Column(
        modifier = modifier
            .background(colorScheme.surface)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        when (status) {
            KeyStoreStatus.Checking -> BusyCard("Loading secure storage…")

            KeyStoreStatus.ScreenLockRequired -> CenteredMessageCard(
                icon = R.drawable.ic_error,
                iconBackground = colorScheme.errorContainer,
                iconTint = colorScheme.onErrorContainer,
                title = "Screen lock required",
                message = "Set a screen lock to use secure storage.",
            )

            is KeyStoreStatus.Available -> BusyCard("Secure storage is not ready yet.")

            is KeyStoreStatus.Unavailable -> CenteredMessageCard(
                icon = R.drawable.ic_error,
                iconBackground = colorScheme.errorContainer,
                iconTint = colorScheme.onErrorContainer,
                title = "Secure storage unavailable",
                message = status.message ?: "Secure storage is unavailable.",
            )
        }
    }
}