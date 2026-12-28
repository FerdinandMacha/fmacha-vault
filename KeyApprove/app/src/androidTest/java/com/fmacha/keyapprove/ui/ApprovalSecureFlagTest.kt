package com.fmacha.keyapprove.ui

import android.view.WindowManager
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.fragment.app.FragmentActivity
import androidx.fragment.app.testing.EmptyFragmentActivity
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.fmacha.keyapprove.core.Approval
import com.fmacha.keyapprove.core.ApprovalWorkflow
import com.fmacha.keyapprove.core.ReplyMessage
import com.fmacha.keyapprove.keys.PinGatedKeyVault
import com.fmacha.keyapprove.pairing.PairingConfig
import com.fmacha.keyapprove.repository.PairingRepository
import com.fmacha.keyapprove.ui.theme.KeyApproveTheme
import kotlinx.coroutines.flow.flowOf
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The Approve screen shows the fingerprint and the safe name, so the window must refuse screenshots
 * and screen recording while it is on screen (FLAG_SECURE).
 */
@RunWith(AndroidJUnit4::class)
class ApprovalSecureFlagTest {

    @get:Rule
    val rule = createAndroidComposeRule<EmptyFragmentActivity>()

    private val showScreen = mutableStateOf(true)

    private fun isSecure(activity: FragmentActivity) =
        (activity.window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE) != 0

    @Test
    fun theWindowIsSecureOnlyWhileTheApproveScreenIsComposed() {
        val activity = rule.activity
        val viewModel = ApprovalViewModel(NoPairings, flowOf(null), NoWorkflow)

        rule.setContent {
            KeyApproveTheme {
                if (showScreen.value) {
                    val vault = remember { PinGatedKeyVault(activity) }
                    ApprovalScreen(activity = activity, vault = vault, viewModel = viewModel)
                }
            }
        }

        rule.runOnIdle { assertTrue(isSecure(activity)) }

        showScreen.value = false
        rule.runOnIdle { assertFalse(isSecure(activity)) }
    }

    private object NoPairings : PairingRepository {
        override val pairings = flowOf(emptyList<PairingConfig>())
        override suspend fun addConfigText(text: String): PairingConfig = error("not used")
        override suspend fun deletePairing(hostLabel: String) = error("not used")
    }

    private object NoWorkflow : ApprovalWorkflow {
        override fun findSelection(
            pairings: List<PairingConfig>,
            deviceName: String,
            typedSafe: String,
            typedFingerprint: String,
        ): Approval.Selection = error("not used")

        override fun publishReply(selection: Approval.Selection, reply: ReplyMessage) = error("not used")
    }
}
