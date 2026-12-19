package com.idanplusil.tv.ui.vod

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.idanplusil.resolver.vod.VodError
import com.idanplusil.tv.R
import com.idanplusil.tv.ui.common.BrandSpinner
import com.idanplusil.tv.ui.common.LoadingPane
import com.idanplusil.tv.ui.common.MessagePane
import com.idanplusil.tv.ui.common.isCompactWidth
import com.idanplusil.tv.ui.common.isTelevision
import com.idanplusil.tv.ui.common.screenMarginHorizontal
import com.idanplusil.tv.ui.common.screenMarginVertical
import com.idanplusil.tv.ui.theme.BrandColors

/** The background, insets and title block every VOD screen shares with the channel grid. */
@Composable
fun VodFrame(
    title: String,
    subtitle: String? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    Box(
        Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .background(
                Brush.radialGradient(
                    colors = listOf(BrandColors.Orange.copy(alpha = 0.06f), MaterialTheme.colorScheme.background),
                    center = Offset(0f, 0f),
                    radius = 1400f,
                )
            )
            .windowInsetsPadding(WindowInsets.safeDrawing)
    ) {
        Column(Modifier.fillMaxSize()) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .padding(
                        start = screenMarginHorizontal(),
                        end = screenMarginHorizontal(),
                        top = screenMarginVertical(),
                        bottom = 8.dp,
                    )
            ) {
                Text(
                    title,
                    modifier = Modifier.fillMaxWidth(),
                    style = (if (isCompactWidth()) MaterialTheme.typography.titleMedium else MaterialTheme.typography.headlineSmall)
                        .catalogueText(),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (subtitle != null) {
                    Text(
                        subtitle,
                        modifier = Modifier.fillMaxWidth(),
                        style = MaterialTheme.typography.labelMedium.catalogueText(),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                    )
                }
            }
            content()
        }
    }
}

/** Loading and failure states for a catalogue screen; [content] renders once there is data. */
@Composable
fun <T> LoadableContent(
    state: Loadable<T>,
    onRetry: () -> Unit,
    onBack: () -> Unit,
    /** A spinner instead of the full-screen lockup, for a pane inside a screen that is already up. */
    compactLoading: Boolean = false,
    content: @Composable (T) -> Unit,
) {
    when (state) {
        Loadable.Loading -> if (compactLoading) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { BrandSpinner() }
        } else {
            LoadingPane(stringResource(R.string.vod_loading))
        }
        is Loadable.Failed -> MessagePane(
            title = stringResource(R.string.vod_error_title),
            detail = stringResource(state.error.messageRes()),
            // Retrying a bot check straight away is what gets a client flagged
            // for longer; offer only the way back.
            actionLabel = if (state.error != VodError.Blocked) stringResource(R.string.action_retry) else stringResource(R.string.action_back),
            onAction = if (state.error != VodError.Blocked) onRetry else onBack,
            secondaryLabel = if (state.error != VodError.Blocked) stringResource(R.string.action_back) else null,
            onSecondary = if (state.error != VodError.Blocked) onBack else null,
        )
        is Loadable.Ready -> content(state.value)
    }
}

/** Card width for catalogue rows and grids: bigger on a TV, two-up on a portrait phone. */
@Composable
fun vodCardWidth(): Dp = when {
    isTelevision() -> 200.dp
    isCompactWidth() -> 156.dp
    else -> 180.dp
}
