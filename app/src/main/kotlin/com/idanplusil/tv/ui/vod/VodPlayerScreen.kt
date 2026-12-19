package com.idanplusil.tv.ui.vod

import androidx.annotation.OptIn
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.compose.PlayerSurface
import androidx.media3.ui.compose.SURFACE_TYPE_SURFACE_VIEW
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.idanplusil.resolver.vod.VodEpisode
import com.idanplusil.tv.R
import com.idanplusil.tv.ui.common.BrandSpinner
import com.idanplusil.tv.ui.common.MessagePane
import com.idanplusil.tv.ui.common.isTelevision
import com.idanplusil.tv.ui.common.screenMarginHorizontal
import com.idanplusil.tv.ui.common.touchClickable
import com.idanplusil.tv.ui.player.Glyph
import com.idanplusil.tv.ui.player.TouchControl
import com.idanplusil.tv.ui.theme.BrandColors
import kotlinx.coroutines.delay

@OptIn(UnstableApi::class)
@Composable
fun VodPlayerScreen(
    player: ExoPlayer,
    state: VodPlayerState,
    episode: VodEpisode,
    overlayVisible: Boolean,
    onRetry: () -> Unit,
    onBack: () -> Unit,
    onTap: () -> Unit,
    onTogglePlayPause: () -> Unit,
    onSeekBy: (Long) -> Unit,
    onSeekToFraction: (Float) -> Unit,
) {
    val touch = !isTelevision()
    Box(Modifier.fillMaxSize().background(Color.Black)) {
        // SurfaceView for the same reason as the live player: the hardware overlay plane.
        PlayerSurface(player = player, surfaceType = SURFACE_TYPE_SURFACE_VIEW, modifier = Modifier.fillMaxSize())
        Box(Modifier.fillMaxSize().touchClickable(onTap))

        when (state) {
            is VodPlayerState.Failed -> MessagePane(
                title = stringResource(R.string.vod_playback_failed_title),
                detail = stringResource(state.messageRes),
                actionLabel = stringResource(R.string.action_retry),
                onAction = onRetry,
                secondaryLabel = stringResource(R.string.action_back),
                onSecondary = onBack,
                modifier = Modifier.background(Color.Black.copy(alpha = 0.85f)),
            )
            VodPlayerState.Resolving, VodPlayerState.Buffering ->
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { BrandSpinner() }
            else -> Unit
        }

        AnimatedVisibility(
            visible = (overlayVisible || state == VodPlayerState.Ended) && state !is VodPlayerState.Failed,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = if (touch) Modifier else Modifier.align(Alignment.BottomCenter),
        ) {
            Overlay(
                player = player,
                episode = episode,
                playing = state == VodPlayerState.Playing,
                touch = touch,
                onBack = onBack,
                onTogglePlayPause = onTogglePlayPause,
                onSeekBy = onSeekBy,
                onSeekToFraction = onSeekToFraction,
            )
        }
    }
}

@Composable
private fun Overlay(
    player: ExoPlayer,
    episode: VodEpisode,
    playing: Boolean,
    touch: Boolean,
    onBack: () -> Unit,
    onTogglePlayPause: () -> Unit,
    onSeekBy: (Long) -> Unit,
    onSeekToFraction: (Float) -> Unit,
) {
    val marginH = screenMarginHorizontal()
    // Polled only while the overlay is composed: the position is not state the
    // rest of the screen needs, and polling it continuously would cost a
    // recomposition every half second during playback.
    var position by remember { mutableLongStateOf(0L) }
    var duration by remember { mutableLongStateOf(0L) }
    LaunchedEffect(player) {
        while (true) {
            position = player.currentPosition.coerceAtLeast(0L)
            duration = player.duration.takeIf { it != C.TIME_UNSET && it > 0 } ?: 0L
            delay(500)
        }
    }

    Box(
        Modifier
            .then(if (touch) Modifier.fillMaxSize() else Modifier.fillMaxWidth())
            .windowInsetsPadding(WindowInsets.safeDrawing)
    ) {
        if (touch) {
            TouchControl(
                glyph = Glyph.Back,
                contentDescription = stringResource(R.string.cd_back),
                onClick = onBack,
                modifier = Modifier.align(Alignment.TopStart).padding(start = marginH, top = 12.dp),
            )
        }
        Column(
            Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.85f))))
                .padding(start = marginH, end = marginH, top = 32.dp, bottom = 20.dp)
        ) {
            episode.showTitle?.let {
                Text(
                    it,
                    modifier = Modifier.fillMaxWidth(),
                    style = MaterialTheme.typography.labelMedium.catalogueText(),
                    color = Color.White.copy(alpha = 0.75f),
                    maxLines = 1,
                )
            }
            Text(
                episode.title,
                modifier = Modifier.fillMaxWidth(),
                style = MaterialTheme.typography.titleLarge.catalogueText(),
                color = Color.White,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(12.dp))
            SeekBar(
                fraction = if (duration > 0) position.toFloat() / duration else 0f,
                seekable = touch && duration > 0,
                onSeek = onSeekToFraction,
            )
            Spacer(Modifier.height(8.dp))
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    "${formatTime(position)} / ${if (duration > 0) formatTime(duration) else "--:--"}",
                    style = MaterialTheme.typography.labelMedium,
                    color = Color.White.copy(alpha = 0.85f),
                )
                if (touch) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        TouchControl(Glyph.Rewind, stringResource(R.string.cd_skip_back), onClick = { onSeekBy(-10_000L) })
                        TouchControl(
                            glyph = if (playing) Glyph.Pause else Glyph.Play,
                            contentDescription = stringResource(if (playing) R.string.cd_pause else R.string.cd_play),
                            onClick = onTogglePlayPause,
                            diameter = 56.dp,
                        )
                        TouchControl(Glyph.Forward, stringResource(R.string.cd_skip_forward), onClick = { onSeekBy(10_000L) })
                    }
                } else {
                    // What the remote does here, not a control.
                    Text(
                        stringResource(R.string.vod_remote_hint),
                        style = MaterialTheme.typography.labelMedium,
                        color = Color.White.copy(alpha = 0.7f),
                    )
                }
            }
        }
    }
}

/**
 * The progress bar. On touch devices it is also the seek control: tap a point,
 * or drag along it and let go. The drag shows where it will land without
 * seeking on every pixel, which would refetch segments the whole way.
 */
@Composable
private fun SeekBar(fraction: Float, seekable: Boolean, onSeek: (Float) -> Unit) {
    var width by remember { mutableFloatStateOf(1f) }
    var dragging by remember { mutableStateOf<Float?>(null) }
    val shown = (dragging ?: fraction).coerceIn(0f, 1f)
    Box(
        Modifier
            .fillMaxWidth()
            .height(if (seekable) 24.dp else 6.dp)
            .onSizeChanged { width = it.width.toFloat().coerceAtLeast(1f) }
            .then(
                if (seekable) Modifier
                    .pointerInput(Unit) { detectTapGestures { onSeek(it.x / width) } }
                    .pointerInput(Unit) {
                        detectHorizontalDragGestures(
                            onDragStart = { dragging = it.x / width },
                            onDragEnd = { dragging?.let(onSeek); dragging = null },
                            onDragCancel = { dragging = null },
                            onHorizontalDrag = { change, _ -> dragging = (change.position.x / width).coerceIn(0f, 1f) },
                        )
                    }
                else Modifier
            ),
        contentAlignment = Alignment.CenterStart,
    ) {
        Box(
            Modifier
                .fillMaxWidth()
                .height(if (dragging != null) 6.dp else 4.dp)
                .clip(RoundedCornerShape(2.dp))
                .background(Color.White.copy(alpha = 0.25f))
        ) {
            Box(Modifier.fillMaxWidth(shown).height(6.dp).background(BrandColors.Orange))
        }
        if (seekable) {
            Box(
                Modifier
                    .fillMaxWidth(shown)
                    .padding(end = 0.dp),
                contentAlignment = Alignment.CenterEnd,
            ) {
                Box(Modifier.width(12.dp).height(12.dp).clip(RoundedCornerShape(6.dp)).background(BrandColors.FocusRing))
            }
        }
    }
}

internal fun formatTime(ms: Long): String {
    val total = ms / 1000
    val h = total / 3600
    val m = (total % 3600) / 60
    val s = total % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%d:%02d".format(m, s)
}
