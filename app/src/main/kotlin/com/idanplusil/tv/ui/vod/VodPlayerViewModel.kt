package com.idanplusil.tv.ui.vod

import androidx.annotation.OptIn
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.media3.common.C
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import com.idanplusil.resolver.model.StreamOption
import com.idanplusil.resolver.vod.VodEpisode
import com.idanplusil.resolver.vod.VodError
import com.idanplusil.resolver.vod.VodResult
import com.idanplusil.tv.R
import com.idanplusil.tv.data.vod.VodProgressStore
import com.idanplusil.tv.data.vod.VodRepository
import com.idanplusil.tv.player.PlayerFactory
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

sealed interface VodPlayerState {
    data object Resolving : VodPlayerState
    data object Buffering : VodPlayerState
    data object Playing : VodPlayerState
    data object Paused : VodPlayerState
    data object Ended : VodPlayerState
    data class Failed(val messageRes: Int) : VodPlayerState
}

/**
 * Plays one episode: resolve -> play -> recover, plus the things a recording
 * has and a live channel does not - a position to resume from, seeking, and
 * an end.
 *
 * Recovery mirrors the live player: on an error the remaining options are
 * tried from the same position, then the episode is resolved once more (a
 * stale ticket is the usual cause, and resolving again fetches a fresh one),
 * and a single deadline bounds getting the first frame up. The position is
 * carried across every one of those, so recovering never restarts the
 * episode.
 */
@OptIn(UnstableApi::class)
class VodPlayerViewModel(
    private val repository: VodRepository,
    private val progress: VodProgressStore,
    private val playerFactory: PlayerFactory,
    private val episode: VodEpisode,
) : ViewModel() {

    private val _state = MutableStateFlow<VodPlayerState>(VodPlayerState.Resolving)
    val state: StateFlow<VodPlayerState> = _state.asStateFlow()

    val player: ExoPlayer by lazy { playerFactory.create().apply { addListener(listener) } }

    private var options: List<StreamOption> = emptyList()
    private var optionIndex = 0
    private var reresolved = false
    private var shownFrame = false
    private var resolveJob: Job? = null
    private var watchdog: Job? = null
    private var saver: Job? = null
    /** Last known position, kept so a source swap after an error resumes where the picture stopped. */
    private var lastPositionMs: Long = 0L
    private var started = false

    private val resolving: Boolean get() = resolveJob?.isActive == true

    private val listener = object : Player.Listener {
        override fun onPlaybackStateChanged(playbackState: Int) {
            if (resolving) return
            when (playbackState) {
                Player.STATE_BUFFERING -> _state.value = VodPlayerState.Buffering
                Player.STATE_READY -> {
                    shownFrame = true
                    watchdog?.cancel()
                    _state.value = if (player.playWhenReady) VodPlayerState.Playing else VodPlayerState.Paused
                }
                Player.STATE_ENDED -> {
                    saveProgress()
                    _state.value = VodPlayerState.Ended
                }
                else -> Unit
            }
        }

        override fun onIsPlayingChanged(isPlaying: Boolean) {
            if (resolving || player.playbackState != Player.STATE_READY) return
            _state.value = if (isPlaying) VodPlayerState.Playing else VodPlayerState.Paused
        }

        override fun onPlayerError(error: PlaybackException) {
            if (resolving) return
            rememberPosition()
            advanceAfterError()
        }
    }

    fun start() {
        if (started) return
        started = true
        lastPositionMs = progress.get(episode.key)?.positionMs ?: 0L
        resolve()
        saver = viewModelScope.launch {
            while (isActive) {
                delay(SAVE_EVERY_MS)
                if (_state.value == VodPlayerState.Playing) saveProgress()
            }
        }
    }

    fun retry() {
        reresolved = false
        resolve()
    }

    fun togglePlayPause() {
        if (_state.value is VodPlayerState.Ended) {
            player.seekTo(0); player.playWhenReady = true; return
        }
        player.playWhenReady = !player.playWhenReady
    }

    fun seekBy(deltaMs: Long) {
        val duration = player.duration.takeIf { it != C.TIME_UNSET && it > 0 }
        val target = (player.currentPosition + deltaMs).coerceAtLeast(0L)
            .let { if (duration != null) it.coerceAtMost(duration - 1_000L) else it }
        player.seekTo(target)
    }

    fun seekToFraction(fraction: Float) {
        val duration = player.duration.takeIf { it != C.TIME_UNSET && it > 0 } ?: return
        player.seekTo((duration * fraction.coerceIn(0f, 1f)).toLong().coerceAtMost(duration - 1_000L))
    }

    /** Called from onStop as well as on a timer, so leaving the app keeps the place. */
    fun saveProgress() {
        if (!shownFrame) return
        rememberPosition()
        val duration = player.duration
        if (duration == C.TIME_UNSET || duration <= 0) return
        val position = if (player.playbackState == Player.STATE_ENDED) duration else lastPositionMs
        progress.save(episode.key, position, duration)
    }

    private fun rememberPosition() {
        if (shownFrame && player.currentPosition > 0) lastPositionMs = player.currentPosition
    }

    private fun resolve() {
        resolveJob?.cancel()
        armWatchdog()
        resolveJob = viewModelScope.launch {
            _state.value = VodPlayerState.Resolving
            when (val result = repository.streams(episode)) {
                is VodResult.Ok -> {
                    options = result.value
                    optionIndex = 0
                    // As in the live player: ExoPlayer delivers its state
                    // callbacks through the main looper, so they arrive after
                    // this job has completed and the listener stops ignoring them.
                    play(options[0])
                }
                is VodResult.Failed -> fail(result.error.toMessage())
            }
        }
    }

    private fun play(option: StreamOption) {
        _state.value = VodPlayerState.Buffering
        val source = playerFactory.mediaSourceFor(option) { onNeedsReresolve() }
        if (lastPositionMs > 0) player.setMediaSource(source, lastPositionMs) else player.setMediaSource(source)
        player.prepare()
        player.playWhenReady = true
        armWatchdog()
    }

    private fun advanceAfterError() {
        if (optionIndex + 1 < options.size) {
            optionIndex++
            play(options[optionIndex])
            return
        }
        if (!reresolved) {
            reresolved = true
            resolve()
            return
        }
        fail(R.string.playback_error_network)
    }

    /** A 403/410 from the CDN mid-stream: the ticket lapsed. Re-resolve once, from where we are. */
    private fun onNeedsReresolve() {
        viewModelScope.launch {
            if (resolving || reresolved) return@launch
            reresolved = true
            rememberPosition()
            resolve()
        }
    }

    /**
     * Bounds the wait for a picture. Re-armed by every resolve and source
     * swap; cancelled once a frame is up, after which ExoPlayer's own
     * buffering and error reporting take over.
     */
    private fun armWatchdog() {
        watchdog?.cancel()
        watchdog = viewModelScope.launch {
            delay(FIRST_FRAME_TIMEOUT_MS)
            if (_state.value == VodPlayerState.Resolving || _state.value == VodPlayerState.Buffering) {
                resolveJob?.cancel()
                player.stop()
                fail(R.string.playback_error_network)
            }
        }
    }

    private fun fail(messageRes: Int) {
        watchdog?.cancel()
        _state.value = VodPlayerState.Failed(messageRes)
    }

    override fun onCleared() {
        saveProgress()
        saver?.cancel()
        watchdog?.cancel()
        resolveJob?.cancel()
        player.removeListener(listener)
        player.release()
        super.onCleared()
    }

    private fun VodError.toMessage(): Int = when (this) {
        VodError.Unplayable -> R.string.vod_error_unplayable
        else -> messageRes()
    }

    private companion object {
        const val FIRST_FRAME_TIMEOUT_MS = 25_000L
        const val SAVE_EVERY_MS = 10_000L
    }

    class Factory(
        private val repository: VodRepository,
        private val progress: VodProgressStore,
        private val playerFactory: PlayerFactory,
        private val episode: VodEpisode,
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T =
            VodPlayerViewModel(repository, progress, playerFactory, episode) as T
    }
}
