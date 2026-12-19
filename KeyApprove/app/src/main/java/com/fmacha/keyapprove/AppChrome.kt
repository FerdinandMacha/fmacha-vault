package com.fmacha.keyapprove

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.fmacha.keyapprove.ui.ApprovalStep

private enum class AppIcon {
    Shield,
    Lock,
    Server,
    Key,
    CheckCircle,
    ErrorCircle,
}

internal object AppPages {
    const val APPROVE = 0
    const val SERVERS = 1
    const val ENROLLMENT = 2
    const val COUNT = 3
}

private data class AppDestination(
    val label: String,
    val page: Int,
    val icon: AppIcon,
)

internal enum class AppHeaderBadgeTone {
    Success,
    Error,
}

internal data class AppHeaderBadge(
    val label: String,
    val tone: AppHeaderBadgeTone,
)

internal data class AppHeaderContent(
    val subtitle: String,
    val stages: List<String> = emptyList(),
    val selectedStage: String? = null,
    val badge: AppHeaderBadge? = null,
)

private val appDestinations = listOf(
    AppDestination("Approve", AppPages.APPROVE, AppIcon.Lock),
    AppDestination("Servers", AppPages.SERVERS, AppIcon.Server),
    AppDestination("Enrollment", AppPages.ENROLLMENT, AppIcon.Key),
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AppHeader(content: AppHeaderContent) {
    val colorScheme = MaterialTheme.colorScheme
    TopAppBar(
        title = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(36.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(colorScheme.primary),
                    contentAlignment = Alignment.Center,
                ) {
                    AppGlyph(AppIcon.Shield, colorScheme.onPrimary, Modifier.size(20.dp))
                }
                Spacer(Modifier.width(8.dp))
                Column {
                    Text(
                        "KeyApprove",
                        color = colorScheme.onSurface,
                        style = MaterialTheme.typography.titleMedium,
                    )
                    Text(
                        content.subtitle,
                        color = colorScheme.onSurfaceVariant,
                        style = MaterialTheme.typography.labelSmall,
                    )
                }
            }
        },
        actions = {
            val badge = content.badge
            when {
                badge != null -> HeaderStatusBadge(badge = badge)
                content.stages.isNotEmpty() -> HeaderStageIndicator(
                    stages = content.stages,
                    selectedStage = content.selectedStage,
                )
            }
        },
        colors = TopAppBarDefaults.topAppBarColors(containerColor = colorScheme.surface),
    )
}

@Composable
private fun HeaderStageIndicator(stages: List<String>, selectedStage: String?) {
    val colorScheme = MaterialTheme.colorScheme
    Surface(
        modifier = Modifier.padding(end = 8.dp),
        color = colorScheme.surfaceContainerHigh,
        shape = CircleShape,
    ) {
        Row(modifier = Modifier.padding(3.dp)) {
            stages.forEach { label ->
                val selected = selectedStage == label
                Box(
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(if (selected) colorScheme.primary else Color.Transparent)
                        .padding(horizontal = 8.dp, vertical = 6.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        label,
                        color = if (selected) colorScheme.onPrimary else colorScheme.onSurfaceVariant,
                        style = MaterialTheme.typography.labelSmall,
                        fontSize = 11.sp,
                    )
                }
            }
        }
    }
}

@Composable
private fun HeaderStatusBadge(badge: AppHeaderBadge) {
    val colorScheme = MaterialTheme.colorScheme
    val (background, foreground, icon) = when (badge.tone) {
        AppHeaderBadgeTone.Success -> Triple(
            colorScheme.tertiaryContainer,
            colorScheme.onTertiaryContainer,
            AppIcon.CheckCircle,
        )
        AppHeaderBadgeTone.Error -> Triple(
            colorScheme.errorContainer,
            colorScheme.onErrorContainer,
            AppIcon.ErrorCircle,
        )
    }
    Row(
        modifier = Modifier
            .padding(end = 12.dp)
            .clip(CircleShape)
            .background(background)
            .padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        AppGlyph(
            icon = icon,
            tint = foreground,
            modifier = Modifier.size(16.dp),
        )
        Text(
            text = badge.label,
            color = foreground,
            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium),
        )
    }
}

@Composable
internal fun AppBottomBar(currentPage: Int, onSelectPage: (Int) -> Unit) {
    val colorScheme = MaterialTheme.colorScheme
    val dividerColor = colorScheme.outlineVariant.copy(alpha = 0.6f)
    NavigationBar(
        modifier = Modifier.drawBehind {
            drawLine(
                color = dividerColor,
                start = Offset(0f, 0f),
                end = Offset(size.width, 0f),
                strokeWidth = 1.dp.toPx(),
            )
        },
        containerColor = colorScheme.surfaceContainerLow,
        tonalElevation = 0.dp,
    ) {
        appDestinations.forEach { destination ->
            val selected = currentPage == destination.page
            NavigationBarItem(
                selected = selected,
                onClick = { onSelectPage(destination.page) },
                icon = {
                    Box(
                        modifier = Modifier
                            .width(56.dp)
                            .height(32.dp)
                            .clip(CircleShape)
                            .background(if (selected) colorScheme.secondaryContainer else Color.Transparent),
                        contentAlignment = Alignment.Center,
                    ) {
                        AppGlyph(
                            icon = destination.icon,
                            tint = if (selected) colorScheme.onSecondaryContainer else colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(22.dp),
                        )
                    }
                },
                label = { Text(destination.label, style = MaterialTheme.typography.labelSmall) },
                colors = NavigationBarItemDefaults.colors(
                    selectedIconColor = colorScheme.onSecondaryContainer,
                    selectedTextColor = colorScheme.primary,
                    unselectedIconColor = colorScheme.onSurfaceVariant,
                    unselectedTextColor = colorScheme.onSurfaceVariant,
                    indicatorColor = Color.Transparent,
                ),
            )
        }
    }
}

@Composable
private fun AppGlyph(icon: AppIcon, tint: Color, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier) {
        withTransform({ scale(size.width / 24f, size.height / 24f, Offset.Zero) }) {
            val stroke = Stroke(width = 1.8f, cap = StrokeCap.Round, join = StrokeJoin.Round)
            when (icon) {
                AppIcon.Shield -> {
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
                    drawCircle(tint, radius = 1.5f, center = Offset(12f, 11.5f), style = stroke)
                }

                AppIcon.Lock -> {
                    val shackle = Path().apply {
                        moveTo(8f, 10f)
                        lineTo(8f, 8f)
                        cubicTo(8f, 2.5f, 16f, 2.5f, 16f, 8f)
                        lineTo(16f, 10f)
                    }
                    drawPath(shackle, tint, style = stroke)
                    drawRoundRect(
                        color = tint,
                        topLeft = Offset(5.5f, 10f),
                        size = Size(13f, 11f),
                        cornerRadius = CornerRadius(2f, 2f),
                        style = stroke,
                    )
                    drawCircle(tint, radius = 1f, center = Offset(12f, 14f))
                    drawLine(tint, Offset(12f, 15f), Offset(12f, 17f), strokeWidth = 1.6f)
                }

                AppIcon.Server -> {
                    drawRoundRect(
                        color = tint,
                        topLeft = Offset(4.5f, 4f),
                        size = Size(15f, 6f),
                        cornerRadius = CornerRadius(1f, 1f),
                        style = stroke,
                    )
                    drawRoundRect(
                        color = tint,
                        topLeft = Offset(4.5f, 14f),
                        size = Size(15f, 6f),
                        cornerRadius = CornerRadius(1f, 1f),
                        style = stroke,
                    )
                    drawCircle(tint, radius = 0.8f, center = Offset(7.5f, 7f))
                    drawCircle(tint, radius = 0.8f, center = Offset(7.5f, 17f))
                    drawLine(tint, Offset(10f, 7f), Offset(17f, 7f), strokeWidth = 1.3f)
                    drawLine(tint, Offset(10f, 17f), Offset(17f, 17f), strokeWidth = 1.3f)
                }

                AppIcon.Key -> {
                    drawCircle(tint, radius = 3.2f, center = Offset(7f, 12f), style = stroke)
                    drawLine(tint, Offset(10.2f, 12f), Offset(21f, 12f), strokeWidth = 1.8f)
                    drawLine(tint, Offset(17f, 12f), Offset(17f, 15f), strokeWidth = 1.8f)
                    drawLine(tint, Offset(19.5f, 12f), Offset(19.5f, 14f), strokeWidth = 1.8f)
                }

                AppIcon.CheckCircle -> {
                    drawCircle(tint, radius = 9.2f, center = Offset(12f, 12f), style = stroke)
                    val check = Path().apply {
                        moveTo(8f, 12.2f)
                        lineTo(10.8f, 15f)
                        lineTo(16f, 9.5f)
                    }
                    drawPath(check, tint, style = stroke)
                }

                AppIcon.ErrorCircle -> {
                    drawCircle(tint, radius = 9.2f, center = Offset(12f, 12f), style = stroke)
                    drawLine(tint, Offset(12f, 7.5f), Offset(12f, 13f), strokeWidth = 1.8f, cap = StrokeCap.Round)
                    drawCircle(tint, radius = 1f, center = Offset(12f, 16.3f))
                }
            }
        }
    }
}
