package com.idanplusil.tv.ui.vod

import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.tv.material3.Border
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import com.idanplusil.resolver.vod.VodEpisode
import com.idanplusil.resolver.vod.VodSeason
import com.idanplusil.resolver.vod.VodShow
import com.idanplusil.tv.IdanPlusApplication
import com.idanplusil.tv.data.vod.VodProgressStore
import com.idanplusil.tv.data.vod.VodRepository
import com.idanplusil.tv.ui.common.isFocusDriven
import com.idanplusil.tv.ui.common.isTelevision
import com.idanplusil.tv.ui.common.screenMarginHorizontal
import com.idanplusil.tv.ui.common.screenMarginVertical
import com.idanplusil.tv.ui.common.touchClickable
import com.idanplusil.tv.ui.theme.BrandColors
import com.idanplusil.tv.ui.theme.IdanPlusTheme
import com.idanplusil.tv.ui.theme.PrimaryContainer
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** A programme: its seasons as tabs and the chosen season's episodes as a grid. */
class VodShowActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
        )
        val container = (application as IdanPlusApplication).container
        val show = VodExtras.get(intent, EXTRA_SHOW, VodShow.serializer()) ?: run { finish(); return }

        setContent {
            IdanPlusTheme {
                val vm: VodShowViewModel = viewModel(factory = VodShowViewModel.Factory(container.vodRepository, show))
                val state by vm.state.collectAsStateWithLifecycle()
                // Resume bars change while the player is up; re-read them on the way back.
                var progressTick by remember { mutableIntStateOf(0) }
                LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { progressTick++ }

                VodFrame(title = show.title) {
                    LoadableContent(state.seasons, onRetry = vm::retry, onBack = ::finish) { seasons ->
                        ShowBody(
                            seasons = seasons,
                            selected = state.selected,
                            episodes = state.episodes,
                            progress = container.vodProgress,
                            progressTick = progressTick,
                            onSeason = vm::selectSeason,
                            onRetry = vm::retry,
                            onBack = ::finish,
                            onEpisode = { startActivity(VodPlayerActivity.intent(this@VodShowActivity, it)) },
                        )
                    }
                }
            }
        }
    }

    companion object {
        private const val EXTRA_SHOW = "show"

        fun intent(context: Context, show: VodShow): Intent =
            VodExtras.put(Intent(context, VodShowActivity::class.java), EXTRA_SHOW, VodShow.serializer(), show)
    }
}

@Composable
private fun ShowBody(
    seasons: List<VodSeason>,
    selected: Int,
    episodes: Loadable<List<VodEpisode>>,
    progress: VodProgressStore,
    progressTick: Int,
    onSeason: (Int) -> Unit,
    onRetry: () -> Unit,
    onBack: () -> Unit,
    onEpisode: (VodEpisode) -> Unit,
) {
    val marginH = screenMarginHorizontal()
    Column(Modifier.fillMaxSize()) {
        if (seasons.size > 1) {
            LazyRow(
                contentPadding = PaddingValues(horizontal = marginH, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                itemsIndexed(seasons, key = { _, s -> s.key }) { index, season ->
                    SeasonChip(season.title, selected = index == selected, onClick = { onSeason(index) })
                }
            }
        }
        LoadableContent(episodes, onRetry = onRetry, onBack = onBack, compactLoading = true) { list ->
            EpisodeGrid(list, progress, progressTick, onEpisode)
        }
    }
}

@Composable
private fun EpisodeGrid(
    episodes: List<VodEpisode>,
    store: VodProgressStore,
    progressTick: Int,
    onEpisode: (VodEpisode) -> Unit,
) {
    val marginH = screenMarginHorizontal()
    val gap = if (isTelevision()) 20.dp else 12.dp
    val firstCard = remember { FocusRequester() }
    val focusDriven = isFocusDriven()
    val progress = remember(episodes, progressTick) { episodes.associate { it.key to store.get(it.key)?.fraction } }

    LazyVerticalGrid(
        columns = GridCells.Adaptive(minSize = vodCardWidth()),
        contentPadding = PaddingValues(start = marginH, end = marginH, top = 8.dp, bottom = screenMarginVertical()),
        horizontalArrangement = Arrangement.spacedBy(gap),
        verticalArrangement = Arrangement.spacedBy(gap),
        modifier = Modifier.fillMaxSize(),
    ) {
        itemsIndexed(episodes, key = { _, e -> e.key }) { index, episode ->
            VodCard(
                title = episode.title,
                image = episode.image,
                subtitle = episode.subtitle,
                progress = progress[episode.key],
                onClick = { onEpisode(episode) },
                modifier = if (index == 0) Modifier.focusRequester(firstCard) else Modifier,
            )
        }
    }
    LaunchedEffect(episodes) {
        if (focusDriven && episodes.isNotEmpty()) runCatching { firstCard.requestFocus() }
    }
}

@Composable
private fun SeasonChip(label: String, selected: Boolean, onClick: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val shape = RoundedCornerShape(50)
    Surface(
        onClick = onClick,
        interactionSource = interaction,
        modifier = Modifier.touchClickable(onClick, interaction),
        shape = ClickableSurfaceDefaults.shape(shape),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1.05f),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = if (selected) PrimaryContainer else MaterialTheme.colorScheme.surfaceVariant,
            contentColor = if (selected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
            focusedContainerColor = BrandColors.FocusRing,
            focusedContentColor = MaterialTheme.colorScheme.onPrimary,
            pressedContainerColor = BrandColors.FocusRing,
            pressedContentColor = MaterialTheme.colorScheme.onPrimary,
        ),
        border = ClickableSurfaceDefaults.border(
            focusedBorder = Border(BorderStroke(2.dp, BrandColors.FocusRing), shape = shape),
        ),
    ) {
        Text(label, style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
    }
}

data class VodShowState(
    val seasons: Loadable<List<VodSeason>> = Loadable.Loading,
    val selected: Int = 0,
    val episodes: Loadable<List<VodEpisode>> = Loadable.Loading,
)

class VodShowViewModel(
    private val repository: VodRepository,
    private val show: VodShow,
) : ViewModel() {

    private val _state = MutableStateFlow(VodShowState())
    val state: StateFlow<VodShowState> = _state.asStateFlow()
    private var episodesJob: Job? = null

    init { load(refresh = false) }

    /** Retries whichever level failed: the season list, or the selected season's episodes. */
    fun retry() {
        if (_state.value.seasons is Loadable.Ready) loadEpisodes(refresh = true) else load(refresh = true)
    }

    fun selectSeason(index: Int) {
        val seasons = (_state.value.seasons as? Loadable.Ready)?.value ?: return
        if (index !in seasons.indices || index == _state.value.selected) return
        _state.update { it.copy(selected = index) }
        loadEpisodes(refresh = false)
    }

    private fun load(refresh: Boolean) {
        _state.value = VodShowState()
        viewModelScope.launch {
            val seasons = repository.seasons(show, refresh).toLoadable()
            _state.update { it.copy(seasons = seasons, selected = 0) }
            if (seasons is Loadable.Ready) loadEpisodes(refresh)
        }
    }

    private fun loadEpisodes(refresh: Boolean) {
        val seasons = (_state.value.seasons as? Loadable.Ready)?.value ?: return
        val season = seasons.getOrNull(_state.value.selected) ?: return
        episodesJob?.cancel()
        _state.update { it.copy(episodes = Loadable.Loading) }
        episodesJob = viewModelScope.launch {
            val episodes = repository.episodes(season, show, refresh).toLoadable()
            _state.update { it.copy(episodes = episodes) }
        }
    }

    class Factory(private val repository: VodRepository, private val show: VodShow) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T = VodShowViewModel(repository, show) as T
    }
}
