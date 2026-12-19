package com.idanplusil.tv.ui.vod

import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.view.KeyEvent
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.annotation.OptIn
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.media3.common.util.UnstableApi
import com.idanplusil.resolver.vod.VodEpisode
import com.idanplusil.tv.IdanPlusApplication
import com.idanplusil.tv.player.PlayerFactory
import com.idanplusil.tv.ui.common.isTelevision
import com.idanplusil.tv.ui.theme.IdanPlusTheme
import kotlinx.coroutines.delay

/**
 * The VOD player. Remote: centre plays/pauses (or wakes the overlay), left and
 * right skip 10 s (30 s once the key is held), rewind/fast-forward skip 30 s,
 * Back hides the overlay first on a TV. Touch: the overlay's own controls and a
 * seekable progress bar.
 */
@OptIn(UnstableApi::class)
class VodPlayerActivity : ComponentActivity() {

    private var viewModel: VodPlayerViewModel? = null
    private var state: () -> VodPlayerState = { VodPlayerState.Resolving }
    private var showOverlay: (() -> Unit)? = null
    private var hideOverlay: (() -> Unit)? = null
    private var overlayIsVisible: () -> Boolean = { false }
    private var isTelevision = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        isTelevision = resources.configuration.isTelevision()
        val container = (application as IdanPlusApplication).container
        val episode = VodExtras.get(intent, EXTRA_EPISODE, VodEpisode.serializer()) ?: run { finish(); return }

        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
        )
        WindowInsetsControllerCompat(window, window.decorView).apply {
            hide(WindowInsetsCompat.Type.systemBars())
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }

        setContent {
            IdanPlusTheme {
                val vm: VodPlayerViewModel = viewModel(
                    factory = VodPlayerViewModel.Factory(
                        container.vodRepository,
                        container.vodProgress,
                        PlayerFactory(applicationContext, container.baseHttpClient),
                        episode,
                    )
                )
                viewModel = vm
                val playerState by vm.state.collectAsStateWithLifecycle()
                state = { playerState }

                var overlayVisible by remember { mutableStateOf(true) }
                var overlayTick by remember { mutableIntStateOf(0) }
                val show: () -> Unit = { overlayVisible = true; overlayTick++ }
                showOverlay = show
                hideOverlay = { overlayVisible = false }
                overlayIsVisible = { overlayVisible }

                // The overlay stays up while paused or finished: that is when
                // the viewer is looking at it.
                LaunchedEffect(overlayTick, overlayVisible, playerState) {
                    if (overlayVisible && playerState == VodPlayerState.Playing) {
                        delay(OVERLAY_TIMEOUT_MS)
                        overlayVisible = false
                    }
                }
                LaunchedEffect(Unit) { vm.start() }

                VodPlayerScreen(
                    player = vm.player,
                    state = playerState,
                    episode = episode,
                    overlayVisible = overlayVisible,
                    onRetry = vm::retry,
                    onBack = ::finish,
                    onTap = { if (playerState !is VodPlayerState.Failed) { if (overlayVisible) overlayVisible = false else show() } },
                    onTogglePlayPause = { vm.togglePlayPause(); show() },
                    onSeekBy = { vm.seekBy(it); show() },
                    onSeekToFraction = { vm.seekToFraction(it); show() },
                )
            }
        }
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        val vm = viewModel ?: return super.onKeyDown(keyCode, event)
        // The failure pane owns the keys while it is up (Retry / Back buttons).
        if (state() is VodPlayerState.Failed) return super.onKeyDown(keyCode, event)
        val held = (event?.repeatCount ?: 0) >= HOLD_REPEATS

        return when (keyCode) {
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> {
                if (overlayIsVisible()) vm.togglePlayPause() else showOverlay?.invoke()
                true
            }
            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_MEDIA_PLAY, KeyEvent.KEYCODE_MEDIA_PAUSE -> {
                vm.togglePlayPause(); showOverlay?.invoke(); true
            }
            KeyEvent.KEYCODE_DPAD_LEFT -> { vm.seekBy(-(if (held) BIG_SKIP_MS else SKIP_MS)); showOverlay?.invoke(); true }
            KeyEvent.KEYCODE_DPAD_RIGHT -> { vm.seekBy(if (held) BIG_SKIP_MS else SKIP_MS); showOverlay?.invoke(); true }
            KeyEvent.KEYCODE_MEDIA_REWIND -> { vm.seekBy(-BIG_SKIP_MS); showOverlay?.invoke(); true }
            KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> { vm.seekBy(BIG_SKIP_MS); showOverlay?.invoke(); true }
            KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN -> { showOverlay?.invoke(); true }
            KeyEvent.KEYCODE_MEDIA_STOP -> { finish(); true }
            KeyEvent.KEYCODE_BACK -> {
                if (isTelevision && overlayIsVisible() && state() == VodPlayerState.Playing) {
                    hideOverlay?.invoke(); true
                } else {
                    super.onKeyDown(keyCode, event)
                }
            }
            else -> super.onKeyDown(keyCode, event)
        }
    }

    override fun onStop() {
        super.onStop()
        viewModel?.saveProgress()
        viewModel?.player?.playWhenReady = false
    }

    companion object {
        private const val EXTRA_EPISODE = "episode"
        private const val OVERLAY_TIMEOUT_MS = 4_000L
        private const val SKIP_MS = 10_000L
        private const val BIG_SKIP_MS = 30_000L
        /** Key-repeat events before a held D-pad key switches to the bigger skip. */
        private const val HOLD_REPEATS = 3

        fun intent(context: Context, episode: VodEpisode): Intent =
            VodExtras.put(Intent(context, VodPlayerActivity::class.java), EXTRA_EPISODE, VodEpisode.serializer(), episode)
    }
}
