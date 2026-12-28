package com.fmacha.keyapprove.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.fmacha.keyapprove.ui.theme.KeyApproveTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ApprovalContentTest {

    @get:Rule
    val rule = createComposeRule()

    private val state = mutableStateOf(ApprovalUiState())

    /** Shows the screen inside a scroll container, like MainActivity does. */
    private fun show(initial: ApprovalUiState, actions: ApprovalActions = ApprovalActions()) {
        state.value = initial
        rule.setContent {
            KeyApproveTheme {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    ApprovalContent(state = state.value, actions = actions, scanner = {})
                }
            }
        }
    }

    private fun ready(
        alerts: List<String> = emptyList(),
        secondsLeft: Long = 252,
        accepted: Boolean = false,
    ) = ApprovalUiState(
        step = ApprovalStep.Ready(
            ApprovalReview(
                server = SERVER,
                safe = SAFE,
                fingerprint = FINGERPRINT,
                alerts = alerts,
                expiresAtEpochSeconds = NOW + secondsLeft,
            ),
        ),
        safe = SAFE,
        alertsAccepted = accepted,
        nowEpochSeconds = NOW,
    )

    private val approve get() = rule.onNodeWithText("Approve (screen lock)")

    // ---- Entry

    @Test
    fun findRequestStaysDisabledUntilBothValuesAreTyped() {
        show(
            ApprovalUiState(),
            ApprovalActions(
                onSafeChanged = { state.value = state.value.copy(safe = it) },
                onFingerprintChanged = { state.value = state.value.copy(fingerprint = it) },
            ),
        )
        rule.onNodeWithText("Find request").performScrollTo().assertIsNotEnabled()

        rule.onNodeWithText("Safe").performTextInput("prod-vault")
        rule.onNodeWithText("Find request").assertIsNotEnabled()

        rule.onNodeWithText("Fingerprint").performTextInput("6c4e-0493-52c7-5f74")
        rule.onNodeWithText("Find request").assertIsEnabled()
    }

    @Test
    fun theScanButtonStartsScanning() {
        var scans = 0
        show(ApprovalUiState(), ApprovalActions(onScanRequested = { scans++ }))

        rule.onNodeWithText("Scan unlock QR code").performClick()

        assertEquals(1, scans)
    }

    // ---- Ready

    @Test
    fun readyShowsServerSafeAndTheWholeFingerprint() {
        show(ready())

        rule.onNodeWithText(SERVER).performScrollTo().assertIsDisplayed()
        rule.onNodeWithText(SAFE).performScrollTo().assertIsDisplayed()
        rule.onNodeWithText(FINGERPRINT).performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("Expires in 4:12 (by this clock)").assertIsDisplayed()
    }

    @Test
    fun withoutAlertsApproveIsEnabledAndDenyAndApproveReachTheirCallbacks() {
        var approved = 0
        var denied = 0
        show(ready(), ApprovalActions(onApprove = { approved++ }, onDeny = { denied++ }))

        approve.performScrollTo().assertIsEnabled().performClick()
        rule.onNodeWithText("Deny").performScrollTo().performClick()

        assertEquals(1, approved)
        assertEquals(1, denied)
    }

    @Test
    fun anAlertKeepsApproveDisabledUntilTheOwnerAcceptsIt() {
        show(
            ready(alerts = listOf(EXPIRED_ALERT), secondsLeft = -20),
            ApprovalActions(onAlertsAcceptedChanged = { state.value = state.value.copy(alertsAccepted = it) }),
        )
        rule.onNodeWithText("!!! Security alert").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText(EXPIRED_ALERT).assertIsDisplayed()
        rule.onNodeWithText("Expires in: already past").assertIsDisplayed()
        approve.performScrollTo().assertIsNotEnabled()

        rule.onNodeWithText(ACCEPT_ALERT).performScrollTo().performClick()
        approve.assertIsEnabled()

        rule.onNodeWithText(ACCEPT_ALERT).performClick()
        approve.assertIsNotEnabled()
    }

    // ---- other steps

    @Test
    fun releasingOffersNoButtons() {
        show(ApprovalUiState(step = ApprovalStep.Releasing))

        rule.onNodeWithText("Confirm with your screen lock. The reply is sent right after.").assertIsDisplayed()
        approve.assertDoesNotExist()
        rule.onNodeWithText("Deny").assertDoesNotExist()
    }

    @Test
    fun doneNamesTheSafeAndServerAndStartsANewRequest() {
        var newRequests = 0
        show(
            ApprovalUiState(step = ApprovalStep.Done(SAFE, SERVER)),
            ApprovalActions(onNewRequest = { newRequests++ }),
        )

        rule.onNodeWithText("Approved").assertIsDisplayed()
        rule.onNodeWithText("Reply sent for ‘$SAFE’ on ‘$SERVER’.").assertIsDisplayed()
        rule.onNodeWithText("New request").performScrollTo().performClick()

        assertEquals(1, newRequests)
    }

    @Test
    fun deniedSaysNoReplyWasSent() {
        show(ApprovalUiState(step = ApprovalStep.Denied(SAFE, SERVER)))

        rule.onNodeWithText("Request denied").assertIsDisplayed()
        rule.onNodeWithText(
            "No reply was sent for ‘$SAFE’ on ‘$SERVER’. The request remains pending until it expires.",
        ).assertIsDisplayed()
    }

    @Test
    fun anErrorIsShownBelowTheStep() {
        show(ApprovalUiState(error = "the request does not have the fingerprint you typed"))

        rule.onNodeWithText("the request does not have the fingerprint you typed")
            .performScrollTo()
            .assertIsDisplayed()
    }

    private companion object {
        const val NOW = 1_800_000_000L
        const val SERVER = "fedora-vault-01"
        const val SAFE = "fedora-prod-vault"
        const val FINGERPRINT = "6c4e-0493-52c7-5f74"
        const val ACCEPT_ALERT = "I understand and want to continue anyway"
        const val EXPIRED_ALERT =
            "the request looks expired by this phone's clock: the server has probably " +
                "stopped waiting, or the clocks differ"
    }
}
