package com.fmacha.keyapprove.ui

import android.content.res.Configuration
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.ButtonDefaults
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
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.fmacha.keyapprove.KeyStoreStatus
import com.fmacha.keyapprove.keys.SecurityLevel
import com.fmacha.keyapprove.pairing.PairingConfig
import com.fmacha.keyapprove.pairing.scan.PairingQrScanner
import com.fmacha.keyapprove.repository.SharedKey
import com.fmacha.keyapprove.ui.theme.KeyApproveTheme

@Composable
fun PairingScreen(
    viewModel: PairingViewModel,
    keyStoreStatus: KeyStoreStatus,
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

    val configPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            viewModel.onConfigFileSelected(uri, enrolledDeviceName)
        }
    }

    PairingContent(
        state = state,
        keyStoreStatus = keyStoreStatus,
        enrollmentState = enrollmentState,
        onGoToEnrollment = onGoToEnrollment,
        onScanRequested = viewModel::onScanRequested,
        onScanCancelled = viewModel::onScanCancelled,
        onScanFailure = viewModel::onScanFailure,
        onQrScanned = { text ->
            viewModel.onQrScanned(text, enrolledDeviceName)
        },
        onImportRequested = {
            configPicker.launch(arrayOf("*/*"))
        },
        onDeletePairing = viewModel::onDeletePairing,
        onUseEnrolledDeviceName = viewModel::onUseEnrolledDeviceName,
        modifier = modifier,
    )
}

@Composable
internal fun PairingContent(
    state: PairingUiState,
    keyStoreStatus: KeyStoreStatus,
    enrollmentState: EnrollmentUiState,
    onGoToEnrollment: () -> Unit = {},
    onScanRequested: () -> Unit = {},
    onScanCancelled: () -> Unit = {},
    onScanFailure: () -> Unit = {},
    onQrScanned: (String) -> Unit = {},
    onImportRequested: () -> Unit = {},
    onDeletePairing: (String) -> Unit = {},
    onUseEnrolledDeviceName: (String, String) -> Unit = { _, _ -> },
    modifier: Modifier = Modifier,
) {
    var revealedTopics by remember { mutableStateOf<Set<String>>(emptySet()) }

    val enrolledDeviceName = enrollmentState.sharedKey?.deviceName?.takeIf { it.isNotEmpty() }
    val keyEnrolled = enrolledDeviceName != null
    val keyStoreSupported = keyStoreStatus is KeyStoreStatus.Available
    val canPair = keyStoreSupported &&
            keyEnrolled &&
            !state.isLoadingPairings &&
            !state.isImporting

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        PairingSectionHeader(
            keyEnrolled = keyEnrolled,
            keyStoreSupported = keyStoreSupported,
            pairingCount = state.pairings.size,
            keyStoreStatus = keyStoreStatus,
        )

        if (!keyEnrolled) {
            EnrollmentPrerequisiteAlert(onGoToEnrollment = onGoToEnrollment)
        }

        if (state.isScanning) {
            PairingQrScanner(
                onScannedText = onQrScanned,
                onFailure = onScanFailure,
                onCancel = onScanCancelled,
                modifier = Modifier.fillMaxWidth(),
            )
        } else {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Button(
                    onClick = onScanRequested,
                    enabled = canPair,
                    modifier = Modifier.weight(1f),
                ) {
                    Text("Scan pairing QR")
                }

                OutlinedButton(
                    onClick = onImportRequested,
                    enabled = canPair,
                    modifier = Modifier.weight(1f),
                ) {
                    Text(if (state.isImporting) "Importing…" else "Import unlock.conf")
                }
            }
        }

        when {
            state.isLoadingPairings || enrollmentState.isLoadingSharedKey -> {
                Text("Loading…")
            }

            state.pairings.isEmpty() -> {
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text("No servers paired yet")
                        Text(
                            "Scan a pairing QR code or import an unlock.conf file containing " +
                                    "the server's transport URL, topic, and host label."
                        )
                    }
                }
            }

            else -> {
                state.pairings.forEach { config ->
                    val topicIsVisible = config.hostLabel in revealedTopics
                    val isUpdating = config.hostLabel in state.updatingPairings

                    PairedServerCard(
                        config = config,
                        topicVisible = topicIsVisible,
                        isUpdating = isUpdating,
                        enrolledDeviceName = enrolledDeviceName,
                        onToggleTopic = {
                            revealedTopics = if (topicIsVisible) {
                                revealedTopics - config.hostLabel
                            } else {
                                revealedTopics + config.hostLabel
                            }
                        },
                        onDelete = { onDeletePairing(config.hostLabel) },
                        onUseEnrolledDeviceName = { deviceName ->
                            onUseEnrolledDeviceName(config.hostLabel, deviceName)
                        },
                    )
                }
            }
        }

        state.status?.let { Text(it) }

        state.error?.let {
            Text(it, color = MaterialTheme.colorScheme.error)
        }

        Spacer(Modifier.height(8.dp))
    }
}

@Composable
private fun PairingSectionHeader(
    keyEnrolled: Boolean,
    keyStoreSupported: Boolean,
    pairingCount: Int,
    keyStoreStatus: KeyStoreStatus,
) {
    val colorScheme = MaterialTheme.colorScheme
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = "Paired servers",
                style = MaterialTheme.typography.headlineMedium,
            )
            if (keyEnrolled) {
                Surface(
                    color = MaterialTheme.colorScheme.tertiaryContainer,
                    shape = RoundedCornerShape(20.dp),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Canvas(
                            modifier = Modifier.size(16.dp),
                        ) {
                            drawCircle(
                                color = colorScheme.onTertiaryContainer,
                                radius = size.minDimension / 2,
                            )
                            drawPath(
                                Path().apply {
                                    addOval(
                                        Rect(-8f, -8f, 8f, 8f)
                                    )
                                },
                                color = colorScheme.tertiaryContainer,
                                style = Stroke(width = 2f),
                            )
                        }
                        Text(
                            text = "Key enrolled",
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontWeight = FontWeight.Medium,
                                color = MaterialTheme.colorScheme.onTertiaryContainer,
                            ),
                        )
                    }
                }
            } else {
                Surface(
                    color = MaterialTheme.colorScheme.errorContainer,
                    shape = RoundedCornerShape(20.dp),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Canvas(
                            modifier = Modifier.size(16.dp),
                        ) {
                            drawCircle(
                                color = colorScheme.onErrorContainer,
                                radius = size.minDimension / 2,
                            )
                            drawPath(
                                Path().apply {
                                    moveTo(-6f, -3f)
                                    lineTo(0f, 3f)
                                    lineTo(6f, -3f)
                                },
                                color = colorScheme.errorContainer,
                                style = Stroke(width = 2f, cap = StrokeCap.Round),
                            )
                        }
                        Text(
                            text = "Key not enrolled",
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontWeight = FontWeight.Medium,
                                color = MaterialTheme.colorScheme.onErrorContainer,
                            ),
                        )
                    }
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Device key store",
                    style = MaterialTheme.typography.labelSmall.copy(
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    ),
                )
                Text(
                    text = when (keyStoreStatus) {
                        is KeyStoreStatus.Available -> "Supported: true"
                        KeyStoreStatus.Checking -> "Checking…"
                        KeyStoreStatus.ScreenLockRequired -> "Screen lock required"
                        is KeyStoreStatus.Unavailable -> "Unavailable"
                    },
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            Text(
                text = if (pairingCount == 1) "1 server" else "$pairingCount servers",
                style = MaterialTheme.typography.bodySmall.copy(
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                ),
            )
        }
    }
}

@Composable
private fun EnrollmentPrerequisiteAlert(onGoToEnrollment: () -> Unit) {
    val colorScheme = MaterialTheme.colorScheme
    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = colorScheme.secondaryContainer,
        shape = RoundedCornerShape(12.dp),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.Top,
            ) {
                Canvas(
                    modifier = Modifier.size(20.dp).align(Alignment.Top),
                ) {
                    drawCircle(
                        color = colorScheme.onSecondaryContainer,
                        radius = size.minDimension / 2,
                    )
                    drawPath(
                        Path().apply {
                            moveTo(0f, -7f)
                            lineTo(0f, 7f)
                            moveTo(-7f, 0f)
                            lineTo(7f, 0f)
                        },
                        color = colorScheme.secondaryContainer,
                        style = Stroke(width = 2f, cap = StrokeCap.Round),
                    )
                }
                Column(
                    modifier = Modifier.weight(1f).padding(start = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        text = "Enroll your device key first",
                        style = MaterialTheme.typography.labelLarge.copy(
                            fontWeight = FontWeight.Medium,
                        ),
                    )
                    Text(
                        text = "Generate a device key on the Enrollment tab before pairing a vault server.",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
            }
            Button(
                onClick = onGoToEnrollment,
                enabled = true,
                colors = ButtonDefaults.buttonColors(
                    containerColor = colorScheme.primary,
                    contentColor = colorScheme.onPrimary,
                ),
            ) {
                Text("Go to Enrollment")
            }
        }
    }
}

@Composable
private fun PairedServerCard(
    config: PairingConfig,
    topicVisible: Boolean,
    isUpdating: Boolean,
    enrolledDeviceName: String?,
    onToggleTopic: () -> Unit,
    onDelete: () -> Unit,
    onUseEnrolledDeviceName: (String) -> Unit,
) {
    val colorScheme = MaterialTheme.colorScheme
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Surface(
                    color = MaterialTheme.colorScheme.secondaryContainer,
                    shape = RoundedCornerShape(8.dp),
                ) {
                    Canvas(
                        modifier = Modifier.size(36.dp),
                    ) {
                        drawRoundRect(
                            color = colorScheme.onSecondaryContainer,
                            topLeft = Offset(4.5f, 4f),
                            size = Size(15f, 6f),
                            cornerRadius = CornerRadius(1f, 1f),
                            style = Stroke(width = 1.8f),
                        )
                        drawRoundRect(
                            color = colorScheme.onSecondaryContainer,
                            topLeft = Offset(4.5f, 14f),
                            size = Size(15f, 6f),
                            cornerRadius = CornerRadius(1f, 1f),
                            style = Stroke(width = 1.8f),
                        )
                        drawCircle(
                            color = colorScheme.onSecondaryContainer,
                            radius = 0.8f,
                            center = Offset(7.5f, 7f),
                        )
                        drawCircle(
                            color = colorScheme.onSecondaryContainer,
                            radius = 0.8f,
                            center = Offset(7.5f, 17f),
                        )
                        drawLine(
                            color = colorScheme.onSecondaryContainer,
                            start = Offset(10f, 7f),
                            end = Offset(17f, 7f),
                            strokeWidth = 1.3f,
                        )
                        drawLine(
                            color = colorScheme.onSecondaryContainer,
                            start = Offset(10f, 17f),
                            end = Offset(17f, 17f),
                            strokeWidth = 1.3f,
                        )
                    }
                }

                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Text(
                        text = config.hostLabel,
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 1,
                    )
                    Text(
                        text = config.ntfy,
                        style = MaterialTheme.typography.bodySmall.copy(
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        ),
                        maxLines = 1,
                    )
                }

                Surface(
                    modifier = Modifier
                        .size(32.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .clickable(
                            enabled = !isUpdating,
                            onClick = onDelete,
                        ),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    shape = RoundedCornerShape(8.dp),
                ) {
                    Canvas(
                        modifier = Modifier.fillMaxSize(),
                    ) {
                        val stroke = Stroke(width = 1.8f, cap = StrokeCap.Round, join = StrokeJoin.Round)
                        drawPath(
                            Path().apply {
                                moveTo(6f, 6f)
                                lineTo(18f, 18f)
                                moveTo(18f, 6f)
                                lineTo(6f, 18f)
                            },
                            color = colorScheme.onSurfaceVariant,
                            style = stroke,
                        )
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = "ntfy topic",
                    style = MaterialTheme.typography.labelSmall.copy(
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    ),
                )
                Text(
                    text = if (topicVisible) config.topic else "••••••••••••••••••••••",
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 2,
                )
                Spacer(modifier = Modifier.weight(1f))
            }

            if (config.deviceName == null) {
                Text(
                    "Device name missing. Approval will fail for this pairing.",
                    color = MaterialTheme.colorScheme.error,
                )

                if (enrolledDeviceName != null) {
                    Button(
                        onClick = { onUseEnrolledDeviceName(enrolledDeviceName) },
                        enabled = !isUpdating,
                    ) {
                        Text("Use enrolled device name")
                    }
                }
            } else {
                Text("Device: ${config.deviceName}")
            }

            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                TextButton(
                    onClick = onToggleTopic,
                    enabled = !isUpdating,
                ) {
                    Text(if (topicVisible) "Hide topic" else "Show topic")
                }

                TextButton(
                    onClick = onDelete,
                    enabled = !isUpdating,
                ) {
                    Text(if (isUpdating) "Working…" else "Remove pairing")
                }
            }
        }
    }
}

private val previewSharedKey = SharedKey(
    publicKey = "age1ql3z7hjy54pw3hyww5ayyfg7zqgvc7w3j2elw8zmrj2kg5sfn9aqmcac8p",
    securityLevel = SecurityLevel.TRUSTED_ENVIRONMENT,
    deviceName = "pixel-9-pro",
)

private fun previewEnrollmentState(sharedKey: SharedKey?): EnrollmentUiState = EnrollmentUiState(
    sharedKey = sharedKey,
    deviceName = sharedKey?.deviceName.orEmpty(),
    isLoadingSharedKey = false,
    isProbingSecurityLevel = false,
    detectedSecurityLevel = sharedKey?.securityLevel ?: SecurityLevel.TRUSTED_ENVIRONMENT,
)

private fun previewPairings(): List<PairingConfig> = listOf(
    PairingConfig(
        ntfy = "https://ntfy.fmacha.dev",
        topic = "fmacha-vault-topic-0001",
        hostLabel = "fedora-vault-01",
        deviceName = "pixel-9-pro",
    ),
    PairingConfig(
        ntfy = "https://ntfy.sh",
        topic = "fmacha-vault-topic-0002",
        hostLabel = "prod-backup-02",
        deviceName = null,
    ),
)

@Preview(name = "Pairing Not Enrolled", showBackground = true, widthDp = 390)
@Composable
private fun PairingNotEnrolledPreview() {
    KeyApproveTheme(darkTheme = false) {
        PairingContent(
            state = PairingUiState(
                isLoadingPairings = false,
            ),
            keyStoreStatus = KeyStoreStatus.Available(SecurityLevel.TRUSTED_ENVIRONMENT),
            enrollmentState = previewEnrollmentState(null),
        )
    }
}

@Preview(name = "Pairing Enrolled Empty", showBackground = true, widthDp = 390)
@Composable
private fun PairingEnrolledEmptyPreview() {
    KeyApproveTheme(darkTheme = false) {
        PairingContent(
            state = PairingUiState(
                isLoadingPairings = false,
            ),
            keyStoreStatus = KeyStoreStatus.Available(SecurityLevel.TRUSTED_ENVIRONMENT),
            enrollmentState = previewEnrollmentState(previewSharedKey),
        )
    }
}

@Preview(name = "Pairing Enrolled With Servers", showBackground = true, widthDp = 390, heightDp = 900)
@Composable
private fun PairingEnrolledWithServersPreview() {
    KeyApproveTheme(darkTheme = false) {
        PairingContent(
            state = PairingUiState(
                pairings = previewPairings(),
                isLoadingPairings = false,
                status = "Paired with fedora-vault-01.",
            ),
            keyStoreStatus = KeyStoreStatus.Available(SecurityLevel.TRUSTED_ENVIRONMENT),
            enrollmentState = previewEnrollmentState(previewSharedKey),
        )
    }
}

@Preview(name = "Pairing Loading", showBackground = true, widthDp = 390)
@Composable
private fun PairingLoadingPreview() {
    KeyApproveTheme(darkTheme = false) {
        PairingContent(
            state = PairingUiState(
                isLoadingPairings = true,
            ),
            keyStoreStatus = KeyStoreStatus.Checking,
            enrollmentState = previewEnrollmentState(null),
        )
    }
}

@Preview(name = "Pairing Error", showBackground = true, widthDp = 390)
@Composable
private fun PairingErrorPreview() {
    KeyApproveTheme(darkTheme = false) {
        PairingContent(
            state = PairingUiState(
                isLoadingPairings = false,
                error = "Could not read the saved pairings.",
            ),
            keyStoreStatus = KeyStoreStatus.Available(SecurityLevel.TRUSTED_ENVIRONMENT),
            enrollmentState = previewEnrollmentState(previewSharedKey),
        )
    }
}

@Preview(name = "Pairing Screen Lock Required", showBackground = true, widthDp = 390)
@Composable
private fun PairingScreenLockRequiredPreview() {
    KeyApproveTheme(darkTheme = false) {
        PairingContent(
            state = PairingUiState(
                isLoadingPairings = false,
            ),
            keyStoreStatus = KeyStoreStatus.ScreenLockRequired,
            enrollmentState = previewEnrollmentState(previewSharedKey),
        )
    }
}

@Preview(
    name = "Pairing Enrolled Dark",
    showBackground = true,
    widthDp = 390,
    heightDp = 900,
    uiMode = Configuration.UI_MODE_NIGHT_YES,
)
@Composable
private fun PairingEnrolledDarkPreview() {
    KeyApproveTheme(darkTheme = true) {
        PairingContent(
            state = PairingUiState(
                pairings = previewPairings(),
                isLoadingPairings = false,
            ),
            keyStoreStatus = KeyStoreStatus.Available(SecurityLevel.TRUSTED_ENVIRONMENT),
            enrollmentState = previewEnrollmentState(previewSharedKey),
        )
    }
}