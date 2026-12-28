package com.fmacha.keyapprove.ui

import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.fmacha.keyapprove.core.Approval
import com.fmacha.keyapprove.core.ApprovalPrompt
import com.fmacha.keyapprove.core.PreparedApproval
import com.fmacha.keyapprove.core.ReplyMessage
import com.fmacha.keyapprove.keys.PinGatedKeyVault
import kotlinx.coroutines.suspendCancellableCoroutine

class ActivityApprovalPrompt(
    private val activity: FragmentActivity,
    private val vault: PinGatedKeyVault,
) : ApprovalPrompt {
    override suspend fun approve(
        prepared: PreparedApproval,
        alertsAccepted: Boolean,
    ): ReplyMessage = suspendCancellableCoroutine { continuation ->
        if (activity.isFinishing || activity.isDestroyed ||
            !activity.lifecycle.currentState.isAtLeast(Lifecycle.State.CREATED)
        ) {
            continuation.cancel()
            return@suspendCancellableCoroutine
        }

        val lifecycleObserver = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_DESTROY && continuation.isActive) {
                continuation.cancel()
            }
        }
        activity.lifecycle.addObserver(lifecycleObserver)
        continuation.invokeOnCancellation {
            activity.lifecycle.removeObserver(lifecycleObserver)
        }

        Approval.approve(activity, vault, prepared, alertsAccepted) { result ->
            activity.lifecycle.removeObserver(lifecycleObserver)
            if (continuation.isActive) continuation.resumeWith(result)
        }
    }
}
