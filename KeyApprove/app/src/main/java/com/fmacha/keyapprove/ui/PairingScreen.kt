package com.fmacha.keyapprove.ui

import android.content.res.Configuration
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.fmacha.keyapprove.R
import com.fmacha.keyapprove.pairing.PairingConfig
import com.fmacha.keyapprove.pairing.scan.PairingQrScanner
import com.fmacha.keyapprove.ui.theme.KeyApproveTheme

private const val MASKED_TOPIC = "••••••••••••••••••••••"

@Composable
fun PairingScreen(
    viewModel: PairingViewModel,
    enrollmentState: EnrollmentUiState,
    onGoToEnrollment: () -> Unit,
    modifier: Modifier = Modifier,
    isActive: Boolean = true,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val enrolledDeviceName = enrollmentState.sharedKey?.deviceName?.takeIf { it.isNotEmpty() }

    LaunchedEffect(isActive) {
        if (!isActive) viewModel.onScreenInactive()
    }

    val configPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) viewModel.onConfigFileSelected(uri, enrolledDeviceName)
    }

    PairingContent(
        state = state,
        keyEnrolled = enrolledDeviceName != null,
        keyLoading = enrollmentState.isLoadingSharedKey,
        scanner = {
            PairingQrScanner(
                onScannedText = { text -> viewModel.onQrScanned(text, enrolledDeviceName) },
                onFailure = viewModel::onScanFailure,
                onCancel = viewModel::onScanCancelled,
                modifier = Modifier.fillMaxWidth(),
            )
        },
        modifier = modifier,
        onGoToEnrollment = onGoToEnrollment,
        onScanRequested = viewModel::onScanRequested,
        onImportRequested = { configPicker.launch(arrayOf("*/*")) },
        onDeletePairing = viewModel::onDeletePairing,
    )
}

@Composable
internal fun PairingContent(
    state: PairingUiState,
    keyEnrolled: Boolean,
    keyLoading: Boolean,
    scanner: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    onGoToEnrollment: () -> Unit = {},
    onScanRequested: () -> Unit = {},
    onImportRequested: () -> Unit = {},
    onDeletePairing: (String) -> Unit = {},
) {
    val colorScheme = MaterialTheme.colorScheme
    var revealedTopics by remember { mutableStateOf<Set<String>>(emptySet()) }
    val canPair = keyEnrolled && !state.isLoadingPairings && !state.isImporting

    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(colorScheme.surface)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        PairingOverview(
            serverCount = if (state.isLoadingPairings) null else state.pairings.size,
            keyEnrolled = keyEnrolled,
            keyLoading = keyLoading,
        )

        if (!keyLoading && !keyEnrolled) {
            EnrollmentPrerequisiteAlert(onGoToEnrollment)
        }

        if (state.isScanning) {
            AppCard(color = colorScheme.surfaceContainerLow) {
                CardTitle("Scan pairing QR")
                scanner()
            }
        } else {
            ActionButton(
                text = "Scan pairing QR",
                icon = R.drawable.ic_qr_code_scanner,
                onClick = onScanRequested,
                enabled = canPair,
            )
            ActionButton(
                text = if (state.isImporting) "Importing…" else "Import unlock.conf",
                icon = R.drawable.ic_upload_file,
                onClick = onImportRequested,
                enabled = canPair,
                colors = filledButtonColors(colorScheme.secondaryContainer, colorScheme.onSecondaryContainer),
            )
        }

        state.status?.let { SuccessBanner(it) }
        state.error?.let { ErrorBanner(it) }

        when {
            state.isLoadingPairings || keyLoading -> BusyCard("Loading…")

            state.pairings.isEmpty() -> CenteredMessageCard(
                icon = R.drawable.ic_link_off,
                iconBackground = colorScheme.surfaceContainerHigh,
                iconTint = colorScheme.onSurfaceVariant,
                title = "No servers paired yet",
                message = "Scan a pairing QR code or import an unlock.conf file containing " +
                        "the server’s transport URL, topic, and host label.",
            )

            else -> Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                state.pairings.forEach { config ->
                    key(config.hostLabel) {
                        PairedServerCard(
                            config = config,
                            topicVisible = config.hostLabel in revealedTopics,
                            enabled = config.hostLabel !in state.updatingPairings,
                            onToggleTopic = {
                                revealedTopics = if (config.hostLabel in revealedTopics) {
                                    revealedTopics - config.hostLabel
                                } else {
                                    revealedTopics + config.hostLabel
                                }
                            },
                            onDelete = { onDeletePairing(config.hostLabel) },
                        )
                    }
                }
            }
        }
    }
}

// ---- Overview and prerequisite

@Composable
private fun PairingOverview(serverCount: Int?, keyEnrolled: Boolean, keyLoading: Boolean) {
    val colorScheme = MaterialTheme.colorScheme
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            modifier = Modifier
                .weight(1f)
                .padding(end = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                "Paired servers",
                style = MaterialTheme.typography.headlineSmall,
                color = colorScheme.onSurface,
                modifier = Modifier.alignByBaseline(),
            )
            if (serverCount != null) {
                Text(
                    if (serverCount == 1) "1 server" else "$serverCount servers",
                    style = MaterialTheme.typography.labelSmall,
                    color = colorScheme.onSurfaceVariant,
                    modifier = Modifier.alignByBaseline(),
                )
            }
        }
        if (!keyLoading) {
            if (keyEnrolled) {
                StatusBadge(
                    label = "Key enrolled",
                    icon = R.drawable.ic_verified_user,
                    container = colorScheme.tertiaryContainer,
                    content = colorScheme.onTertiaryContainer,
                )
            } else {
                StatusBadge(
                    label = "Key not enrolled",
                    icon = R.drawable.ic_key_off,
                    container = colorScheme.errorContainer,
                    content = colorScheme.onErrorContainer,
                )
            }
        }
    }
}

@Composable
private fun EnrollmentPrerequisiteAlert(onGoToEnrollment: () -> Unit) {
    val colorScheme = MaterialTheme.colorScheme
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = colorScheme.secondaryContainer,
        contentColor = colorScheme.onSecondaryContainer,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.Top,
            ) {
                AppGlyph(
                    R.drawable.ic_key,
                    colorScheme.onSecondaryContainer,
                    Modifier
                        .padding(top = 2.dp)
                        .size(20.dp),
                )
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("Enroll your device key first", style = MaterialTheme.typography.labelLarge)
                    Text(
                        "Generate an X25519 key on the Enrollment tab before pairing a vault server.",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
            }
            Button(
                onClick = onGoToEnrollment,
                shape = RoundedCornerShape(12.dp),
                colors = filledButtonColors(colorScheme.primary, colorScheme.onPrimary),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
            ) {
                Text("Go to Enrollment", style = MaterialTheme.typography.labelLarge)
                Spacer(Modifier.width(4.dp))
                AppGlyph(R.drawable.ic_arrow_forward, LocalContentColor.current, Modifier.size(18.dp))
            }
        }
    }
}

// ---- Server card

@Composable
private fun PairedServerCard(
    config: PairingConfig,
    topicVisible: Boolean,
    enabled: Boolean,
    onToggleTopic: () -> Unit,
    onDelete: () -> Unit,
) {
    val colorScheme = MaterialTheme.colorScheme
    val monoSmall = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace)

    AppCard(color = colorScheme.surfaceContainerLow) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                modifier = Modifier.weight(1f),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier
                        .size(36.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(colorScheme.secondaryContainer),
                    contentAlignment = Alignment.Center,
                ) {
                    AppGlyph(R.drawable.ic_dns, colorScheme.onSecondaryContainer, Modifier.size(20.dp))
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        config.hostLabel,
                        style = MaterialTheme.typography.titleLarge,
                        color = colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        config.ntfy,
                        style = monoSmall,
                        color = colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            SquareIconButton(
                icon = R.drawable.ic_delete,
                contentDescription = "Remove ${config.hostLabel}",
                enabled = enabled,
                onClick = onDelete,
            )
        }

        Surface(
            shape = RoundedCornerShape(12.dp),
            color = colorScheme.surfaceContainerLowest,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Row(
                modifier = Modifier.padding(12.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        "ntfy topic",
                        style = MaterialTheme.typography.labelSmall,
                        color = colorScheme.onSurfaceVariant,
                    )
                    Text(
                        if (topicVisible) config.topic else MASKED_TOPIC,
                        style = monoSmall,
                        color = colorScheme.onSurface,
                    )
                }
                Box(
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .clip(RoundedCornerShape(8.dp))
                        .background(colorScheme.surfaceContainerHigh)
                        .clickable(
                            enabled = enabled,
                            role = Role.Button,
                            onClickLabel = (if (topicVisible) "Hide" else "Show") + " topic for ${config.hostLabel}",
                            onClick = onToggleTopic,
                        )
                        .padding(horizontal = 12.dp, vertical = 4.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        if (topicVisible) "Hide" else "Show",
                        style = MaterialTheme.typography.labelSmall,
                        color = colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

@Composable
private fun SquareIconButton(
    @DrawableRes icon: Int,
    contentDescription: String,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val colorScheme = MaterialTheme.colorScheme
    Box(
        modifier = Modifier
            .minimumInteractiveComponentSize()
            .size(36.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(colorScheme.surfaceContainerHigh)
            .clickable(
                enabled = enabled,
                role = Role.Button,
                onClickLabel = contentDescription,
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        AppGlyph(
            icon = icon,
            tint = colorScheme.onSurfaceVariant.copy(alpha = if (enabled) 1f else 0.45f),
            modifier = Modifier.size(18.dp),
            contentDescription = contentDescription,
        )
    }
}

// ---- Previews

private val previewServers = listOf(
    PairingConfig(
        ntfy = "https://ntfy.fmacha.dev",
        topic = "ka-fedora-7f92c81a4e0b",
        hostLabel = "fedora-vault-01",
    ),
    PairingConfig(
        ntfy = "https://ntfy.sh",
        topic = "ka-backup-39d1a04f8c22",
        hostLabel = "prod-backup-02",
    ),
)

@Composable
private fun PairingPreview(
    state: PairingUiState,
    keyEnrolled: Boolean = true,
    keyLoading: Boolean = false,
    darkTheme: Boolean = false,
) {
    KeyApproveTheme(darkTheme = darkTheme) {
        PairingContent(
            state = state,
            keyEnrolled = keyEnrolled,
            keyLoading = keyLoading,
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

@Preview(name = "Pairing - Paired servers", showBackground = true, widthDp = 390, heightDp = 800)
@Composable
private fun PairingPairedPreview() = PairingPreview(
    PairingUiState(pairings = previewServers, isLoadingPairings = false),
)

@Preview(name = "Pairing - Empty", showBackground = true, widthDp = 390, heightDp = 700)
@Composable
private fun PairingEmptyPreview() = PairingPreview(PairingUiState(isLoadingPairings = false))

@Preview(name = "Pairing - Key not enrolled", showBackground = true, widthDp = 390, heightDp = 860)
@Composable
private fun PairingNoKeyPreview() = PairingPreview(
    PairingUiState(isLoadingPairings = false),
    keyEnrolled = false,
)

@Preview(name = "Pairing - Loading", showBackground = true, widthDp = 390)
@Composable
private fun PairingLoadingPreview() = PairingPreview(PairingUiState(isLoadingPairings = true))

@Preview(name = "Pairing - Scanning", showBackground = true, widthDp = 390, heightDp = 640)
@Composable
private fun PairingScanningPreview() = PairingPreview(
    PairingUiState(isLoadingPairings = false, isScanning = true),
)

@Preview(name = "Pairing - Importing", showBackground = true, widthDp = 390, heightDp = 640)
@Composable
private fun PairingImportingPreview() = PairingPreview(
    PairingUiState(pairings = previewServers, isLoadingPairings = false, isImporting = true),
)

@Preview(name = "Pairing - Status and error", showBackground = true, widthDp = 390, heightDp = 900)
@Composable
private fun PairingMessagesPreview() = PairingPreview(
    PairingUiState(
        pairings = previewServers,
        isLoadingPairings = false,
        status = "Paired with fedora-vault-01.",
        error = "A server labelled 'prod-backup-02' is already paired",
    ),
)

@Preview(
    name = "Pairing - Paired servers (Dark)",
    showBackground = true,
    widthDp = 390,
    heightDp = 800,
    uiMode = Configuration.UI_MODE_NIGHT_YES,
)
@Composable
private fun PairingPairedDarkPreview() = PairingPreview(
    PairingUiState(pairings = previewServers, isLoadingPairings = false),
    darkTheme = true,
)

@Preview(name = "Pairing - Large font", showBackground = true, widthDp = 360, fontScale = 2f)
@Composable
private fun PairingLargeFontPreview() = PairingPreview(
    PairingUiState(pairings = previewServers, isLoadingPairings = false),
)