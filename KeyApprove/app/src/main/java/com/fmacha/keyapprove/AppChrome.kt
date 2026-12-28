package com.fmacha.keyapprove

import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.fmacha.keyapprove.ui.AppGlyph
import com.fmacha.keyapprove.ui.StatusBadge

internal object AppPages {
    const val APPROVE = 0
    const val SERVERS = 1
    const val ENROLLMENT = 2
    const val COUNT = 3
}

private data class AppDestination(
    val label: String,
    val page: Int,
    @DrawableRes val icon: Int,
    @DrawableRes val selectedIcon: Int,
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
    AppDestination("Approve", AppPages.APPROVE, R.drawable.ic_lock_open, R.drawable.ic_lock_open_filled),
    AppDestination("Servers", AppPages.SERVERS, R.drawable.ic_dns, R.drawable.ic_dns_filled),
    AppDestination("Enrollment", AppPages.ENROLLMENT, R.drawable.ic_key, R.drawable.ic_key_filled),
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AppHeader(content: AppHeaderContent) {
    val colorScheme = MaterialTheme.colorScheme
    val dividerColor = colorScheme.outlineVariant.copy(alpha = 0.6f)
    TopAppBar(
        modifier = Modifier.drawBehind {
            val strokeWidth = 1.dp.toPx()
            drawLine(
                color = dividerColor,
                start = Offset(0f, size.height - strokeWidth / 2),
                end = Offset(size.width, size.height - strokeWidth / 2),
                strokeWidth = strokeWidth,
            )
        },
        title = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(36.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(colorScheme.primary),
                    contentAlignment = Alignment.Center,
                ) {
                    AppGlyph(R.drawable.ic_shield_lock, colorScheme.onPrimary, Modifier.size(20.dp))
                }
                Spacer(Modifier.width(8.dp))
                Column {
                    Text(
                        "KeyApprove",
                        color = colorScheme.onSurface,
                        style = MaterialTheme.typography.titleLarge,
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
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        label,
                        color = if (selected) colorScheme.onPrimary else colorScheme.onSurfaceVariant,
                        style = MaterialTheme.typography.labelSmall,
                    )
                }
            }
        }
    }
}

@Composable
private fun HeaderStatusBadge(badge: AppHeaderBadge) {
    val colorScheme = MaterialTheme.colorScheme
    when (badge.tone) {
        AppHeaderBadgeTone.Success -> StatusBadge(
            label = badge.label,
            icon = R.drawable.ic_check_circle,
            container = colorScheme.tertiaryContainer,
            content = colorScheme.onTertiaryContainer,
            modifier = Modifier.padding(end = 12.dp),
        )
        AppHeaderBadgeTone.Error -> StatusBadge(
            label = badge.label,
            icon = R.drawable.ic_error,
            container = colorScheme.errorContainer,
            content = colorScheme.onErrorContainer,
            modifier = Modifier.padding(end = 12.dp),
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
                            icon = if (selected) destination.selectedIcon else destination.icon,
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