package com.fmacha.keyapprove.ui

import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.fmacha.keyapprove.keys.EnrollmentPrompt
import com.fmacha.keyapprove.keys.PinGatedKeyVault
import com.fmacha.keyapprove.keys.SecurityLevel
import kotlinx.coroutines.suspendCancellableCoroutine

class ActivityEnrollmentPrompt(
    private val activity: FragmentActivity,
) : EnrollmentPrompt {
    override suspend fun enroll(
        vault: PinGatedKeyVault,
        secret: ByteArray,
        publicKey: String,
        acceptSoftwareFallback: Boolean,
    ): SecurityLevel = suspendCancellableCoroutine { continuation ->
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

        vault.enroll(
            activity = activity,
            secret = secret,
            publicKey = publicKey,
            acceptSoftwareFallback = acceptSoftwareFallback,
        ) { result ->
            activity.lifecycle.removeObserver(lifecycleObserver)
            if (continuation.isActive) {
                continuation.resumeWith(result)
            } else if (result.isSuccess) {
                vault.reset()
            }
        }
    }
}
