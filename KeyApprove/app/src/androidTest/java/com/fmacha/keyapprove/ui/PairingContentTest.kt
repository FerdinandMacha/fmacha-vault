package com.fmacha.keyapprove.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.fmacha.keyapprove.pairing.PairingConfig
import com.fmacha.keyapprove.ui.theme.KeyApproveTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PairingContentTest {

    @get:Rule
    val rule = createComposeRule()

    private val fedora = PairingConfig("https://ntfy.fmacha.dev", "ka-fedora-7f92c81a4e0b", "fedora-vault-01")
    private val backup = PairingConfig("https://ntfy.sh", "ka-backup-39d1a04f8c22", "prod-backup-02")

    private fun loaded(
        pairings: List<PairingConfig> = emptyList(),
        isScanning: Boolean = false,
        isImporting: Boolean = false,
        updating: Set<String> = emptySet(),
        status: String? = null,
        error: String? = null,
    ) = PairingUiState(
        pairings = pairings,
        isLoadingPairings = false,
        isScanning = isScanning,
        isImporting = isImporting,
        updatingPairings = updating,
        status = status,
        error = error,
    )

    private fun show(
        state: PairingUiState,
        keyEnrolled: Boolean = true,
        keyLoading: Boolean = false,
        onGoToEnrollment: () -> Unit = {},
        onDeletePairing: (String) -> Unit = {},
    ) {
        rule.setContent {
            KeyApproveTheme {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    PairingContent(
                        state = state,
                        keyEnrolled = keyEnrolled,
                        keyLoading = keyLoading,
                        scanner = { Text("scanner placeholder") },
                        onGoToEnrollment = onGoToEnrollment,
                        onDeletePairing = onDeletePairing,
                    )
                }
            }
        }
    }

    // ---- the key gates pairing

    @Test
    fun withoutAKeyPairingIsDisabledAndTheOwnerIsSentToEnrollment() {
        var toEnrollment = 0
        show(loaded(), keyEnrolled = false, onGoToEnrollment = { toEnrollment++ })

        rule.onNodeWithText("Key not enrolled").assertIsDisplayed()
        rule.onNodeWithText("Enroll your device key first").assertIsDisplayed()
        rule.onNodeWithText("Scan pairing QR").assertIsNotEnabled()
        rule.onNodeWithText("Import unlock.conf").assertIsNotEnabled()

        rule.onNodeWithText("Go to Enrollment").performClick()
        assertEquals(1, toEnrollment)
    }

    @Test
    fun withAKeyPairingIsEnabledAndThePrerequisiteIsGone() {
        show(loaded(), keyEnrolled = true)

        rule.onNodeWithText("Key enrolled").assertIsDisplayed()
        rule.onNodeWithText("Enroll your device key first").assertDoesNotExist()
        rule.onNodeWithText("Scan pairing QR").assertIsEnabled()
        rule.onNodeWithText("Import unlock.conf").assertIsEnabled()
    }

    @Test
    fun whileTheKeyIsStillLoadingNeitherBadgeNorPrerequisiteFlashesUp() {
        show(loaded(), keyEnrolled = false, keyLoading = true)

        rule.onNodeWithText("Key not enrolled").assertDoesNotExist()
        rule.onNodeWithText("Key enrolled").assertDoesNotExist()
        rule.onNodeWithText("Enroll your device key first").assertDoesNotExist()
    }

    // ---- states of the screen

    @Test
    fun importingDisablesBothButtons() {
        show(loaded(pairings = listOf(fedora), isImporting = true))

        rule.onNodeWithText("Importing…").assertIsNotEnabled()
        rule.onNodeWithText("Scan pairing QR").assertIsNotEnabled()
    }

    @Test
    fun scanningShowsTheScannerInsteadOfTheButtons() {
        show(loaded(isScanning = true))

        rule.onNodeWithText("scanner placeholder").assertIsDisplayed()
        rule.onNodeWithText("Import unlock.conf").assertDoesNotExist()
    }

    @Test
    fun loadingShowsTheSpinnerCardAndNoCount() {
        show(PairingUiState(isLoadingPairings = true))

        rule.onNodeWithText("Loading…").assertIsDisplayed()
        rule.onNodeWithText("0 servers").assertDoesNotExist()
        rule.onNodeWithText("No servers paired yet").assertDoesNotExist()
    }

    @Test
    fun noPairingsShowsTheEmptyState() {
        show(loaded())

        rule.onNodeWithText("0 servers").assertIsDisplayed()
        rule.onNodeWithText("No servers paired yet").assertIsDisplayed()
    }

    @Test
    fun theCountIsSingularForOneServer() {
        show(loaded(pairings = listOf(fedora)))
        rule.onNodeWithText("1 server").assertIsDisplayed()
    }

    @Test
    fun twoServersAreListedWithTheirLabelsAndUrls() {
        show(loaded(pairings = listOf(fedora, backup)))

        rule.onNodeWithText("2 servers").assertIsDisplayed()
        rule.onNodeWithText("fedora-vault-01").assertIsDisplayed()
        rule.onNodeWithText("https://ntfy.fmacha.dev").assertIsDisplayed()
        rule.onNodeWithText("prod-backup-02").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun statusAndErrorAreShown() {
        show(loaded(pairings = listOf(fedora), status = "Paired with fedora-vault-01.", error = "refused"))

        rule.onNodeWithText("Paired with fedora-vault-01.").assertIsDisplayed()
        rule.onNodeWithText("refused").assertIsDisplayed()
    }

    // ---- the topic is a weak secret

    @Test
    fun aTopicStaysMaskedUntilItsOwnShowChipIsPressedAndCanBeHiddenAgain() {
        show(loaded(pairings = listOf(fedora, backup)))

        rule.onNodeWithText(fedora.topic).assertDoesNotExist()
        rule.onNodeWithText(backup.topic).assertDoesNotExist()

        rule.onAllNodesWithText("Show")[0].performClick()
        rule.onNodeWithText(fedora.topic).assertIsDisplayed()
        rule.onNodeWithText(backup.topic).assertDoesNotExist()

        rule.onNodeWithText("Hide").performClick()
        rule.onNodeWithText(fedora.topic).assertDoesNotExist()
    }

    // ---- removing

    @Test
    fun theTrashButtonReportsTheLabelOfItsServer() {
        val removed = mutableListOf<String>()
        show(loaded(pairings = listOf(fedora, backup)), onDeletePairing = { removed += it })

        rule.onNodeWithContentDescription("Remove prod-backup-02").performScrollTo().performClick()

        assertEquals(listOf("prod-backup-02"), removed)
    }

    @Test
    fun aServerThatIsBeingUpdatedCannotBeRemovedOrRevealed() {
        show(loaded(pairings = listOf(fedora), updating = setOf(fedora.hostLabel)))

        rule.onNodeWithContentDescription("Remove fedora-vault-01").assertIsNotEnabled()
        rule.onNodeWithText("Show").assertIsNotEnabled()
    }
}
