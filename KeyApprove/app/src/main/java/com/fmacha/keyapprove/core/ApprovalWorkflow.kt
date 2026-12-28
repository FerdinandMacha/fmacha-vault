package com.fmacha.keyapprove.core

import com.fmacha.keyapprove.pairing.PairingConfig
import com.fmacha.keyapprove.transport.NtfyTransport

interface ApprovalWorkflow {
    fun findSelection(
        pairings: List<PairingConfig>,
        deviceName: String,
        typedSafe: String,
        typedFingerprint: String,
    ): Approval.Selection

    fun publishReply(selection: Approval.Selection, reply: ReplyMessage)
}

class DefaultApprovalWorkflow : ApprovalWorkflow {
    override fun findSelection(
        pairings: List<PairingConfig>,
        deviceName: String,
        typedSafe: String,
        typedFingerprint: String,
    ): Approval.Selection = Approval.prepareFromTopics(
        pairings = pairings,
        deviceName = deviceName,
        typedSafe = typedSafe,
        typedFingerprint = typedFingerprint,
    )

    override fun publishReply(selection: Approval.Selection, reply: ReplyMessage) {
        Approval.publishReply(
            NtfyTransport(selection.pairing.ntfy, selection.pairing.topic),
            reply,
        )
    }
}