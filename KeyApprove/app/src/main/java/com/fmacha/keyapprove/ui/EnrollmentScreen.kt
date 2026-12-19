package com.fmacha.keyapprove.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.res.Configuration
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.material3.LocalContentColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.fmacha.keyapprove.core.Protocol
import com.fmacha.keyapprove.keys.SecurityLevel
import com.fmacha.keyapprove.repository.SharedKey
import com.fmacha.keyapprove.ui.theme.KeyApproveTheme
import kotlinx.coroutines.delay
import kotlin.time.Duration.Companion.milliseconds

private enum class EnrollmentIcon {
    VerifiedShield,
    Warning,
    Key,
    Copy,
    Check,
    Delete,
}

@Composable
fun EnrollmentScreen(
    activity: FragmentActivity,
    viewModel: EnrollmentViewModel,
    modifier: Modifier = Modifier,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val prompt = remember(activity) { ActivityEnrollmentPrompt(activity) }

    EnrollmentContent(
        state = state,
        onDeviceNameChanged = viewModel::onDeviceNameChanged,
        onEnroll = { viewModel.onEnrollSharedKey(prompt) },
        onDelete = viewModel::onDeleteSharedKey,
        onSoftwareFallbackConfirmed = { viewModel.onSoftwareFallbackConfirmed(prompt) },
        onSoftwareFallbackDismissed = viewModel::onSoftwareFallbackDismissed,
        modifier = modifier,
    )
}

@Composable
internal fun EnrollmentContent(
    state: EnrollmentUiState,
    onDeviceNameChanged: (String) -> Unit,
    onEnroll: () -> Unit,
    onDelete: () -> Unit,
    onSoftwareFallbackConfirmed: () -> Unit,
    onSoftwareFallbackDismissed: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colorScheme = MaterialTheme.colorScheme
    val context = LocalContext.current
    val copyToClipboard = remember(context) {
        { label: String, value: String ->
            context.getSystemService(ClipboardManager::class.java)
                ?.setPrimaryClip(ClipData.newPlainText(label, value))
            Unit
        }
    }

    val effectiveLevel = state.sharedKey?.securityLevel ?: state.detectedSecurityLevel

    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(colorScheme.surface)
            .padding(horizontal = 16.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        KeystoreStatusSection(
            securityLevel = effectiveLevel,
            isProbing = state.isProbingSecurityLevel,
            probeError = state.securityProbeError,
            isEnrolled = state.sharedKey != null,
            showSoftwareNotice = !state.isLoadingSharedKey && !state.isProbingSecurityLevel,
        )

        when {
            state.isLoadingSharedKey -> {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = colorScheme.surfaceContainerLow,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier.padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(20.dp),
                            strokeWidth = 2.dp,
                            color = colorScheme.primary,
                        )
                        Text(
                            "Loading device key…",
                            style = MaterialTheme.typography.bodyMedium,
                            color = colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }

            state.sharedKey == null -> {
                SetupPanel(
                    state = state,
                    onDeviceNameChanged = onDeviceNameChanged,
                    onEnroll = onEnroll,
                )
            }

            else -> {
                EnrolledPanel(
                    sharedKey = state.sharedKey,
                    isDeleting = state.isDeleting,
                    onCopy = copyToClipboard,
                    onDelete = onDelete,
                )
            }
        }

        state.error?.let { error ->
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = colorScheme.errorContainer,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    text = error,
                    modifier = Modifier.padding(12.dp),
                    color = colorScheme.onErrorContainer,
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
        }
    }

    if (state.showSoftwareFallbackDialog) {
        AlertDialog(
            onDismissRequest = onSoftwareFallbackDismissed,
            title = { Text("Use a software-backed key?") },
            text = {
                Text(
                    "This device cannot protect the enrollment key with secure hardware. " +
                        "A software-backed key is less secure because it lacks hardware isolation. " +
                        "Continue only if you accept this reduced protection.",
                )
            },
            confirmButton = {
                TextButton(onClick = onSoftwareFallbackConfirmed) {
                    Text("Use Software Key")
                }
            },
            dismissButton = {
                TextButton(onClick = onSoftwareFallbackDismissed) {
                    Text("Cancel")
                }
            },
        )
    }
}

@Composable
private fun KeystoreStatusSection(
    securityLevel: SecurityLevel?,
    isProbing: Boolean,
    probeError: String?,
    isEnrolled: Boolean,
    showSoftwareNotice: Boolean,
) {
    val colorScheme = MaterialTheme.colorScheme
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "Device key",
                style = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.SemiBold),
                color = colorScheme.onSurface,
            )
            SecurityStatusBadge(
                securityLevel = securityLevel,
                isProbing = isProbing,
                probeError = probeError,
            )
        }

        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(16.dp),
            color = colorScheme.surfaceContainerLow,
        ) {
            Column(
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    text = "AndroidKeyStore probe",
                    style = MaterialTheme.typography.labelSmall,
                    color = colorScheme.onSurfaceVariant,
                )
                val (detailText, detailColor) = when {
                    isProbing -> "Checking key protection level…" to colorScheme.onSurfaceVariant
                    probeError != null -> probeError to colorScheme.error
                    securityLevel == SecurityLevel.STRONGBOX ->
                        "StrongBox AES-256-GCM key wraps your X25519 identity" to colorScheme.onSurface
                    securityLevel == SecurityLevel.TRUSTED_ENVIRONMENT ->
                        "TEE AES-256-GCM key wraps your X25519 identity" to colorScheme.onSurface
                    securityLevel == SecurityLevel.SOFTWARE ->
                        "Software AES-256-GCM key (no hardware isolation)" to colorScheme.onSurface
                    else -> "Key protection level unavailable" to colorScheme.onSurfaceVariant
                }
                Text(
                    text = detailText,
                    style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                    color = detailColor,
                )
            }
        }

        if (showSoftwareNotice && securityLevel == SecurityLevel.SOFTWARE) {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(16.dp),
                color = colorScheme.secondaryContainer,
            ) {
                Row(
                    modifier = Modifier.padding(16.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.Top,
                ) {
                    EnrollmentGlyph(
                        icon = EnrollmentIcon.Warning,
                        tint = colorScheme.onSecondaryContainer,
                        modifier = Modifier
                            .padding(top = 2.dp)
                            .size(20.dp),
                    )
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            text = "Software-only keystore",
                            style = MaterialTheme.typography.labelLarge,
                            color = colorScheme.onSecondaryContainer,
                        )
                        Text(
                            text = if (isEnrolled) {
                                "This device lacks hardware-backed key storage. The key is software-backed and provides weaker protection than TEE or StrongBox."
                            } else {
                                "This device lacks hardware-backed key storage. Enrolling will prompt for explicit confirmation."
                            },
                            style = MaterialTheme.typography.bodyMedium,
                            color = colorScheme.onSecondaryContainer,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SecurityStatusBadge(
    securityLevel: SecurityLevel?,
    isProbing: Boolean,
    probeError: String?,
) {
    val colorScheme = MaterialTheme.colorScheme
    val (label, icon, background, foreground) = when {
        securityLevel == SecurityLevel.STRONGBOX || securityLevel == SecurityLevel.TRUSTED_ENVIRONMENT ->
            BadgeSpec(
                label = "Hardware-backed",
                icon = EnrollmentIcon.VerifiedShield,
                background = colorScheme.tertiaryContainer,
                foreground = colorScheme.onTertiaryContainer,
            )
        securityLevel == SecurityLevel.SOFTWARE ->
            BadgeSpec(
                label = "Software-only",
                icon = EnrollmentIcon.Warning,
                background = colorScheme.secondaryContainer,
                foreground = colorScheme.onSecondaryContainer,
            )
        probeError != null ->
            BadgeSpec(
                label = "Unavailable",
                icon = EnrollmentIcon.Warning,
                background = colorScheme.errorContainer,
                foreground = colorScheme.onErrorContainer,
            )
        isProbing ->
            BadgeSpec(
                label = "Checking…",
                icon = null,
                background = colorScheme.surfaceContainerHigh,
                foreground = colorScheme.onSurfaceVariant,
            )
        else -> return
    }

    Row(
        modifier = Modifier
            .clip(CircleShape)
            .background(background)
            .padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        if (icon != null) {
            EnrollmentGlyph(
                icon = icon,
                tint = foreground,
                modifier = Modifier.size(16.dp),
            )
        }
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium),
            color = foreground,
        )
    }
}

private data class BadgeSpec(
    val label: String,
    val icon: EnrollmentIcon?,
    val background: Color,
    val foreground: Color,
)

@Composable
private fun SetupPanel(
    state: EnrollmentUiState,
    onDeviceNameChanged: (String) -> Unit,
    onEnroll: () -> Unit,
) {
    val colorScheme = MaterialTheme.colorScheme
    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(16.dp),
            color = colorScheme.surfaceContainerLowest,
            border = BorderStroke(1.dp, colorScheme.outlineVariant),
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = "Enroll this device",
                        style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.SemiBold),
                        color = colorScheme.onSurface,
                    )
                    Text(
                        text = "Choose a unique device name to generate your X25519 identity protected by AndroidKeyStore.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = colorScheme.onSurfaceVariant,
                    )
                }

                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = "Device name",
                        style = MaterialTheme.typography.labelLarge,
                        color = colorScheme.onSurface,
                    )
                    OutlinedTextField(
                        value = state.deviceName,
                        onValueChange = onDeviceNameChanged,
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        enabled = !state.isEnrolling,
                        isError = state.deviceNameError != null,
                        textStyle = MaterialTheme.typography.bodyMedium.copy(
                            fontFamily = FontFamily.Monospace,
                        ),
                        placeholder = {
                            Text(
                                text = "my-phone",
                                style = MaterialTheme.typography.bodyMedium.copy(
                                    fontFamily = FontFamily.Monospace,
                                ),
                                color = colorScheme.onSurfaceVariant.copy(alpha = 0.8f),
                            )
                        },
                        supportingText = {
                            Text(
                                text = state.deviceNameError
                                    ?: "Lowercase letters, digits, and hyphens; starts alphanumeric; max 31 chars.",
                                style = MaterialTheme.typography.labelSmall,
                            )
                        },
                        keyboardOptions = KeyboardOptions(
                            capitalization = KeyboardCapitalization.None,
                            autoCorrectEnabled = false,
                            imeAction = ImeAction.Done,
                        ),
                        keyboardActions = KeyboardActions(
                            onDone = { if (state.canEnroll) onEnroll() },
                        ),
                        shape = RoundedCornerShape(12.dp),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = colorScheme.primary,
                            unfocusedBorderColor = colorScheme.outline,
                            focusedTextColor = colorScheme.onSurface,
                            unfocusedTextColor = colorScheme.onSurface,
                            focusedContainerColor = colorScheme.surfaceContainerLow,
                            unfocusedContainerColor = colorScheme.surfaceContainerLow,
                            errorBorderColor = colorScheme.error,
                            errorSupportingTextColor = colorScheme.error,
                            focusedSupportingTextColor = colorScheme.onSurfaceVariant,
                            unfocusedSupportingTextColor = colorScheme.onSurfaceVariant,
                        ),
                    )
                }

                Button(
                    onClick = onEnroll,
                    enabled = state.canEnroll,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp),
                    shape = RoundedCornerShape(12.dp),
                    contentPadding = PaddingValues(horizontal = 24.dp, vertical = 14.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = colorScheme.primary,
                        contentColor = colorScheme.onPrimary,
                    ),
                ) {
                    if (state.isEnrolling) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp,
                            color = colorScheme.onPrimary,
                        )
                    } else {
                        EnrollmentGlyph(
                            icon = EnrollmentIcon.Key,
                            tint = LocalContentColor.current,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = if (state.isEnrolling) "Enrolling…" else "Generate key & enroll",
                        style = MaterialTheme.typography.labelLarge,
                    )
                }
            }
        }
    }
}

@Composable
private fun EnrolledPanel(
    sharedKey: SharedKey,
    isDeleting: Boolean,
    onCopy: (label: String, value: String) -> Unit,
    onDelete: () -> Unit,
) {
    val colorScheme = MaterialTheme.colorScheme
    val fingerprint = remember(sharedKey.publicKey) {
        Protocol.showFingerprint(Protocol.deviceFingerprint(sharedKey.publicKey))
    }

    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(16.dp),
            color = colorScheme.surfaceContainerLow,
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = "Enrolled identity",
                        style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.SemiBold),
                        color = colorScheme.onSurface,
                    )
                    Text(
                        text = "Single X25519 key protected by your screen lock, reused across vaults.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = colorScheme.onSurfaceVariant,
                    )
                }

                IdentityFieldRow(
                    label = "Device name",
                    value = sharedKey.deviceName.ifBlank { "—" },
                    copyValue = sharedKey.deviceName.takeIf { it.isNotBlank() },
                    singleLine = true,
                    onCopy = onCopy,
                )

                IdentityFieldRow(
                    label = "Fingerprint",
                    value = fingerprint,
                    copyValue = fingerprint,
                    onCopy = onCopy,
                )

                IdentityFieldRow(
                    label = "Public key (age X25519)",
                    value = sharedKey.publicKey,
                    copyValue = sharedKey.publicKey,
                    onCopy = onCopy,
                )
            }
        }

        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            HorizontalDivider(color = colorScheme.outlineVariant.copy(alpha = 0.6f))
            Text(
                text = "Resetting removes the AndroidKeyStore key, stored key material, and device name from this phone. Existing paired servers are kept.",
                style = MaterialTheme.typography.labelSmall,
                color = colorScheme.onSurfaceVariant,
            )
            Button(
                onClick = onDelete,
                enabled = !isDeleting,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp),
                shape = RoundedCornerShape(12.dp),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = colorScheme.errorContainer,
                    contentColor = colorScheme.onErrorContainer,
                ),
            ) {
                if (isDeleting) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        strokeWidth = 2.dp,
                        color = colorScheme.onErrorContainer,
                    )
                } else {
                    EnrollmentGlyph(
                        icon = EnrollmentIcon.Delete,
                        tint = LocalContentColor.current,
                        modifier = Modifier.size(18.dp),
                    )
                }
                Spacer(Modifier.width(8.dp))
                Text(
                    text = if (isDeleting) "Resetting…" else "Reset key & unenroll",
                    style = MaterialTheme.typography.labelLarge,
                )
            }
        }
    }
}

@Composable
private fun IdentityFieldRow(
    label: String,
    value: String,
    copyValue: String?,
    singleLine: Boolean = false,
    onCopy: (label: String, value: String) -> Unit,
) {
    val colorScheme = MaterialTheme.colorScheme
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        color = colorScheme.surfaceContainerLowest,
    ) {
        Row(
            modifier = Modifier.padding(start = 12.dp, top = 8.dp, bottom = 8.dp, end = 4.dp),
            verticalAlignment = if (singleLine) Alignment.CenterVertically else Alignment.Top,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(vertical = 4.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelSmall,
                    color = colorScheme.onSurfaceVariant,
                )
                Text(
                    text = value,
                    style = (if (singleLine) MaterialTheme.typography.bodyMedium else MaterialTheme.typography.bodySmall)
                        .copy(fontFamily = FontFamily.Monospace),
                    color = colorScheme.onSurface,
                    maxLines = if (singleLine) 1 else Int.MAX_VALUE,
                    overflow = if (singleLine) TextOverflow.Ellipsis else TextOverflow.Clip,
                )
            }
            if (copyValue != null) {
                CopyIconButton(
                    label = label,
                    value = copyValue,
                    onCopy = onCopy,
                )
            }
        }
    }
}

@Composable
private fun CopyIconButton(
    label: String,
    value: String,
    onCopy: (label: String, value: String) -> Unit,
) {
    val colorScheme = MaterialTheme.colorScheme
    var copied by remember { mutableStateOf(false) }

    LaunchedEffect(copied) {
        if (copied) {
            delay(1200.milliseconds)
            copied = false
        }
    }

    IconButton(
        onClick = {
            onCopy(label, value)
            copied = true
        },
        modifier = Modifier
            .size(48.dp)
            .semantics { contentDescription = "Copy $label" },
    ) {
        Box(
            modifier = Modifier
                .size(36.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(if (copied) colorScheme.secondaryContainer else colorScheme.surfaceContainerHigh),
            contentAlignment = Alignment.Center,
        ) {
            EnrollmentGlyph(
                icon = if (copied) EnrollmentIcon.Check else EnrollmentIcon.Copy,
                tint = if (copied) colorScheme.onSecondaryContainer else colorScheme.onSurfaceVariant,
                modifier = Modifier.size(18.dp),
            )
        }
    }
}

@Composable
private fun EnrollmentGlyph(
    icon: EnrollmentIcon,
    tint: Color,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier) {
        withTransform({ scale(size.width / 24f, size.height / 24f, Offset.Zero) }) {
            val stroke = Stroke(width = 1.9f, cap = StrokeCap.Round, join = StrokeJoin.Round)
            when (icon) {
                EnrollmentIcon.VerifiedShield -> {
                    val shield = Path().apply {
                        moveTo(12f, 2.5f)
                        lineTo(20f, 5.5f)
                        lineTo(19.5f, 12f)
                        cubicTo(19f, 16f, 16.5f, 19f, 12f, 21.5f)
                        cubicTo(7.5f, 19f, 5f, 16f, 4.5f, 12f)
                        lineTo(4f, 5.5f)
                        close()
                    }
                    drawPath(shield, tint, style = stroke)
                    val check = Path().apply {
                        moveTo(8.5f, 12f)
                        lineTo(11f, 14.5f)
                        lineTo(15.5f, 9.5f)
                    }
                    drawPath(check, tint, style = stroke)
                }

                EnrollmentIcon.Warning -> {
                    val triangle = Path().apply {
                        moveTo(12f, 3.5f)
                        lineTo(21f, 19.5f)
                        lineTo(3f, 19.5f)
                        close()
                    }
                    drawPath(triangle, tint, style = stroke)
                    drawLine(tint, Offset(12f, 9.5f), Offset(12f, 14f), strokeWidth = 1.9f, cap = StrokeCap.Round)
                    drawCircle(tint, radius = 1f, center = Offset(12f, 16.8f))
                }

                EnrollmentIcon.Key -> {
                    drawCircle(tint, radius = 3.2f, center = Offset(7f, 12f), style = stroke)
                    drawLine(tint, Offset(10.2f, 12f), Offset(21f, 12f), strokeWidth = 1.9f, cap = StrokeCap.Round)
                    drawLine(tint, Offset(17f, 12f), Offset(17f, 15.5f), strokeWidth = 1.9f, cap = StrokeCap.Round)
                    drawLine(tint, Offset(19.8f, 12f), Offset(19.8f, 14.5f), strokeWidth = 1.9f, cap = StrokeCap.Round)
                }

                EnrollmentIcon.Copy -> {
                    drawRoundRect(
                        color = tint,
                        topLeft = Offset(8.5f, 8.5f),
                        size = Size(11f, 12f),
                        cornerRadius = CornerRadius(2f, 2f),
                        style = stroke,
                    )
                    val back = Path().apply {
                        moveTo(15.5f, 8.5f)
                        lineTo(15.5f, 5.5f)
                        lineTo(5.5f, 5.5f)
                        lineTo(5.5f, 16.5f)
                        lineTo(8.5f, 16.5f)
                    }
                    drawPath(back, tint, style = stroke)
                }

                EnrollmentIcon.Check -> {
                    val check = Path().apply {
                        moveTo(5f, 12.5f)
                        lineTo(10f, 17.5f)
                        lineTo(19f, 7f)
                    }
                    drawPath(check, tint, style = stroke)
                }

                EnrollmentIcon.Delete -> {
                    drawLine(tint, Offset(4.5f, 7f), Offset(19.5f, 7f), strokeWidth = 1.9f, cap = StrokeCap.Round)
                    drawLine(tint, Offset(9f, 4.5f), Offset(15f, 4.5f), strokeWidth = 1.9f, cap = StrokeCap.Round)
                    val body = Path().apply {
                        moveTo(6.5f, 7f)
                        lineTo(7.5f, 20f)
                        lineTo(16.5f, 20f)
                        lineTo(17.5f, 7f)
                    }
                    drawPath(body, tint, style = stroke)
                    drawLine(tint, Offset(10.2f, 10.5f), Offset(10.5f, 16.5f), strokeWidth = 1.7f, cap = StrokeCap.Round)
                    drawLine(tint, Offset(13.8f, 10.5f), Offset(13.5f, 16.5f), strokeWidth = 1.7f, cap = StrokeCap.Round)
                }
            }
        }
    }
}

private const val PREVIEW_PUBLIC_KEY =
    "age1ql3z7hjy54pw3hyww5ayyfg7zqgvc7w3j2elw8zmrj2kg5sfn9aqmcac8p"

@Preview(name = "Enrollment Setup", showBackground = true, widthDp = 390)
@Composable
private fun EnrollmentSetupPreview() {
    KeyApproveTheme(darkTheme = false) {
        EnrollmentContent(
            state = EnrollmentUiState(
                isLoadingSharedKey = false,
                isProbingSecurityLevel = false,
                detectedSecurityLevel = SecurityLevel.TRUSTED_ENVIRONMENT,
            ),
            onDeviceNameChanged = {},
            onEnroll = {},
            onDelete = {},
            onSoftwareFallbackConfirmed = {},
            onSoftwareFallbackDismissed = {},
        )
    }
}

@Preview(name = "Enrollment Setup (Software-only)", showBackground = true, widthDp = 390)
@Composable
private fun EnrollmentSetupSoftwarePreview() {
    KeyApproveTheme(darkTheme = false) {
        EnrollmentContent(
            state = EnrollmentUiState(
                deviceName = "pixel-9-pro",
                isLoadingSharedKey = false,
                isProbingSecurityLevel = false,
                detectedSecurityLevel = SecurityLevel.SOFTWARE,
            ),
            onDeviceNameChanged = {},
            onEnroll = {},
            onDelete = {},
            onSoftwareFallbackConfirmed = {},
            onSoftwareFallbackDismissed = {},
        )
    }
}

@Preview(name = "Enrollment Enrolled", showBackground = true, widthDp = 390, heightDp = 920)
@Composable
private fun EnrollmentEnrolledPreview() {
    KeyApproveTheme(darkTheme = false) {
        EnrollmentContent(
            state = EnrollmentUiState(
                sharedKey = SharedKey(
                    publicKey = PREVIEW_PUBLIC_KEY,
                    securityLevel = SecurityLevel.TRUSTED_ENVIRONMENT,
                    deviceName = "pixel-9-pro",
                ),
                isLoadingSharedKey = false,
                isProbingSecurityLevel = false,
                detectedSecurityLevel = SecurityLevel.TRUSTED_ENVIRONMENT,
            ),
            onDeviceNameChanged = {},
            onEnroll = {},
            onDelete = {},
            onSoftwareFallbackConfirmed = {},
            onSoftwareFallbackDismissed = {},
        )
    }
}

@Preview(
    name = "Enrollment Enrolled (Dark)",
    showBackground = true,
    widthDp = 390,
    heightDp = 920,
    uiMode = Configuration.UI_MODE_NIGHT_YES,
)
@Composable
private fun EnrollmentEnrolledDarkPreview() {
    KeyApproveTheme(darkTheme = true) {
        EnrollmentContent(
            state = EnrollmentUiState(
                sharedKey = SharedKey(
                    publicKey = PREVIEW_PUBLIC_KEY,
                    securityLevel = SecurityLevel.STRONGBOX,
                    deviceName = "pixel-9-pro",
                ),
                isLoadingSharedKey = false,
                isProbingSecurityLevel = false,
                detectedSecurityLevel = SecurityLevel.STRONGBOX,
            ),
            onDeviceNameChanged = {},
            onEnroll = {},
            onDelete = {},
            onSoftwareFallbackConfirmed = {},
            onSoftwareFallbackDismissed = {},
        )
    }
}
