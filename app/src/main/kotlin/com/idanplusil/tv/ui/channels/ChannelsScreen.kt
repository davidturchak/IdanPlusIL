package com.idanplusil.tv.ui.channels

import androidx.activity.compose.BackHandler
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.BorderStroke
import androidx.tv.material3.Border
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import com.idanplusil.resolver.model.Channel
import com.idanplusil.resolver.vod.VodProvider
import com.idanplusil.tv.ui.vod.VodCard
import androidx.compose.ui.layout.ContentScale
import com.idanplusil.tv.BuildConfig
import com.idanplusil.tv.R
import com.idanplusil.tv.data.config.ConfigError
import com.idanplusil.tv.ui.common.LoadingPane
import com.idanplusil.tv.ui.common.MessagePane
import com.idanplusil.tv.ui.common.isCompactWidth
import com.idanplusil.tv.ui.common.isFocusDriven
import com.idanplusil.tv.ui.common.isTelevision
import com.idanplusil.tv.ui.common.screenMarginHorizontal
import com.idanplusil.tv.ui.common.screenMarginVertical
import com.idanplusil.tv.ui.common.touchClickable
import com.idanplusil.tv.ui.theme.BrandColors
import com.idanplusil.tv.ui.common.BrandLockup

@Composable
fun ChannelsScreen(
    state: ChannelsUiState,
    onChannelClick: (Channel) -> Unit,
    onRetry: () -> Unit,
    updateState: UpdateUiState = UpdateUiState.Hidden(),
    updateActions: UpdateActions? = null,
    tab: HomeTab = HomeTab.Live,
    onTabSelected: (HomeTab) -> Unit = {},
    onProviderClick: (VodProvider) -> Unit = {},
) {
    // Hoisted so the scroll position survives the grid being swapped for the
    // update pane and back.
    val gridState = rememberLazyGridState()

    val paneVisible = updateActions != null && updateState.showsPane
    val vodAvailable = (state as? ChannelsUiState.Content)?.vodProviders?.isNotEmpty() == true
    val activeTab = if (vodAvailable) tab else HomeTab.Live
    // On the VOD tab, Back returns to the channels rather than leaving the app.
    BackHandler(enabled = !paneVisible && activeTab == HomeTab.Vod) { onTabSelected(HomeTab.Live) }
    // Without this, Back on the update pane finishes the Activity - it exits the app.
    BackHandler(enabled = paneVisible) {
        when (updateState) {
            is UpdateUiState.Downloading -> updateActions?.onCancel?.invoke()
            is UpdateUiState.Available,
            is UpdateUiState.ReadyToInstall,
            is UpdateUiState.NeedsPermission -> updateActions?.onLater?.invoke()
            else -> updateActions?.onDismiss?.invoke()
        }
    }

    Box(
        Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            // One static brush, allocated once. No animated gradients, no blur -
            // it stops the screen reading as an empty black rectangle and costs
            // nothing per frame.
            .background(
                Brush.radialGradient(
                    colors = listOf(BrandColors.Orange.copy(alpha = 0.06f), MaterialTheme.colorScheme.background),
                    center = Offset(0f, 0f),
                    radius = 1400f,
                )
            )
            // Phones and tablets draw edge to edge; the backgrounds above reach
            // the bars, the content stays clear of the status bar, gesture bar
            // and any cutout. On a TV these insets are zero.
            .windowInsetsPadding(WindowInsets.safeDrawing)
    ) {
        // The pane replaces the grid outright: an update may be the fix for a
        // broken grid, and a scrim over focusable cards is a D-pad trap.
        if (paneVisible) {
            UpdatePane(updateState, updateActions!!)
        } else when (state) {
            ChannelsUiState.Loading ->
                LoadingPane(stringResource(R.string.loading_channels))

            ChannelsUiState.Empty -> MessagePane(
                title = stringResource(R.string.channels_empty_title),
                detail = stringResource(R.string.channels_empty_detail),
                actionLabel = stringResource(R.string.action_retry),
                onAction = onRetry,
            )

            is ChannelsUiState.Error -> MessagePane(
                title = stringResource(R.string.channels_error_title),
                detail = stringResource(state.reason.messageRes()),
                actionLabel = stringResource(R.string.action_retry),
                onAction = onRetry,
            )

            is ChannelsUiState.Content -> ChannelGrid(
                state = state,
                gridState = gridState,
                onChannelClick = onChannelClick,
                updateLabel = if (updateActions != null) updateState.headerLabel() else null,
                onCheckUpdates = updateActions?.onCheck,
                tab = activeTab,
                onTabSelected = onTabSelected,
                onProviderClick = onProviderClick,
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ChannelGrid(
    state: ChannelsUiState.Content,
    gridState: LazyGridState,
    onChannelClick: (Channel) -> Unit,
    updateLabel: String?,
    onCheckUpdates: (() -> Unit)?,
    tab: HomeTab,
    onTabSelected: (HomeTab) -> Unit,
    onProviderClick: (VodProvider) -> Unit,
) {
    val firstItemFocus = remember { FocusRequester() }
    val tv = isTelevision()
    val focusDriven = isFocusDriven()
    val marginH = screenMarginHorizontal()
    val marginV = screenMarginVertical()
    val gap = if (tv) 20.dp else 12.dp

    // While the viewer is moving along the tab row, a grid that appears must not
    // take focus for itself - the tab follows focus, and focus stays on the tabs.
    var tabsFocused by remember { mutableStateOf(false) }

    Column(Modifier.fillMaxSize()) {
        Header(
            stale = state.stale,
            updateLabel = updateLabel,
            onCheckUpdates = onCheckUpdates,
        )

        if (state.vodProviders.isNotEmpty()) {
            HomeTabs(selected = tab, onSelect = onTabSelected, onFocusedChange = { tabsFocused = it })
        }

        Crossfade(targetState = tab, animationSpec = tween(TAB_FADE_MS), label = "home-tab") { shown ->
        if (shown == HomeTab.Vod) {
            VodProviderGrid(state.vodProviders, onProviderClick, autoFocus = !tabsFocused)
            return@Crossfade
        }

        LazyVerticalGrid(
            // Card width is pinned to 140-160dp and the column count follows
            // the window. On a 960dp TV layout minus the 48dp safe area each
            // side that is the same five ~157dp columns as before (a box that
            // reports a wider dp layout gets more, not wider, cards); a portrait
            // phone gets two, a landscape phone four, a 10" tablet seven.
            columns = GridCells.Adaptive(minSize = CARD_MIN_WIDTH),
            state = gridState,
            contentPadding = PaddingValues(
                start = marginH,
                end = marginH,
                top = 8.dp,
                bottom = marginV,
            ),
            horizontalArrangement = Arrangement.spacedBy(gap),
            verticalArrangement = Arrangement.spacedBy(gap + 4.dp),
            modifier = Modifier
                .fillMaxSize()
                // Send focus to the first card when focus enters the grid, and
                // restore the previously focused card on the way back from the
                // player.
                // runCatching: on a two-column phone with a keyboard attached
                // the first card may be scrolled out of composition.
                .focusProperties { onEnter = { runCatching { firstItemFocus.requestFocus() } } },
        ) {
            items(state.channels, key = { it.id }) { channel ->
                ChannelCard(
                    channel = channel,
                    onClick = { onChannelClick(channel) },
                    modifier = if (channel.id == state.channels.first().id) {
                        Modifier.focusRequester(firstItemFocus)
                    } else {
                        Modifier
                    },
                )
            }
        }
        }
    }

    // Only a D-pad viewer needs a starting point. In touch mode a programmatic
    // focus would leave the first card permanently ringed and scaled; when the
    // viewer later leaves touch mode the platform assigns focus itself, so the
    // mode is read once here rather than keyed on.
    //
    // On opening, the platform hands its first focus to the first focusable view -
    // the Live tab - so this one ignores where focus is and starts on the first card.
    LaunchedEffect(state.channels.isNotEmpty()) {
        if (tab == HomeTab.Live && focusDriven && state.channels.isNotEmpty()) firstItemFocus.requestFocusWhenReady()
    }
    // Back to Live later: from the VOD grid (its cards are gone) start on the first
    // card; from the tab row, leave focus on the tabs.
    LaunchedEffect(tab) {
        if (tab == HomeTab.Live && !tabsFocused && focusDriven && state.channels.isNotEmpty()) {
            firstItemFocus.requestFocusWhenReady()
        }
    }
}

/**
 * Live / VOD. On a remote a tab is selected by moving onto it - no OK press -
 * and the content below crossfades. Entering the row (Up from a grid, Down from
 * the header) lands on the selected tab, so arriving never switches the screen;
 * only moving along the row does. A tap selects on touch screens.
 */
@Composable
private fun HomeTabs(selected: HomeTab, onSelect: (HomeTab) -> Unit, onFocusedChange: (Boolean) -> Unit) {
    val requesters = remember { HomeTab.entries.associateWith { FocusRequester() } }
    var rowFocused by remember { mutableStateOf(false) }
    Row(
        modifier = Modifier
            .padding(start = screenMarginHorizontal(), end = screenMarginHorizontal(), bottom = 4.dp)
            .focusProperties { onEnter = { runCatching { requesters.getValue(selected).requestFocus() } } }
            .onFocusChanged { rowFocused = it.hasFocus; onFocusedChange(it.hasFocus) }
            .focusGroup(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        // A plain loop: EnumEntries.forEach binds to java.lang.Iterable#forEach (API 24).
        for (tab in HomeTab.entries) {
            TabLabel(
                label = stringResource(if (tab == HomeTab.Live) R.string.tab_live else R.string.tab_vod),
                selected = tab == selected,
                onClick = { onSelect(tab) },
                modifier = Modifier
                    .focusRequester(requesters.getValue(tab))
                    .onFocusChanged { if (it.isFocused && tab != selected) onSelect(tab) },
            )
        }
    }
    // Selected from elsewhere (Back on the VOD tab) while the viewer is on the
    // row: move focus with it, or the focused tab would disagree with the screen.
    LaunchedEffect(selected) {
        if (rowFocused) runCatching { requesters.getValue(selected).requestFocus() }
    }
}

@Composable
private fun TabLabel(label: String, selected: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val interaction = remember { MutableInteractionSource() }
    val shape = RoundedCornerShape(8.dp)
    Surface(
        onClick = onClick,
        interactionSource = interaction,
        modifier = modifier.touchClickable(onClick, interaction),
        shape = ClickableSurfaceDefaults.shape(shape),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1f),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = androidx.compose.ui.graphics.Color.Transparent,
            contentColor = if (selected) BrandColors.FocusRing else MaterialTheme.colorScheme.onSurfaceVariant,
            focusedContainerColor = MaterialTheme.colorScheme.surfaceVariant,
            focusedContentColor = if (selected) BrandColors.FocusRing else MaterialTheme.colorScheme.onSurface,
            pressedContainerColor = MaterialTheme.colorScheme.surfaceVariant,
            pressedContentColor = MaterialTheme.colorScheme.onSurface,
        ),
        border = ClickableSurfaceDefaults.border(
            focusedBorder = Border(BorderStroke(1.dp, BrandColors.FocusRing), shape = shape),
        ),
    ) {
        Column(
            Modifier.padding(horizontal = 14.dp, vertical = 6.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(label, style = MaterialTheme.typography.titleSmall)
            Spacer(Modifier.height(4.dp))
            // The selected tab carries a bar, so the state reads without colour too.
            Box(
                Modifier
                    .width(24.dp)
                    .height(3.dp)
                    .background(
                        if (selected) BrandColors.FocusRing else androidx.compose.ui.graphics.Color.Transparent,
                        RoundedCornerShape(2.dp),
                    )
            )
        }
    }
}

/** The VOD tab: one card per broadcaster catalogue, using the same card art as its channel. */
@Composable
private fun VodProviderGrid(providers: List<VodProvider>, onProviderClick: (VodProvider) -> Unit, autoFocus: Boolean) {
    val firstCard = remember { FocusRequester() }
    val focusDriven = isFocusDriven()
    val marginH = screenMarginHorizontal()
    val gap = if (isTelevision()) 20.dp else 12.dp
    LazyVerticalGrid(
        columns = GridCells.Adaptive(minSize = if (isTelevision()) 220.dp else 160.dp),
        contentPadding = PaddingValues(start = marginH, end = marginH, top = 8.dp, bottom = screenMarginVertical()),
        horizontalArrangement = Arrangement.spacedBy(gap),
        verticalArrangement = Arrangement.spacedBy(gap + 4.dp),
        modifier = Modifier
            .fillMaxSize()
            .focusProperties { onEnter = { runCatching { firstCard.requestFocus() } } },
    ) {
        items(providers, key = { it.id }) { provider ->
            VodCard(
                title = provider.title,
                image = rememberLogoModel(provider.logo),
                imageScale = ContentScale.Crop,
                onClick = { onProviderClick(provider) },
                modifier = if (provider.id == providers.first().id) Modifier.focusRequester(firstCard) else Modifier,
            )
        }
    }
    // Arriving here from the tab row leaves focus on the tabs; coming back from
    // a catalogue screen (the grid recomposed fresh) starts on the first card.
    LaunchedEffect(providers) {
        if (autoFocus && focusDriven && providers.isNotEmpty()) firstCard.requestFocusWhenReady()
    }
}

@Composable
private fun Header(
    stale: Boolean,
    updateLabel: String?,
    onCheckUpdates: (() -> Unit)?,
) {
    val compact = isCompactWidth()
    val marginH = screenMarginHorizontal()
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(if (compact) 56.dp else 72.dp)
            .padding(start = marginH, end = marginH, top = screenMarginVertical()),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        BrandLockup(height = if (compact) 30.dp else 40.dp)

        Row(verticalAlignment = Alignment.CenterVertically) {
            if (stale) {
                Box(
                    Modifier
                        .background(
                            MaterialTheme.colorScheme.secondaryContainer,
                            RoundedCornerShape(6.dp),
                        )
                        .padding(horizontal = 10.dp, vertical = 4.dp)
                ) {
                    Text(
                        stringResource(if (compact) R.string.offline_short else R.string.offline_showing_cached),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                    )
                }
                Spacer(Modifier.width(if (compact) 8.dp else 16.dp))
            }
            // The installed version doubles as the "check for updates" control:
            // no button chrome at rest, a faint ring and brighter text when the
            // D-pad lands on it (reached with UP from the first row). While a
            // check runs, or an update is pending, the label says so instead.
            VersionBadge(
                label = updateLabel ?: stringResource(R.string.version_label, BuildConfig.VERSION_NAME),
                onClick = onCheckUpdates,
            )
        }
    }
}

@Composable
private fun VersionBadge(label: String, onClick: (() -> Unit)?) {
    val dim = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f)
    if (onClick == null) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = dim)
        return
    }
    val interaction = remember { MutableInteractionSource() }
    Surface(
        onClick = onClick,
        interactionSource = interaction,
        modifier = Modifier.touchClickable(onClick, interaction),
        shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(6.dp)),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = androidx.compose.ui.graphics.Color.Transparent,
            contentColor = dim,
            focusedContainerColor = MaterialTheme.colorScheme.surfaceVariant,
            focusedContentColor = MaterialTheme.colorScheme.onSurface,
            pressedContainerColor = MaterialTheme.colorScheme.surfaceVariant,
            pressedContentColor = MaterialTheme.colorScheme.onSurface,
        ),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1f),
        border = ClickableSurfaceDefaults.border(
            focusedBorder = Border(BorderStroke(1.dp, BrandColors.FocusRing), shape = RoundedCornerShape(6.dp)),
        ),
    ) {
        Text(
            label,
            style = MaterialTheme.typography.labelSmall,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
        )
    }
}

private val CARD_MIN_WIDTH = 140.dp

/** Text that replaces the version while a check is running or an update is pending; null = show the version. */
@Composable
private fun UpdateUiState.headerLabel(): String? = when (this) {
    UpdateUiState.Checking -> stringResource(R.string.update_checking)
    UpdateUiState.UpToDate -> stringResource(R.string.update_up_to_date)
    is UpdateUiState.Hidden -> pending?.let { stringResource(R.string.action_update_available, it.versionName) }
    else -> null
}

private fun ConfigError.messageRes(): Int = when (this) {
    ConfigError.NoNetwork -> R.string.error_no_network
    ConfigError.Timeout -> R.string.error_timeout
    ConfigError.BadResponse -> R.string.error_bad_response
    ConfigError.Malformed -> R.string.error_malformed
}

/**
 * The first card of a lazy grid exists only once the grid has laid it out, and
 * inside the tab crossfade that is a frame or two after the effect starts: an
 * early request is a no-op and the screen opens with nothing focused. Retry for
 * a few frames until it takes.
 */
private suspend fun FocusRequester.requestFocusWhenReady(frames: Int = 10) {
    repeat(frames) {
        if (runCatching { requestFocus() }.getOrDefault(false)) return
        withFrameNanos { }
    }
}

/** Long enough to read as a transition, short enough not to delay a viewer who keeps moving. */
private const val TAB_FADE_MS = 180
