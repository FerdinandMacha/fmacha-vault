package com.fmacha.keyapprove.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.res.Configuration
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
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
import kotlinx.coroutines.delay
import kotlin.time.Duration.Companion.milliseconds

private data class EnrollmentPalette(
    val primary: Color,
    val onPrimary: Color,
    val secondaryContainer: Color,
    val onSecondaryContainer: Color,
    val tertiaryContainer: Color,
    val onTertiaryContainer: Color,
    val error: Color,
    val errorContainer: Color,
    val onErrorContainer: Color,
    val surface: Color,
    val surfaceContainerLowest: Color,
    val surfaceContainerLow: Color,
    val surfaceContainer: Color,
    val surfaceContainerHigh: Color,
    val onSurface: Color,
    val onSurfaceVariant: Color,
    val outline: Color,
    val outlineVariant: Color,
)

private val LightEnrollmentPalette = EnrollmentPalette(
    primary = Color(0xFF662A00),
    onPrimary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFFEC2A2),
    onSecondaryContainer = Color(0xFF794D35),
    tertiaryContainer = Color(0xFF8A3C00),
    onTertiaryContainer = Color(0xFFFFF1EB),
    error = Color(0xFFBA1A1A),
    errorContainer = Color(0xFFFFDAD6),
    onErrorContainer = Color(0xFF93000A),
    surface = Color(0xFFFFF8F6),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFFFF1EB),
    surfaceContainer = Color(0xFFFCEAE2),
    surfaceContainerHigh = Color(0xFFF7E5DD),
    onSurface = Color(0xFF231A15),
    onSurfaceVariant = Color(0xFF55433A),
    outline = Color(0xFF887368),
    outlineVariant = Color(0xFFDBC1B5),
)

private val DarkEnrollmentPalette = EnrollmentPalette(
    primary = Color(0xFFFFB68E),
    onPrimary = Color(0xFF542200),
    secondaryContainer = Color(0xFF683F27),
    onSecondaryContainer = Color(0xFFE5AC8D),
    tertiaryContainer = Color(0xFF5C3317),
    onTertiaryContainer = Color(0xFFFFDCC4),
    error = Color(0xFFFFB4AB),
    errorContainer = Color(0xFF93000A),
    onErrorContainer = Color(0xFFFFDAD6),
    surface = Color(0xFF1A120D),
    surfaceContainerLowest = Color(0xFF140C08),
    surfaceContainerLow = Color(0xFF231A15),
    surfaceContainer = Color(0xFF271E19),
    surfaceContainerHigh = Color(0xFF322823),
    onSurface = Color(0xFFF1DFD7),
    onSurfaceVariant = Color(0xFFDBC1B5),
    outline = Color(0xFFA38C81),
    outlineVariant = Color(0xFF55433A),
)

@Composable
private fun enrollmentPalette(): EnrollmentPalette =
    if (isSystemInDarkTheme()) DarkEnrollmentPalette else LightEnrollmentPalette

private enum class EnrollmentIcon {
    VerifiedShield,
    Warning,
    Key,
    Copy,
    Check,
    Terminal,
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
    val palette = enrollmentPalette()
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
            .background(palette.surface)
            .padding(horizontal = 16.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        KeystoreStatusSection(
            securityLevel = effectiveLevel,
            isProbing = state.isProbingSecurityLevel,
            probeError = state.securityProbeError,
            palette = palette,
        )

        when {
            state.isLoadingSharedKey -> {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = palette.surfaceContainerLow,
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
                            color = palette.primary,
                        )
                        Text(
                            "Loading device key…",
                            style = MaterialTheme.typography.bodyMedium,
                            color = palette.onSurfaceVariant,
                        )
                    }
                }
            }

            state.sharedKey == null -> {
                SetupPanel(
                    state = state,
                    palette = palette,
                    onDeviceNameChanged = onDeviceNameChanged,
                    onEnroll = onEnroll,
                )
            }

            else -> {
                EnrolledPanel(
                    sharedKey = state.sharedKey,
                    isDeleting = state.isDeleting,
                    palette = palette,
                    onCopy = copyToClipboard,
                    onDelete = onDelete,
                )
            }
        }

        state.error?.let { error ->
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = palette.errorContainer,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    text = error,
                    modifier = Modifier.padding(12.dp),
                    color = palette.onErrorContainer,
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
    palette: EnrollmentPalette,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "Device key",
                style = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.SemiBold),
                color = palette.onSurface,
            )
            SecurityStatusBadge(
                securityLevel = securityLevel,
                isProbing = isProbing,
                probeError = probeError,
                palette = palette,
            )
        }

        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(16.dp),
            color = palette.surfaceContainerLow,
        ) {
            Column(
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    text = "AndroidKeyStore probe",
                    style = MaterialTheme.typography.labelSmall,
                    color = palette.onSurfaceVariant,
                )
                val (detailText, detailColor) = when {
                    isProbing -> "Checking key protection level…" to palette.onSurfaceVariant
                    probeError != null -> probeError to palette.error
                    securityLevel == SecurityLevel.STRONGBOX ->
                        "StrongBox AES-256-GCM key wraps your X25519 identity" to palette.onSurface
                    securityLevel == SecurityLevel.TRUSTED_ENVIRONMENT ->
                        "TEE AES-256-GCM key wraps your X25519 identity" to palette.onSurface
                    securityLevel == SecurityLevel.SOFTWARE ->
                        "Software AES-256-GCM key (no hardware isolation)" to palette.onSurface
                    else -> "Key protection level unavailable" to palette.onSurfaceVariant
                }
                Text(
                    text = detailText,
                    style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                    color = detailColor,
                )
            }
        }
    }
}

@Composable
private fun SecurityStatusBadge(
    securityLevel: SecurityLevel?,
    isProbing: Boolean,
    probeError: String?,
    palette: EnrollmentPalette,
) {
    val (label, icon, background, foreground) = when {
        securityLevel == SecurityLevel.STRONGBOX || securityLevel == SecurityLevel.TRUSTED_ENVIRONMENT ->
            BadgeSpec(
                label = "Hardware-backed",
                icon = EnrollmentIcon.VerifiedShield,
                background = palette.secondaryContainer,
                foreground = palette.onSecondaryContainer,
            )
        securityLevel == SecurityLevel.SOFTWARE ->
            BadgeSpec(
                label = "Software-only",
                icon = EnrollmentIcon.Warning,
                background = palette.tertiaryContainer,
                foreground = palette.onTertiaryContainer,
            )
        probeError != null ->
            BadgeSpec(
                label = "Unavailable",
                icon = EnrollmentIcon.Warning,
                background = palette.errorContainer,
                foreground = palette.onErrorContainer,
            )
        isProbing ->
            BadgeSpec(
                label = "Checking…",
                icon = null,
                background = palette.surfaceContainerHigh,
                foreground = palette.onSurfaceVariant,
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
    palette: EnrollmentPalette,
    onDeviceNameChanged: (String) -> Unit,
    onEnroll: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        if (state.detectedSecurityLevel == SecurityLevel.SOFTWARE) {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(16.dp),
                color = palette.tertiaryContainer,
            ) {
                Row(
                    modifier = Modifier.padding(16.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.Top,
                ) {
                    EnrollmentGlyph(
                        icon = EnrollmentIcon.Warning,
                        tint = palette.onTertiaryContainer,
                        modifier = Modifier
                            .padding(top = 2.dp)
                            .size(20.dp),
                    )
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            text = "Software-only keystore",
                            style = MaterialTheme.typography.labelLarge,
                            color = palette.onTertiaryContainer,
                        )
                        Text(
                            text = "This device lacks hardware-backed key storage. Enrolling will prompt for explicit confirmation.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = palette.onTertiaryContainer,
                        )
                    }
                }
            }
        }

        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(16.dp),
            color = palette.surfaceContainerLowest,
            border = BorderStroke(1.dp, palette.outlineVariant),
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = "Enroll this device",
                        style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.SemiBold),
                        color = palette.onSurface,
                    )
                    Text(
                        text = "Choose a unique device name to generate your X25519 identity protected by AndroidKeyStore.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = palette.onSurfaceVariant,
                    )
                }

                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = "Device name",
                        style = MaterialTheme.typography.labelLarge,
                        color = palette.onSurface,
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
                                color = palette.onSurfaceVariant.copy(alpha = 0.8f),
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
                            focusedBorderColor = palette.primary,
                            unfocusedBorderColor = palette.outline,
                            focusedTextColor = palette.onSurface,
                            unfocusedTextColor = palette.onSurface,
                            focusedContainerColor = palette.surfaceContainerLow,
                            unfocusedContainerColor = palette.surfaceContainerLow,
                            errorBorderColor = palette.error,
                            errorSupportingTextColor = palette.error,
                            focusedSupportingTextColor = palette.onSurfaceVariant,
                            unfocusedSupportingTextColor = palette.onSurfaceVariant,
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
                        containerColor = palette.primary,
                        contentColor = palette.onPrimary,
                    ),
                ) {
                    if (state.isEnrolling) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp,
                            color = palette.onPrimary,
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
    palette: EnrollmentPalette,
    onCopy: (label: String, value: String) -> Unit,
    onDelete: () -> Unit,
) {
    val fingerprint = remember(sharedKey.publicKey) {
        Protocol.showFingerprint(Protocol.deviceFingerprint(sharedKey.publicKey))
    }
    val registerName = sharedKey.deviceName.ifBlank { "<device-name>" }
    val registerCommand = "device-register.py $registerName ${sharedKey.publicKey}"
    val registerCommandPreview = "device-register.py $registerName ${sharedKey.publicKey.take(10)}…"

    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(16.dp),
            color = palette.surfaceContainerLow,
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = "Enrolled identity",
                        style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.SemiBold),
                        color = palette.onSurface,
                    )
                    Text(
                        text = "Single X25519 key protected by your screen lock, reused across vaults.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = palette.onSurfaceVariant,
                    )
                }

                IdentityFieldRow(
                    label = "Device name",
                    value = sharedKey.deviceName.ifBlank { "—" },
                    copyValue = sharedKey.deviceName.takeIf { it.isNotBlank() },
                    palette = palette,
                    singleLine = true,
                    onCopy = onCopy,
                )

                IdentityFieldRow(
                    label = "Fingerprint",
                    value = fingerprint,
                    copyValue = fingerprint,
                    palette = palette,
                    onCopy = onCopy,
                )

                IdentityFieldRow(
                    label = "Public key (age X25519)",
                    value = sharedKey.publicKey,
                    copyValue = sharedKey.publicKey,
                    palette = palette,
                    onCopy = onCopy,
                )
            }
        }

        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(16.dp),
            color = palette.surfaceContainer,
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    EnrollmentGlyph(
                        icon = EnrollmentIcon.Terminal,
                        tint = palette.primary,
                        modifier = Modifier.size(20.dp),
                    )
                    Text(
                        text = "Register on your vault server",
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                        color = palette.onSurface,
                    )
                }

                Text(
                    text = "Run on any vault host to authorize this device.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = palette.onSurfaceVariant,
                )

                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    color = palette.surfaceContainerLowest,
                ) {
                    Row(
                        modifier = Modifier.padding(start = 12.dp, top = 4.dp, bottom = 4.dp, end = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = registerCommandPreview,
                            modifier = Modifier.weight(1f),
                            style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                            color = palette.onSurface,
                        )
                        CopyIconButton(
                            label = "Registration command",
                            value = registerCommand,
                            palette = palette,
                            onCopy = onCopy,
                        )
                    }
                }

                Text(
                    text = "Compare the fingerprint printed by the server against this screen before confirming.",
                    style = MaterialTheme.typography.labelSmall,
                    color = palette.onSurfaceVariant,
                )
            }
        }

        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            HorizontalDivider(color = palette.outlineVariant.copy(alpha = 0.6f))
            Text(
                text = "Resetting removes the AndroidKeyStore key, stored key material, and device name from this phone. Existing paired servers are kept.",
                style = MaterialTheme.typography.labelSmall,
                color = palette.onSurfaceVariant,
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
                    containerColor = palette.errorContainer,
                    contentColor = palette.onErrorContainer,
                ),
            ) {
                if (isDeleting) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        strokeWidth = 2.dp,
                        color = palette.onErrorContainer,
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
    palette: EnrollmentPalette,
    singleLine: Boolean = false,
    onCopy: (label: String, value: String) -> Unit,
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        color = palette.surfaceContainerLowest,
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
                    color = palette.onSurfaceVariant,
                )
                Text(
                    text = value,
                    style = (if (singleLine) MaterialTheme.typography.bodyMedium else MaterialTheme.typography.bodySmall)
                        .copy(fontFamily = FontFamily.Monospace),
                    color = palette.onSurface,
                    maxLines = if (singleLine) 1 else Int.MAX_VALUE,
                    overflow = if (singleLine) TextOverflow.Ellipsis else TextOverflow.Clip,
                )
            }
            if (copyValue != null) {
                CopyIconButton(
                    label = label,
                    value = copyValue,
                    palette = palette,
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
    palette: EnrollmentPalette,
    onCopy: (label: String, value: String) -> Unit,
) {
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
                .background(if (copied) palette.secondaryContainer else palette.surfaceContainerHigh),
            contentAlignment = Alignment.Center,
        ) {
            EnrollmentGlyph(
                icon = if (copied) EnrollmentIcon.Check else EnrollmentIcon.Copy,
                tint = if (copied) palette.onSecondaryContainer else palette.onSurfaceVariant,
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

                EnrollmentIcon.Terminal -> {
                    drawRoundRect(
                        color = tint,
                        topLeft = Offset(3f, 4.5f),
                        size = Size(18f, 15f),
                        cornerRadius = CornerRadius(2.5f, 2.5f),
                        style = stroke,
                    )
                    val chevron = Path().apply {
                        moveTo(7f, 9.5f)
                        lineTo(10.5f, 12f)
                        lineTo(7f, 14.5f)
                    }
                    drawPath(chevron, tint, style = stroke)
                    drawLine(tint, Offset(12.5f, 14.5f), Offset(17f, 14.5f), strokeWidth = 1.9f, cap = StrokeCap.Round)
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
    MaterialTheme {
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
    MaterialTheme {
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
    MaterialTheme {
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
    MaterialTheme {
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
