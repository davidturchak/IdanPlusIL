package com.idanplusil.tv.ui.vod

import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.idanplusil.resolver.vod.VodItem
import com.idanplusil.resolver.vod.VodSection
import com.idanplusil.tv.IdanPlusApplication
import com.idanplusil.tv.R
import com.idanplusil.tv.data.vod.VodRepository
import com.idanplusil.tv.ui.common.isFocusDriven
import com.idanplusil.tv.ui.common.isTelevision
import com.idanplusil.tv.ui.common.screenMarginHorizontal
import com.idanplusil.tv.ui.common.screenMarginVertical
import com.idanplusil.tv.ui.theme.IdanPlusTheme
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** One provider's catalogue: a row of cards per section. */
class VodBrowseActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
        )
        val container = (application as IdanPlusApplication).container
        val providerId = intent.getStringExtra(EXTRA_PROVIDER_ID) ?: run { finish(); return }
        val title = intent.getStringExtra(EXTRA_TITLE) ?: providerId

        setContent {
            IdanPlusTheme {
                val vm: VodBrowseViewModel = viewModel(factory = VodBrowseViewModel.Factory(container.vodRepository, providerId))
                val state by vm.state.collectAsStateWithLifecycle()
                VodFrame(title = title) {
                    LoadableContent(state, onRetry = vm::retry, onBack = ::finish) { sections ->
                        SectionRows(
                            sections = sections,
                            onItem = { item ->
                                when (item) {
                                    is VodItem.Show -> startActivity(VodShowActivity.intent(this@VodBrowseActivity, item.show))
                                    is VodItem.Episode -> startActivity(VodPlayerActivity.intent(this@VodBrowseActivity, item.episode))
                                }
                            },
                        )
                    }
                }
            }
        }
    }

    companion object {
        private const val EXTRA_PROVIDER_ID = "provider_id"
        private const val EXTRA_TITLE = "title"

        fun intent(context: Context, providerId: String, title: String): Intent =
            Intent(context, VodBrowseActivity::class.java)
                .putExtra(EXTRA_PROVIDER_ID, providerId)
                .putExtra(EXTRA_TITLE, title)
    }
}

@Composable
private fun SectionRows(sections: List<VodSection>, onItem: (VodItem) -> Unit) {
    val marginH = screenMarginHorizontal()
    val cardWidth = vodCardWidth()
    val gap = if (isTelevision()) 20.dp else 12.dp
    val firstCard = remember { FocusRequester() }
    val focusDriven = isFocusDriven()

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = screenMarginVertical()),
        verticalArrangement = Arrangement.spacedBy(gap),
    ) {
        sections.forEachIndexed { sectionIndex, section ->
            item(key = "section:$sectionIndex:${section.title}") {
                Column {
                    Text(
                        section.title,
                        style = MaterialTheme.typography.titleSmall.catalogueText(),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.fillMaxWidth().padding(start = marginH, end = marginH, bottom = 8.dp),
                    )
                    LazyRow(
                        // Room for the focused card's scale-up on either side.
                        contentPadding = PaddingValues(horizontal = marginH, vertical = 6.dp),
                        horizontalArrangement = Arrangement.spacedBy(gap),
                    ) {
                        itemsIndexed(section.items, key = { i, item -> "$i:${item.title}" }) { index, item ->
                            val episode = (item as? VodItem.Episode)?.episode
                            VodCard(
                                title = item.title,
                                image = item.image,
                                subtitle = episode?.subtitle,
                                onClick = { onItem(item) },
                                modifier = Modifier
                                    .width(cardWidth)
                                    .then(if (sectionIndex == 0 && index == 0) Modifier.focusRequester(firstCard) else Modifier),
                            )
                        }
                    }
                }
            }
        }
    }

    LaunchedEffect(sections) {
        if (focusDriven && sections.isNotEmpty()) runCatching { firstCard.requestFocus() }
    }
}

class VodBrowseViewModel(
    private val repository: VodRepository,
    private val providerId: String,
) : ViewModel() {

    private val _state = MutableStateFlow<Loadable<List<VodSection>>>(Loadable.Loading)
    val state: StateFlow<Loadable<List<VodSection>>> = _state.asStateFlow()

    init { load(refresh = false) }

    fun retry() = load(refresh = true)

    private fun load(refresh: Boolean) {
        _state.value = Loadable.Loading
        viewModelScope.launch { _state.value = repository.home(providerId, refresh).toLoadable() }
    }

    class Factory(private val repository: VodRepository, private val providerId: String) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T = VodBrowseViewModel(repository, providerId) as T
    }
}
