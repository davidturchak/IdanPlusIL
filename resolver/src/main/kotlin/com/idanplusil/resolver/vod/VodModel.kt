package com.idanplusil.resolver.vod

import kotlinx.serialization.Serializable

/**
 * The VOD catalogue model, shared by every provider technique.
 *
 * Every navigable thing carries an opaque [key] that only its own technique
 * interprets: a page path, a feed URL, a stream URL. The app never parses one;
 * it hands the object back to the service to go one level deeper. That keeps
 * "where does the next level come from" a technique detail, so a provider that
 * moves from HTML to an API changes one file and no screen.
 *
 * The types are @Serializable because the app passes them between Activities.
 */

/** One broadcaster's catalogue, as listed on the VOD tab. */
data class VodProvider(
    val id: String,
    val title: String,
    /** Same convention as a channel logo: an `http(s)` URL or a bundled drawable name. */
    val logo: String? = null,
    val sortOrder: Int = 0,
)

/** A programme. Opening it lists its seasons. */
@Serializable
data class VodShow(
    val providerId: String,
    val key: String,
    val title: String,
    val image: String? = null,
)

/** One season of a programme. A programme without seasons gets exactly one. */
@Serializable
data class VodSeason(
    val providerId: String,
    val key: String,
    val title: String,
)

/** Something playable. */
@Serializable
data class VodEpisode(
    val providerId: String,
    val key: String,
    val title: String,
    val subtitle: String? = null,
    val image: String? = null,
    /** The programme it belongs to, for the player overlay. */
    val showTitle: String? = null,
)

/**
 * A card on a provider's home screen: either a programme to open or, for a
 * provider whose catalogue is a flat feed of clips, something to play directly.
 */
sealed interface VodItem {
    val title: String
    val image: String?

    data class Show(val show: VodShow) : VodItem {
        override val title: String get() = show.title
        override val image: String? get() = show.image
    }

    data class Episode(val episode: VodEpisode) : VodItem {
        override val title: String get() = episode.title
        override val image: String? get() = episode.image
    }
}

/** A titled row of cards on a provider's home screen. */
data class VodSection(val title: String, val items: List<VodItem>)

/** Why a catalogue call produced nothing. The app turns each into its own message. */
enum class VodError {
    /** Could not reach the site, or it timed out. */
    Network,

    /**
     * The site answered with a bot check instead of content. Not something
     * to retry in a loop or to work around: the message says to try later.
     */
    Blocked,

    /** The site answered, but not in a shape the technique understands - the scraper needs a config or code fix. */
    Parse,

    /** Nothing playable: no manifest, or the episode is DRM-protected. */
    Unplayable,

    /** The provider is switched off or unknown in the published config. */
    Disabled,
}

sealed interface VodResult<out T> {
    data class Ok<T>(val value: T) : VodResult<T>
    data class Failed(val error: VodError, val message: String? = null) : VodResult<Nothing>

    fun getOrNull(): T? = (this as? Ok)?.value
}
