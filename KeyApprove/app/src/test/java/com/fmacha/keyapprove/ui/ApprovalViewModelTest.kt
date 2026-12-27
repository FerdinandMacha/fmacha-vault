package com.fmacha.keyapprove.ui

import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import com.fmacha.keyapprove.core.Approval
import com.fmacha.keyapprove.core.ApprovalPrompt
import com.fmacha.keyapprove.core.ApprovalRequest
import com.fmacha.keyapprove.core.ApprovalWorkflow
import com.fmacha.keyapprove.core.PreparedApproval
import com.fmacha.keyapprove.core.Refused
import com.fmacha.keyapprove.core.ReplyMessage
import com.fmacha.keyapprove.keys.KeyVaultException
import com.fmacha.keyapprove.keys.SecurityLevel
import com.fmacha.keyapprove.pairing.PairingConfig
import com.fmacha.keyapprove.repository.PairingRepository
import com.fmacha.keyapprove.repository.SharedKey
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TestWatcher
import org.junit.runner.Description

@OptIn(ExperimentalCoroutinesApi::class)
class ApprovalViewModelTest {
    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    @Test
    fun lookupShowsReviewAndCarriesTypedValues() = runTest(mainDispatcherRule.dispatcher) {
        val workflow = FakeApprovalWorkflow(selection(alerts = listOf("verify the fingerprint")))
        val viewModelStore = ViewModelStore()
        val viewModel = viewModelStore.viewModel(workflow)

        try {
            viewModel.onSafeChanged("prod-vault")
            viewModel.onFingerprintChanged("aabbccddeeff0011")
            viewModel.onFindRequest()

            val lookup = workflow.lookups.receive()
            assertEquals("prod-vault", lookup.safe)
            assertEquals("aabbccddeeff0011", lookup.fingerprint)

            val state = viewModel.uiState.first { it.step is ApprovalStep.Ready }
            val review = (state.step as ApprovalStep.Ready).review
            assertEquals("vault-host", review.server)
            assertEquals("prod-vault", review.safe)
            assertTrue(review.alerts.isNotEmpty())
            assertFalse(state.alertsAccepted)
            assertFalse(state.canApprove)
        } finally {
            viewModelStore.clear()
        }
    }

    @Test
    fun denialKeepsOutcomeUntilUserStartsANewRequest() = runTest(mainDispatcherRule.dispatcher) {
        val workflow = FakeApprovalWorkflow(selection(alerts = emptyList()))
        val viewModelStore = ViewModelStore()
        val viewModel = viewModelStore.viewModel(workflow)

        try {
            findReview(viewModel, workflow)
            viewModel.onDeny()

            val denied = viewModel.uiState.value
            assertEquals(ApprovalStep.Denied("prod-vault", "vault-host"), denied.step)
            assertFalse(denied.canFindRequest)
            assertNull(workflow.publishedReply)

            viewModel.onNewRequest()
            assertEquals(ApprovalStep.Entry, viewModel.uiState.value.step)
        } finally {
            viewModelStore.clear()
        }
    }

    @Test
    fun successfulApprovalKeepsOutcomeUntilUserStartsANewRequest() = runTest(mainDispatcherRule.dispatcher) {
        val workflow = FakeApprovalWorkflow(selection(alerts = listOf("check the request")))
        val viewModelStore = ViewModelStore()
        val viewModel = viewModelStore.viewModel(workflow)
        val reply = ReplyMessage(body = "encrypted reply", tag = "request-tag")
        val prompt = FakeApprovalPrompt()

        try {
            findReview(viewModel, workflow)
            viewModel.onApprove(prompt)
            runCurrent()
            assertEquals(0, prompt.calls)

            viewModel.onAlertsAcceptedChanged(true)
            viewModel.onApprove(prompt)
            viewModel.uiState.first { it.step == ApprovalStep.Releasing }
            prompt.called.await()
            assertEquals(1, prompt.calls)

            prompt.result.complete(reply)
            val doneState = viewModel.uiState.first { it.step is ApprovalStep.Done }
            assertEquals(ApprovalStep.Done("prod-vault", "vault-host"), doneState.step)
            assertEquals(reply, workflow.publishedReply)
            assertEquals("prod-vault", doneState.safe)

            advanceTimeBy(5_000)
            assertEquals(doneState.step, viewModel.uiState.value.step)
            assertEquals("prod-vault", viewModel.uiState.value.safe)

            viewModel.onNewRequest()
            assertEquals(ApprovalStep.Entry, viewModel.uiState.value.step)
            assertEquals("", viewModel.uiState.value.safe)
            assertEquals("", viewModel.uiState.value.fingerprint)
            assertNull(viewModel.uiState.value.error)
        } finally {
            viewModelStore.clear()
        }
    }

    @Test
    fun cancelledCredentialPromptReturnsToReviewWithoutError() = runTest(mainDispatcherRule.dispatcher) {
        val workflow = FakeApprovalWorkflow(selection(alerts = emptyList()))
        val viewModelStore = ViewModelStore()
        val viewModel = viewModelStore.viewModel(workflow)
        val prompt = FakeApprovalPrompt(failure = KeyVaultException.Cancelled())

        try {
            findReview(viewModel, workflow)
            viewModel.onApprove(prompt)

            val state = viewModel.uiState.first { it.step is ApprovalStep.Ready && prompt.calls == 1 }
            assertNull(state.error)
            assertTrue(state.canApprove)
        } finally {
            viewModelStore.clear()
        }
    }

    @Test
    fun refusedLookupShowsErrorAndPreservesEntryValues() = runTest(mainDispatcherRule.dispatcher) {
        val workflow = FakeApprovalWorkflow(selection(alerts = emptyList())).apply {
            findFailure = Refused("fingerprint did not match")
        }
        val viewModelStore = ViewModelStore()
        val viewModel = viewModelStore.viewModel(workflow)

        try {
            viewModel.onSafeChanged("prod-vault")
            viewModel.onFingerprintChanged("aabbccddeeff0011")
            viewModel.onFindRequest()

            val state = viewModel.uiState.first { it.error != null }
            assertEquals(ApprovalStep.Entry, state.step)
            assertEquals("fingerprint did not match", state.error)
            assertEquals("prod-vault", state.safe)
            assertEquals("aabbccddeeff0011", state.fingerprint)
        } finally {
            viewModelStore.clear()
        }
    }

    @Test
    fun scanFailureReportsErrorAndInactiveScreenStopsScanning() = runTest(mainDispatcherRule.dispatcher) {
        val workflow = FakeApprovalWorkflow(selection(alerts = emptyList()))
        val viewModelStore = ViewModelStore()
        val viewModel = viewModelStore.viewModel(workflow)

        try {
            viewModel.onScanRequested()
            assertTrue(viewModel.uiState.value.isScanning)
            viewModel.onScanFailure()
            assertEquals("QR scanning failed. Try again or type the values.", viewModel.uiState.value.error)
            assertFalse(viewModel.uiState.value.isScanning)

            viewModel.onScanRequested()
            viewModel.onScreenInactive()
            assertFalse(viewModel.uiState.value.isScanning)
        } finally {
            viewModelStore.clear()
        }
    }

    @Test
    fun aSecondApproveTapWhileReleasingDoesNotCallThePromptAgain() = runTest(mainDispatcherRule.dispatcher) {
        val workflow = FakeApprovalWorkflow(selection(alerts = emptyList()))
        val viewModelStore = ViewModelStore()
        val viewModel = viewModelStore.viewModel(workflow)
        val prompt = FakeApprovalPrompt()
        val reply = ReplyMessage(body = "encrypted reply", tag = "request-tag")

        try {
            findReview(viewModel, workflow)
            viewModel.onApprove(prompt)
            viewModel.onApprove(prompt)

            viewModel.uiState.first { it.step == ApprovalStep.Releasing }
            prompt.called.await()
            runCurrent()
            assertEquals(1, prompt.calls)

            prompt.result.complete(reply)
            viewModel.uiState.first { it.step is ApprovalStep.Done }
            assertEquals(1, prompt.calls)
            assertEquals(reply, workflow.publishedReply)
        } finally {
            viewModelStore.clear()
        }
    }

    @Test
    fun aRefusalInsideTheKeyPromptIsShownWithoutItsWrapperAndEndsTheAttempt() = runTest(mainDispatcherRule.dispatcher) {
        val workflow = FakeApprovalWorkflow(selection(alerts = emptyList()))
        val viewModelStore = ViewModelStore()
        val viewModel = viewModelStore.viewModel(workflow)
        val prompt = FakeApprovalPrompt(
            failure = KeyVaultException.Failed(
                "unexpected failure",
                Refused("this device's key cannot open its slot in the request"),
            ),
        )

        try {
            findReview(viewModel, workflow)
            viewModel.onApprove(prompt)

            val state = viewModel.uiState.first { it.error != null }
            assertEquals("this device's key cannot open its slot in the request", state.error)
            assertEquals(ApprovalStep.Entry, state.step)
            assertNull(workflow.publishedReply)

            viewModel.onApprove(prompt)
            runCurrent()
            assertEquals(1, prompt.calls)
        } finally {
            viewModelStore.clear()
        }
    }

    @Test
    fun lookupUsesTheDeviceNameOfTheEnrolledKey() = runTest(mainDispatcherRule.dispatcher) {
        val workflow = FakeApprovalWorkflow(selection(alerts = emptyList()))
        val viewModelStore = ViewModelStore()
        val viewModel = viewModelStore.viewModel(workflow, enrolledKey("pixel-9-pro"))

        try {
            viewModel.onSafeChanged("prod-vault")
            viewModel.onFingerprintChanged("aabbccddeeff0011")
            viewModel.onFindRequest()

            assertEquals("pixel-9-pro", workflow.lookups.receive().deviceName)
        } finally {
            viewModelStore.clear()
        }
    }

    @Test
    fun lookupWithoutAnEnrolledKeyIsRefusedBeforeAnyRequestIsRead() = runTest(mainDispatcherRule.dispatcher) {
        assertLookupRefused(key = null)
    }

    @Test
    fun lookupWithAKeyThatHasNoDeviceNameIsRefused() = runTest(mainDispatcherRule.dispatcher) {
        assertLookupRefused(key = SharedKey("age1public", SecurityLevel.TRUSTED_ENVIRONMENT, ""))
    }

    private suspend fun assertLookupRefused(key: SharedKey?) {
        val workflow = FakeApprovalWorkflow(selection(alerts = emptyList()))
        val viewModelStore = ViewModelStore()
        val viewModel = viewModelStore.viewModel(workflow, MutableStateFlow(key))

        try {
            viewModel.onSafeChanged("prod-vault")
            viewModel.onFingerprintChanged("aabbccddeeff0011")
            viewModel.onFindRequest()

            val state = viewModel.uiState.first { it.error != null }
            assertEquals(ApprovalStep.Entry, state.step)
            assertTrue(state.error.orEmpty().contains("Enrollment tab"))
            assertTrue(workflow.lookups.tryReceive().isFailure)
        } finally {
            viewModelStore.clear()
        }
    }

    private suspend fun findReview(viewModel: ApprovalViewModel, workflow: FakeApprovalWorkflow) {
        viewModel.onSafeChanged("prod-vault")
        viewModel.onFingerprintChanged("aabbccddeeff0011")
        viewModel.onFindRequest()
        workflow.lookups.receive()
        viewModel.uiState.first { it.step is ApprovalStep.Ready }
    }

    private fun enrolledKey(deviceName: String = "phone-one"): Flow<SharedKey?> =
        MutableStateFlow(SharedKey("age1public", SecurityLevel.TRUSTED_ENVIRONMENT, deviceName))

    private fun ViewModelStore.viewModel(
        workflow: ApprovalWorkflow,
        key: Flow<SharedKey?> = enrolledKey(),
    ): ApprovalViewModel =
        ViewModelProvider(this, ApprovalViewModel.Factory(FakePairingRepository(), key, workflow))[
            ApprovalViewModel::class.java
        ]

    private class FakePairingRepository : PairingRepository {
        override val pairings = MutableStateFlow(
            listOf(PairingConfig("https://ntfy.example", "topic-123456", "vault-host")),
        )

        override suspend fun addConfigText(text: String): PairingConfig = error("Not used by Approval.")

        override suspend fun deletePairing(hostLabel: String) = error("Not used by Approval.")
    }

    private data class LookupCall(val deviceName: String, val safe: String, val fingerprint: String)

    private class FakeApprovalWorkflow(
        private val selection: Approval.Selection,
    ) : ApprovalWorkflow {
        val lookups = Channel<LookupCall>(Channel.UNLIMITED)
        var findFailure: Exception? = null
        var publishedReply: ReplyMessage? = null

        override fun findSelection(
            pairings: List<PairingConfig>,
            deviceName: String,
            typedSafe: String,
            typedFingerprint: String,
        ): Approval.Selection {
            lookups.trySend(LookupCall(deviceName, typedSafe, typedFingerprint))
            findFailure?.let { throw it }
            return selection
        }

        override fun publishReply(selection: Approval.Selection, reply: ReplyMessage) {
            publishedReply = reply
        }
    }

    private class FakeApprovalPrompt(
        private val failure: Exception? = null,
    ) : ApprovalPrompt {
        val result = CompletableDeferred<ReplyMessage>()
        val called = CompletableDeferred<Unit>()
        var calls = 0

        override suspend fun approve(prepared: PreparedApproval, alertsAccepted: Boolean): ReplyMessage {
            calls++
            called.complete(Unit)
            failure?.let { throw it }
            return result.await()
        }
    }

    class MainDispatcherRule(
        val dispatcher: TestDispatcher = StandardTestDispatcher(),
    ) : TestWatcher() {
        override fun starting(description: Description) {
            Dispatchers.setMain(dispatcher)
        }

        override fun finished(description: Description) {
            Dispatchers.resetMain()
        }
    }

    private companion object {
        fun selection(alerts: List<String>): Approval.Selection {
            val request = ApprovalRequest(
                server = "vault-host",
                safe = "prod-vault",
                id = "0123456789abcdef0123456789abcdef",
                exp = System.currentTimeMillis() / 1000 + 300,
                box = "age1placeholder",
                slots = mapOf("phone-one" to "AA=="),
            )
            val prepared = PreparedApproval(
                request = request,
                device = "phone-one",
                slot = byteArrayOf(1, 2, 3),
                alerts = alerts,
            )
            val pairing = PairingConfig("https://ntfy.example", "topic-123456", "vault-host")
            return Approval.Selection(prepared, pairing)
        }
    }
}
