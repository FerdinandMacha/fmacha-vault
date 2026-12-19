package com.fmacha.keyapprove.ui

import android.content.res.Configuration
import android.view.WindowManager
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonColors
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.fmacha.keyapprove.keys.PinGatedKeyVault
import com.fmacha.keyapprove.pairing.scan.PairingQrScanner
import com.fmacha.keyapprove.ui.theme.KeyApproveTheme

private enum class ApprovalIcon {
    QrScanner,
    Search,
    Error,
    Fingerprint,
    CheckCircle,
    Block,
}

internal class ApprovalActions(
    val onSafeChanged: (String) -> Unit = {},
    val onFingerprintChanged: (String) -> Unit = {},
    val onScanRequested: () -> Unit = {},
    val onFindRequest: () -> Unit = {},
    val onAlertsAcceptedChanged: (Boolean) -> Unit = {},
    val onApprove: () -> Unit = {},
    val onDeny: () -> Unit = {},
    val onNewRequest: () -> Unit = {},
)

@Composable
fun ApprovalScreen(
    activity: FragmentActivity,
    vault: PinGatedKeyVault,
    viewModel: ApprovalViewModel,
    modifier: Modifier = Modifier,
    isActive: Boolean = true,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val prompt = remember(activity, vault) { ActivityApprovalPrompt(activity, vault) }
    val actions = remember(viewModel, prompt) {
        ApprovalActions(
            onSafeChanged = viewModel::onSafeChanged,
            onFingerprintChanged = viewModel::onFingerprintChanged,
            onScanRequested = viewModel::onScanRequested,
            onFindRequest = viewModel::onFindRequest,
            onAlertsAcceptedChanged = viewModel::onAlertsAcceptedChanged,
            onApprove = { viewModel.onApprove(prompt) },
            onDeny = viewModel::onDeny,
            onNewRequest = viewModel::onNewRequest,
        )
    }

    LaunchedEffect(isActive) {
        if (!isActive) viewModel.onScreenInactive()
    }

    DisposableEffect(activity) {
        activity.window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        onDispose { activity.window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE) }
    }

    ApprovalContent(
        state = state,
        actions = actions,
        scanner = {
            PairingQrScanner(
                onScannedText = viewModel::onQrScanned,
                onFailure = viewModel::onScanFailure,
                onCancel = viewModel::onScanCancelled,
                modifier = Modifier.fillMaxWidth(),
            )
        },
        modifier = modifier,
    )
}

@Composable
internal fun ApprovalContent(
    state: ApprovalUiState,
    actions: ApprovalActions,
    scanner: @Composable () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colorScheme = MaterialTheme.colorScheme

    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(colorScheme.surface)
            .padding(horizontal = 16.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text(
            "Unlock request",
            style = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.SemiBold),
            color = colorScheme.onSurface,
        )

        when (val step = state.step) {
            ApprovalStep.Entry -> EntryPanel(state, actions, scanner)
            ApprovalStep.Looking -> BusyCard("Looking for the request…")
            is ApprovalStep.Ready -> ReadyPanel(state, step.review, actions)
            ApprovalStep.Releasing -> BusyCard("Confirm with your screen lock. The reply is sent right after.")
            is ApprovalStep.Done -> OutcomeCard(
                icon = ApprovalIcon.CheckCircle,
                iconBackground = colorScheme.tertiaryContainer,
                iconTint = colorScheme.onTertiaryContainer,
                title = "Approved",
                message = "Reply sent for ‘${step.safe}’ on ‘${step.server}’.",
                onNewRequest = actions.onNewRequest,
            )
            is ApprovalStep.Denied -> OutcomeCard(
                icon = ApprovalIcon.Block,
                iconBackground = colorScheme.surfaceContainerHigh,
                iconTint = colorScheme.onSurfaceVariant,
                title = "Request denied",
                message = "No reply was sent for ‘${step.safe}’ on ‘${step.server}’. " +
                        "The request remains pending until it expires.",
                onNewRequest = actions.onNewRequest,
            )
        }

        state.error?.let { ErrorBanner(it) }
    }
}

// ---- Entry

@Composable
private fun EntryPanel(
    state: ApprovalUiState,
    actions: ApprovalActions,
    scanner: @Composable () -> Unit,
) {
    val colorScheme = MaterialTheme.colorScheme

    if (state.isScanning) {
        ApprovalCard(color = colorScheme.surfaceContainerLow) {
            CardTitle("Scan the unlock QR code")
            Text(
                "Hold the camera over the QR code that unlock.py printed on the vault terminal.",
                style = MaterialTheme.typography.bodyMedium,
                color = colorScheme.onSurfaceVariant,
            )
            scanner()
        }
    } else {
        ActionButton(
            text = "Scan unlock QR code",
            icon = ApprovalIcon.QrScanner,
            onClick = actions.onScanRequested,
        )

        ApprovalCard(
            color = colorScheme.surfaceContainerLowest,
            border = BorderStroke(1.dp, colorScheme.outlineVariant),
        ) {
            CardTitle("Or enter request details")
            Text(
                "Copy the safe name and fingerprint shown by unlock.py on the vault terminal.",
                style = MaterialTheme.typography.bodyMedium,
                color = colorScheme.onSurfaceVariant,
            )
            OutlinedTextField(
                value = state.safe,
                onValueChange = actions.onSafeChanged,
                label = { Text("Safe") },
                singleLine = true,
                textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace),
                shape = RoundedCornerShape(12.dp),
                keyboardOptions = KeyboardOptions(
                    capitalization = KeyboardCapitalization.None,
                    autoCorrectEnabled = false,
                    keyboardType = KeyboardType.Ascii,
                    imeAction = ImeAction.Next,
                ),
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = state.fingerprint,
                onValueChange = actions.onFingerprintChanged,
                label = { Text("Fingerprint") },
                placeholder = {
                    Text(
                        "xxxx-xxxx-xxxx-xxxx",
                        style = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace),
                    )
                },
                singleLine = true,
                textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace),
                shape = RoundedCornerShape(12.dp),
                keyboardOptions = KeyboardOptions(
                    capitalization = KeyboardCapitalization.None,
                    autoCorrectEnabled = false,
                    keyboardType = KeyboardType.Ascii,
                    imeAction = ImeAction.Done,
                ),
                keyboardActions = KeyboardActions(
                    onDone = { if (state.canFindRequest) actions.onFindRequest() },
                ),
                modifier = Modifier.fillMaxWidth(),
            )
            ActionButton(
                text = "Find request",
                icon = ApprovalIcon.Search,
                onClick = actions.onFindRequest,
                enabled = state.canFindRequest,
                colors = ButtonDefaults.buttonColors(
                    containerColor = colorScheme.secondaryContainer,
                    contentColor = colorScheme.onSecondaryContainer,
                ),
            )
        }
    }
}

// ---- Ready

@Composable
private fun ReadyPanel(
    state: ApprovalUiState,
    review: ApprovalReview,
    actions: ApprovalActions,
) {
    val colorScheme = MaterialTheme.colorScheme
    val left = review.expiresAtEpochSeconds - state.nowEpochSeconds

    ApprovalCard(color = colorScheme.surfaceContainerLow) {
        CardTitle("Review request")
        if (left > 0) {
            Text(
                "Expires in ${left / 60}:${(left % 60).toString().padStart(2, '0')} (by this clock)",
                style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                color = colorScheme.onSurfaceVariant,
            )
        } else {
            Text(
                "Expires in: already past",
                style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                color = colorScheme.error,
            )
        }

        Surface(
            shape = RoundedCornerShape(12.dp),
            color = colorScheme.surfaceContainerLowest,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier.padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                DetailRow("Server", review.server)
                DetailRow("Safe", review.safe)
                HorizontalDivider(color = colorScheme.outlineVariant.copy(alpha = 0.5f))
                Text(
                    "Fingerprint",
                    style = MaterialTheme.typography.labelSmall,
                    color = colorScheme.onSurfaceVariant,
                )
                Text(
                    review.fingerprint,
                    style = MaterialTheme.typography.titleLarge.copy(
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.SemiBold,
                    ),
                    color = colorScheme.onSurface,
                )
                Text(
                    "Computed on this phone from the request.",
                    style = MaterialTheme.typography.labelSmall,
                    color = colorScheme.onSurfaceVariant,
                )
            }
        }
    }

    if (review.alerts.isNotEmpty()) {
        AlertBanner(
            alerts = review.alerts,
            accepted = state.alertsAccepted,
            onAcceptedChange = actions.onAlertsAcceptedChanged,
        )
    }

    ActionButton(
        text = "Approve (screen lock)",
        icon = ApprovalIcon.Fingerprint,
        onClick = actions.onApprove,
        enabled = state.canApprove,
    )
    ActionButton(
        text = "Deny",
        icon = null,
        onClick = actions.onDeny,
        colors = ButtonDefaults.buttonColors(
            containerColor = colorScheme.surfaceContainerHigh,
            contentColor = colorScheme.onSurface,
        ),
    )
}

@Composable
private fun DetailRow(label: String, value: String) {
    val colorScheme = MaterialTheme.colorScheme
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.Top,
    ) {
        Text(
            label,
            style = MaterialTheme.typography.labelSmall,
            color = colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(end = 12.dp),
        )
        Text(
            value,
            style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
            color = colorScheme.onSurface,
            textAlign = TextAlign.End,
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun AlertBanner(
    alerts: List<String>,
    accepted: Boolean,
    onAcceptedChange: (Boolean) -> Unit,
) {
    val colorScheme = MaterialTheme.colorScheme
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = colorScheme.errorContainer,
        contentColor = colorScheme.onErrorContainer,
        modifier = Modifier
            .fillMaxWidth()
            .semantics { liveRegion = LiveRegionMode.Assertive },
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.Top,
            ) {
                ApprovalGlyph(ApprovalIcon.Error, colorScheme.onErrorContainer, Modifier.size(20.dp))
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("!!! Security alert", style = MaterialTheme.typography.labelLarge)
                    alerts.forEach { Text(it, style = MaterialTheme.typography.bodyMedium) }
                }
            }
            HorizontalDivider(color = colorScheme.onErrorContainer.copy(alpha = 0.2f))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .toggleable(value = accepted, role = Role.Checkbox, onValueChange = onAcceptedChange),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Checkbox(
                    checked = accepted,
                    onCheckedChange = null,
                    colors = CheckboxDefaults.colors(
                        checkedColor = colorScheme.error,
                        uncheckedColor = colorScheme.onErrorContainer,
                        checkmarkColor = colorScheme.onError,
                    ),
                )
                Text(
                    "I understand and want to continue anyway",
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
        }
    }
}

// ---- Looking, Releasing, Done, Denied, errors

@Composable
private fun BusyCard(text: String) {
    val colorScheme = MaterialTheme.colorScheme
    ApprovalCard(color = colorScheme.surfaceContainerLow) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            CircularProgressIndicator(
                modifier = Modifier.size(20.dp),
                strokeWidth = 2.dp,
                color = colorScheme.primary,
            )
            Text(
                text,
                style = MaterialTheme.typography.bodyMedium,
                color = colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun OutcomeCard(
    icon: ApprovalIcon,
    iconBackground: Color,
    iconTint: Color,
    title: String,
    message: String,
    onNewRequest: () -> Unit,
) {
    val colorScheme = MaterialTheme.colorScheme
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = colorScheme.surfaceContainerLow,
        modifier = Modifier
            .fillMaxWidth()
            .semantics { liveRegion = LiveRegionMode.Polite },
    ) {
        Column(
            modifier = Modifier.padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(48.dp)
                    .clip(CircleShape)
                    .background(iconBackground),
                contentAlignment = Alignment.Center,
            ) {
                ApprovalGlyph(icon, iconTint, Modifier.size(24.dp))
            }
            Text(
                title,
                style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.SemiBold),
                color = colorScheme.onSurface,
            )
            Text(
                message,
                style = MaterialTheme.typography.bodyMedium,
                color = colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
            ActionButton(text = "New request", icon = null, onClick = onNewRequest)
        }
    }
}

@Composable
private fun ErrorBanner(message: String) {
    val colorScheme = MaterialTheme.colorScheme
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = colorScheme.errorContainer,
        modifier = Modifier
            .fillMaxWidth()
            .semantics { liveRegion = LiveRegionMode.Polite },
    ) {
        Row(
            modifier = Modifier.padding(12.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.Top,
        ) {
            ApprovalGlyph(ApprovalIcon.Error, colorScheme.onErrorContainer, Modifier.size(20.dp))
            Text(
                message,
                style = MaterialTheme.typography.bodyMedium,
                color = colorScheme.onErrorContainer,
            )
        }
    }
}

// ---- Building blocks

@Composable
private fun ApprovalCard(
    color: Color,
    border: BorderStroke? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = color,
        border = border,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            content = content,
        )
    }
}

@Composable
private fun CardTitle(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.SemiBold),
        color = MaterialTheme.colorScheme.onSurface,
    )
}

@Composable
private fun ActionButton(
    text: String,
    icon: ApprovalIcon?,
    onClick: () -> Unit,
    enabled: Boolean = true,
    colors: ButtonColors = ButtonDefaults.buttonColors(),
) {
    Button(
        onClick = onClick,
        enabled = enabled,
        shape = RoundedCornerShape(12.dp),
        colors = colors,
        contentPadding = PaddingValues(horizontal = 24.dp, vertical = 14.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        if (icon != null) {
            ApprovalGlyph(icon, LocalContentColor.current, Modifier.size(20.dp))
            Spacer(Modifier.width(8.dp))
        }
        Text(text, style = MaterialTheme.typography.labelLarge)
    }
}

@Composable
private fun ApprovalGlyph(
    icon: ApprovalIcon,
    tint: Color,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier) {
        withTransform({ scale(size.width / 24f, size.height / 24f, Offset.Zero) }) {
            val stroke = Stroke(width = 1.9f, cap = StrokeCap.Round, join = StrokeJoin.Round)
            when (icon) {
                ApprovalIcon.QrScanner -> {
                    val corners = Path().apply {
                        moveTo(4f, 8f); lineTo(4f, 4f); lineTo(8f, 4f)
                        moveTo(16f, 4f); lineTo(20f, 4f); lineTo(20f, 8f)
                        moveTo(4f, 16f); lineTo(4f, 20f); lineTo(8f, 20f)
                        moveTo(16f, 20f); lineTo(20f, 20f); lineTo(20f, 16f)
                    }
                    drawPath(corners, tint, style = stroke)
                    drawLine(tint, Offset(7.5f, 12f), Offset(16.5f, 12f), strokeWidth = 1.9f, cap = StrokeCap.Round)
                }

                ApprovalIcon.Search -> {
                    drawCircle(tint, radius = 5.5f, center = Offset(10.5f, 10.5f), style = stroke)
                    drawLine(tint, Offset(14.5f, 14.5f), Offset(20f, 20f), strokeWidth = 1.9f, cap = StrokeCap.Round)
                }

                ApprovalIcon.Error -> {
                    drawCircle(tint, radius = 9.2f, center = Offset(12f, 12f), style = stroke)
                    drawLine(tint, Offset(12f, 7.5f), Offset(12f, 13f), strokeWidth = 1.9f, cap = StrokeCap.Round)
                    drawCircle(tint, radius = 1f, center = Offset(12f, 16.3f))
                }

                ApprovalIcon.Fingerprint -> {
                    drawArc(
                        color = tint, startAngle = 150f, sweepAngle = 240f, useCenter = false,
                        topLeft = Offset(4f, 3f), size = Size(16f, 16f), style = stroke,
                    )
                    drawArc(
                        color = tint, startAngle = 150f, sweepAngle = 240f, useCenter = false,
                        topLeft = Offset(7f, 6f), size = Size(10f, 10f), style = stroke,
                    )
                    drawLine(tint, Offset(12f, 11f), Offset(12f, 20f), strokeWidth = 1.9f, cap = StrokeCap.Round)
                    drawLine(tint, Offset(5.1f, 15f), Offset(5.1f, 19f), strokeWidth = 1.9f, cap = StrokeCap.Round)
                    drawLine(tint, Offset(18.9f, 15f), Offset(18.9f, 19f), strokeWidth = 1.9f, cap = StrokeCap.Round)
                }

                ApprovalIcon.CheckCircle -> {
                    drawCircle(tint, radius = 9.2f, center = Offset(12f, 12f), style = stroke)
                    val check = Path().apply {
                        moveTo(8f, 12.2f)
                        lineTo(10.8f, 15f)
                        lineTo(16f, 9.5f)
                    }
                    drawPath(check, tint, style = stroke)
                }

                ApprovalIcon.Block -> {
                    drawCircle(tint, radius = 9.2f, center = Offset(12f, 12f), style = stroke)
                    drawLine(tint, Offset(5.5f, 5.5f), Offset(18.5f, 18.5f), strokeWidth = 1.9f, cap = StrokeCap.Round)
                }
            }
        }
    }
}

// ---- Previews

private const val PREVIEW_NOW = 1_800_000_000L
private const val PREVIEW_SAFE = "fedora-prod-vault"
private const val PREVIEW_SERVER = "fedora-vault-01"
private const val PREVIEW_FINGERPRINT = "9f4c-82a1-7d0e-3b54"
private const val PREVIEW_EXPIRED_ALERT =
    "the request looks expired by this phone's clock: the server has probably " +
            "stopped waiting, or the clocks differ"

private fun previewReview(alerts: List<String> = emptyList(), secondsLeft: Long = 252) = ApprovalReview(
    server = PREVIEW_SERVER,
    safe = PREVIEW_SAFE,
    fingerprint = PREVIEW_FINGERPRINT,
    alerts = alerts,
    expiresAtEpochSeconds = PREVIEW_NOW + secondsLeft,
)

private fun previewState(
    step: ApprovalStep = ApprovalStep.Entry,
    safe: String = "",
    fingerprint: String = "",
    isScanning: Boolean = false,
    alertsAccepted: Boolean = false,
    error: String? = null,
) = ApprovalUiState(
    step = step,
    safe = safe,
    fingerprint = fingerprint,
    isScanning = isScanning,
    alertsAccepted = alertsAccepted,
    error = error,
    nowEpochSeconds = PREVIEW_NOW,
)

@Composable
private fun ApprovalPreview(state: ApprovalUiState, darkTheme: Boolean = false) {
    KeyApproveTheme(darkTheme = darkTheme) {
        ApprovalContent(
            state = state,
            actions = ApprovalActions(),
            scanner = {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(240.dp)
                        .background(MaterialTheme.colorScheme.surfaceContainerHighest),
                    contentAlignment = Alignment.Center,
                ) { Text("Camera preview") }
            },
        )
    }
}

@Preview(name = "Approve - Entry", showBackground = true, widthDp = 390)
@Composable
private fun ApprovalEntryPreview() = ApprovalPreview(previewState())

@Preview(name = "Approve - Entry filled, error", showBackground = true, widthDp = 390)
@Composable
private fun ApprovalEntryErrorPreview() = ApprovalPreview(
    previewState(
        safe = PREVIEW_SAFE,
        fingerprint = "9f4c82a17d0e3b55",
        error = "1 valid request(s) found (0 topic(s) without one), but none has the fingerprint " +
                "you typed (stale, substituted or mistyped). Treat this as a possible intrusion: " +
                "consider rotating the topic.",
    ),
)

@Preview(name = "Approve - Scanning", showBackground = true, widthDp = 390)
@Composable
private fun ApprovalScanningPreview() = ApprovalPreview(previewState(isScanning = true))

@Preview(name = "Approve - Looking", showBackground = true, widthDp = 390)
@Composable
private fun ApprovalLookingPreview() = ApprovalPreview(previewState(step = ApprovalStep.Looking))

@Preview(name = "Approve - Ready", showBackground = true, widthDp = 390, heightDp = 760)
@Composable
private fun ApprovalReadyPreview() = ApprovalPreview(
    previewState(step = ApprovalStep.Ready(previewReview()), safe = PREVIEW_SAFE),
)

@Preview(name = "Approve - Ready with alert", showBackground = true, widthDp = 390, heightDp = 960)
@Composable
private fun ApprovalReadyAlertPreview() = ApprovalPreview(
    previewState(
        step = ApprovalStep.Ready(previewReview(listOf(PREVIEW_EXPIRED_ALERT), secondsLeft = -20)),
        safe = PREVIEW_SAFE,
    ),
)

@Preview(name = "Approve - Ready, alert accepted", showBackground = true, widthDp = 390, heightDp = 960)
@Composable
private fun ApprovalReadyAlertAcceptedPreview() = ApprovalPreview(
    previewState(
        step = ApprovalStep.Ready(previewReview(listOf(PREVIEW_EXPIRED_ALERT), secondsLeft = -20)),
        safe = PREVIEW_SAFE,
        alertsAccepted = true,
    ),
)

@Preview(name = "Approve - Releasing", showBackground = true, widthDp = 390)
@Composable
private fun ApprovalReleasingPreview() = ApprovalPreview(previewState(step = ApprovalStep.Releasing))

@Preview(name = "Approve - Done", showBackground = true, widthDp = 390)
@Composable
private fun ApprovalDonePreview() = ApprovalPreview(
    previewState(step = ApprovalStep.Done(PREVIEW_SAFE, PREVIEW_SERVER)),
)

@Preview(name = "Approve - Denied", showBackground = true, widthDp = 390)
@Composable
private fun ApprovalDeniedPreview() = ApprovalPreview(
    previewState(step = ApprovalStep.Denied(PREVIEW_SAFE, PREVIEW_SERVER)),
)

@Preview(
    name = "Approve - Ready with alert (Dark)",
    showBackground = true,
    widthDp = 390,
    heightDp = 960,
    uiMode = Configuration.UI_MODE_NIGHT_YES,
)
@Composable
private fun ApprovalReadyAlertDarkPreview() = ApprovalPreview(
    previewState(
        step = ApprovalStep.Ready(previewReview(listOf(PREVIEW_EXPIRED_ALERT), secondsLeft = -20)),
        safe = PREVIEW_SAFE,
    ),
    darkTheme = true,
)

@Preview(name = "Approve - Ready, large font", showBackground = true, widthDp = 360, fontScale = 2f)
@Composable
private fun ApprovalReadyLargeFontPreview() = ApprovalPreview(
    previewState(step = ApprovalStep.Ready(previewReview()), safe = PREVIEW_SAFE),
)