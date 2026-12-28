package com.fmacha.keyapprove.core

fun interface ApprovalPrompt {
    suspend fun approve(prepared: PreparedApproval, alertsAccepted: Boolean): ReplyMessage
}
