package com.idanplusil.resolver.vod

import com.idanplusil.resolver.config.ResolverSpec
import com.idanplusil.resolver.http.HttpFacade
import com.idanplusil.resolver.http.normalizeProtocolRelative
import com.idanplusil.resolver.model.Container
import com.idanplusil.resolver.model.StreamOption
import java.net.URLDecoder
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

/**
 * A catalogue published as one JSON feed of categories, each a flat list of
 * clips that already carry their stream URL. There are no programmes or
 * seasons: each category is a section and each clip plays directly.
 *
 * The stream URL may be wrapped in a player page URL (`player?src=<manifest>`);
 * [Config.streamParam] names the query parameter to unwrap.
 */
class JsonFeedVodTechnique : VodTechnique {

    override val type: String = "json_feed"

    @Serializable
    data class Config(
        val feedUrl: String = "",
        val categoriesPointer: String = "/Category/Category",
        val categoryTitleKeys: List<String> = listOf("Name", "title"),
        val itemsPointer: String = "/Items/Item",
        /** Categories may nest one level (a "combo" grouping); their children are read too. */
        val childCategoriesKey: String = "Category",
        val itemTitleKeys: List<String> = listOf("title"),
        val itemSubtitleKeys: List<String> = listOf("video_date", "abstract"),
        val itemImageKeys: List<String> = listOf("img_upload", "image"),
        val itemStreamKeys: List<String> = listOf("stream_url", "stream_url_bak"),
        val streamParam: String? = "src",
        val maxSections: Int = 40,
        val blockMarkers: List<String> = emptyList(),
    )

    override fun create(providerId: String, spec: ResolverSpec, json: Json): VodSource =
        Source(providerId, spec.decode(json), json)

    private class Source(
        private val providerId: String,
        private val cfg: Config,
        private val json: Json,
    ) : VodSource {

        override suspend fun home(http: HttpFacade): List<VodSection> {
            if (cfg.feedUrl.isBlank()) throw VodParseException("no feedUrl configured")
            val root = parseFeed(http.fetch(cfg.feedUrl, cfg.blockMarkers).body)
            val categories = root.at(cfg.categoriesPointer).asList().flatMap { cat ->
                listOf(cat) + cat.obj()?.get(cfg.childCategoriesKey).asList()
            }.mapNotNull { it.obj() }
            if (categories.isEmpty()) throw VodParseException("feed has no categories")

            return categories
                .mapNotNull { cat ->
                    val title = cat.firstString(cfg.categoryTitleKeys) ?: return@mapNotNull null
                    val clips = cat.at(cfg.itemsPointer).asList().mapNotNull { it.obj()?.let(::clip) }
                        .distinctBy { it.key }
                    VodSection(title, clips.map { VodItem.Episode(it) })
                }
                .filter { it.items.isNotEmpty() }
                .distinctBy { it.title }
                .take(cfg.maxSections)
        }

        // A flat feed has no programmes: every card plays directly.
        override suspend fun seasons(show: VodShow, http: HttpFacade): List<VodSeason> = emptyList()

        override suspend fun episodes(season: VodSeason, show: VodShow?, http: HttpFacade): List<VodEpisode> = emptyList()

        override suspend fun streams(episode: VodEpisode, http: HttpFacade): List<StreamOption> {
            val url = episode.key.takeIf { it.startsWith("https://") || it.startsWith("http://") }
                ?: throw VodUnplayableException("clip has no stream URL")
            return listOf(StreamOption(url, episode.title, 100, container = Container.AUTO))
        }

        private fun clip(item: JsonObject): VodEpisode? {
            val stream = cfg.itemStreamKeys.firstNotNullOfOrNull { key -> item[key].str()?.let(::unwrap) }
                ?: return null
            return VodEpisode(
                providerId = providerId,
                // The stream itself is the key: nothing further to look up at play time.
                key = stream,
                title = item.firstString(cfg.itemTitleKeys) ?: return null,
                subtitle = item.firstString(cfg.itemSubtitleKeys),
                image = item.firstString(cfg.itemImageKeys)?.normalizeProtocolRelative(),
            )
        }

        /** `https://player.example/?src=https://cdn/.../playlist.m3u8&live=False` -> the manifest. */
        private fun unwrap(raw: String): String? {
            val url = raw.normalizeProtocolRelative()
            val param = cfg.streamParam ?: return url.takeIf { it.startsWith("http") }
            // Split by hand: these query strings carry raw spaces and Hebrew,
            // which java.net.URI rejects.
            val query = url.substringAfter('?', "").takeIf { it.isNotEmpty() }
            val inner = query?.split('&')
                ?.firstOrNull { it.startsWith("$param=") }
                ?.removePrefix("$param=")
                ?.let { URLDecoder.decode(it, "UTF-8") }
            return (inner ?: url).takeIf { it.startsWith("http") }
        }

        /**
         * The feed is served with a byte-order mark and raw control characters
         * inside string values, both of which strict JSON rejects. Whitespace
         * controls become spaces (harmless between tokens, and inside a title);
         * the rest are dropped.
         */
        private fun parseFeed(body: String): JsonElement {
            val cleaned = buildString(body.length) {
                for (c in body.removePrefix("\uFEFF")) {
                    when {
                        c == '\n' || c == '\r' || c == '\t' -> append(' ')
                        c < ' ' -> Unit
                        else -> append(c)
                    }
                }
            }
            return runCatching { json.parseToJsonElement(cleaned) }
                .getOrElse { throw VodParseException("feed is not JSON") }
        }

        /** Some feeds collapse a one-element list to the bare object. */
        private fun JsonElement?.asList(): List<JsonElement> = when (this) {
            is JsonArray -> this
            is JsonObject -> listOf(this)
            else -> emptyList()
        }
    }
}
