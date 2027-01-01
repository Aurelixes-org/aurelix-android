package link.aurelixes.android.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import link.aurelixes.android.R
import link.aurelixes.android.core.shared.AppNotice
import link.aurelixes.android.ui.i18n.localizedMessage
import link.aurelixes.android.ui.theme.AurelixMetrics
import link.aurelixes.android.ui.theme.AurelixTheme

/**
 * Single root-level floating notice host shared across every screen in the app.
 * Ensures consistent styling, auto-dismiss animation, and a manual dismiss button everywhere.
 */
@Composable
internal fun AurelixNoticeHost(
    notice: AppNotice?,
    onDismiss: () -> Unit,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    var displayedNotice by remember { mutableStateOf(notice) }
    if (notice != null) {
        displayedNotice = notice
    }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .statusBarsPadding()
            .padding(horizontal = 16.dp, vertical = 10.dp),
        contentAlignment = Alignment.TopCenter,
    ) {
        AnimatedVisibility(
            visible = notice != null,
            enter = fadeIn() + slideInVertically { -it / 2 },
            exit = fadeOut() + slideOutVertically { -it / 2 },
        ) {
            val active = displayedNotice ?: return@AnimatedVisibility
            NoticeCard(
                notice = active,
                actionLabel = actionLabel,
                onAction = onAction,
                onDismiss = onDismiss,
            )
        }
    }
}

@Composable
private fun NoticeCard(
    notice: AppNotice,
    actionLabel: String?,
    onAction: (() -> Unit)?,
    onDismiss: () -> Unit,
) {
    val colors = AurelixTheme.colors
    val isPositive = when (notice) {
        is AppNotice.ProfileRefreshed,
        AppNotice.ProfileUnchanged,
        AppNotice.SignedInPlaceholder,
        AppNotice.SignedOut,
        AppNotice.DeviceRemoved,
        is AppNotice.UpdateAvailable,
        AppNotice.UpdateUpToDate,
        AppNotice.ConnectRequiredForLatencyTest,
        is AppNotice.CustomRuleApplied,
        AppNotice.CustomRulesCleared,
        -> true
        else -> false
    }

    val shape = RoundedCornerShape(AurelixMetrics.cardRadius)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .shadow(elevation = 6.dp, shape = shape)
            .clip(shape)
            .background(if (isPositive) colors.infoBg else colors.dangerBg)
            .border(
                width = AurelixMetrics.hairline,
                color = if (isPositive) colors.info else colors.danger,
                shape = shape,
            )
            .padding(start = 14.dp, end = 6.dp, top = 10.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            text = notice.localizedMessage(),
            style = MaterialTheme.typography.bodyMedium,
            color = if (isPositive) colors.info else colors.danger,
            modifier = Modifier.weight(1f),
        )
        if (actionLabel != null && onAction != null) {
            TextButton(onClick = onAction) {
                Text(
                    text = actionLabel,
                    style = MaterialTheme.typography.labelMedium,
                    color = colors.accentText,
                )
            }
        }
        IconButton(
            onClick = onDismiss,
            modifier = Modifier.size(32.dp),
        ) {
            Icon(
                imageVector = Icons.Default.Close,
                contentDescription = stringResource(R.string.action_dismiss),
                tint = if (isPositive) colors.info else colors.danger,
                modifier = Modifier.size(16.dp),
            )
        }
    }
}
