package com.idanplusil.tv.ui.channels

import androidx.compose.runtime.Immutable
import com.idanplusil.resolver.model.Channel
import com.idanplusil.resolver.vod.VodProvider
import com.idanplusil.tv.data.config.ConfigError

/** The two halves of the home screen. */
enum class HomeTab { Live, Vod }

@Immutable
sealed interface ChannelsUiState {
    data object Loading : ChannelsUiState

    @Immutable
    data class Content(
        val channels: List<Channel>,
        /** The published list could not be refreshed; this is cached or bundled data. */
        val stale: Boolean = false,
        /** VOD catalogues enabled in the same config; the VOD tab is hidden when empty. */
        val vodProviders: List<VodProvider> = emptyList(),
    ) : ChannelsUiState

    data object Empty : ChannelsUiState

    data class Error(val reason: ConfigError) : ChannelsUiState
}
