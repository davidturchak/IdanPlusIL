package com.idanplusil.resolver.vod

import com.idanplusil.resolver.config.ResolverSpec
import com.idanplusil.resolver.http.HttpFacade
import com.idanplusil.resolver.http.normalizeProtocolRelative
import com.idanplusil.resolver.http.resolveAgainst
import com.idanplusil.resolver.model.Container
import com.idanplusil.resolver.model.StreamOption
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import org.jsoup.select.Elements

/**
 * A server-rendered catalogue: lobby pages list programmes, a programme page
 * lists its seasons as links, each season page lists its episodes, and an
 * episode page embeds its player configuration as JSON in a `<script>` tag.
 *
 * Every selector is configuration. Episode pages whose player config declares
 * DRM are reported as unplayable rather than handed to the player.
 */
class SeasonPagesVodTechnique : VodTechnique {

    override val type: String = "season_pages"

    @Serializable
    data class Lobby(
        val url: String,
        val title: String,
        /** Overrides [Config.lobbyScope] for this lobby. */
        val scope: String? = null,
    )

    @Serializable
    data class Config(
        val baseUrl: String = "",
        /** Each lobby page becomes one section of the provider's home screen. */
        val lobbies: List<Lobby> = emptyList(),
        /** A programme link's path must match this; anything else on the lobby (episodes, articles, nav) is ignored. */
        val showPathPattern: String = "",
        /**
         * CSS selector for the part of a lobby that is its own catalogue. Site-wide
         * carousels repeat the same programmes on every lobby, so without a scope
         * each section would open with the same row. Blank reads the whole page;
         * a scope that matches nothing means the page changed.
         */
        val lobbyScope: String = "",
        /** Where a programme card keeps its title, tried in order; falls back to the image's alt text. */
        val showTitleSelectors: List<String> = listOf(".logos-title", ".cr-title", "h3", "h2"),
        val seasonLinkSelector: String = "a.program-season-tab",
        val episodeLinkSelector: String = "#program-episodes a.cr-item",
        val episodeTitleSelectors: List<String> = listOf(".cr-title", "h3"),
        val playerConfigSelector: String = "script[data-redge-config]",
        /** Pointers into the player config, best first. A `dash` key yields a DASH option. */
        val manifestKeys: List<String> = listOf("file/hls", "file/dash"),
        val drmKeys: List<String> = listOf("drm/widevine", "drm/playready"),
        val blockMarkers: List<String> = emptyList(),
        val defaultSeasonTitle: String = "Episodes",
        val cacheTtlSeconds: Long = 300,
    )

    override fun create(providerId: String, spec: ResolverSpec, json: Json): VodSource =
        Source(providerId, spec.decode(json), json)

    private class Source(
        private val providerId: String,
        private val cfg: Config,
        private val json: Json,
    ) : VodSource {

        private val showPattern = cfg.showPathPattern.takeIf { it.isNotBlank() }?.toRegex()
        private val cache = PageCache(System::currentTimeMillis, cfg.cacheTtlSeconds * 1000)

        override suspend fun home(http: HttpFacade): List<VodSection> {
            if (cfg.lobbies.isEmpty()) throw VodParseException("no lobbies configured")
            return cfg.lobbies.map { lobby ->
                val doc = document(lobby.url, http)
                val scope = (lobby.scope ?: cfg.lobbyScope).trim()
                val root: Elements = if (scope.isEmpty()) Elements(doc) else doc.select(scope)
                if (root.isEmpty()) throw VodParseException("lobby scope '$scope' matched nothing on ${lobby.url}")
                val shows = root.select("a[href]")
                    .mapNotNull { a -> showFrom(a) }
                    // The same programme appears in several carousels on one
                    // lobby; the first occurrence (with its title) wins.
                    .distinctBy { it.key }
                VodSection(lobby.title, shows.map { VodItem.Show(it) })
            }
        }

        override suspend fun seasons(show: VodShow, http: HttpFacade): List<VodSeason> {
            val doc = document(show.key, http)
            val seasons = doc.select(cfg.seasonLinkSelector).mapNotNull { a ->
                val href = a.attr("href").takeIf { it.isNotBlank() } ?: return@mapNotNull null
                VodSeason(providerId, href.absolute(), a.text().ifBlank { cfg.defaultSeasonTitle })
            }.distinctBy { it.key }
            return seasons.ifEmpty { listOf(VodSeason(providerId, show.key, cfg.defaultSeasonTitle)) }
        }

        override suspend fun episodes(season: VodSeason, show: VodShow?, http: HttpFacade): List<VodEpisode> {
            val doc = document(season.key, http)
            val episodes = doc.select(cfg.episodeLinkSelector).mapNotNull { a ->
                val href = a.attr("href").takeIf { it.isNotBlank() } ?: return@mapNotNull null
                val img = a.selectFirst("img")
                val title = cfg.episodeTitleSelectors.firstNotNullOfOrNull { a.selectFirst(it)?.text()?.takeIf(String::isNotBlank) }
                    ?: a.attr("aria-label").takeIf { it.isNotBlank() }
                    ?: img?.attr("alt")?.substringAfterLast('|')?.trim()?.takeIf { it.isNotBlank() }
                    ?: return@mapNotNull null
                VodEpisode(
                    providerId = providerId,
                    key = href.absolute(),
                    title = title,
                    image = img?.attr("src")?.takeIf { it.isNotBlank() }?.absolute(),
                    showTitle = show?.title,
                )
            }.distinctBy { it.key }
            if (episodes.isEmpty()) throw VodParseException("no episodes on ${season.key}")
            return episodes
        }

        override suspend fun streams(episode: VodEpisode, http: HttpFacade): List<StreamOption> {
            val html = http.fetch(episode.key, cfg.blockMarkers).body
            val raw = Jsoup.parse(html).selectFirst(cfg.playerConfigSelector)?.data()
                ?: throw VodUnplayableException("no player on ${episode.key}")
            val config = runCatching { json.parseToJsonElement(raw) as JsonObject }
                .getOrElse { throw VodParseException("player config is not a JSON object") }

            if (cfg.drmKeys.any { key -> config.at(key).let { it != null && it !is JsonNull && it.isNonEmptyDrm() } }) {
                throw VodUnplayableException("DRM-protected")
            }

            val options = cfg.manifestKeys.mapIndexedNotNull { index, key ->
                val url = config.at(key).str()?.normalizeProtocolRelative() ?: return@mapIndexedNotNull null
                StreamOption(
                    url = url,
                    label = episode.title,
                    priority = 100 - index * 10,
                    container = if (key.contains("dash", ignoreCase = true)) Container.DASH else Container.HLS,
                )
            }.distinctBy { it.url }
            if (options.isEmpty()) throw VodUnplayableException("no manifest in player config")
            return options
        }

        private fun showFrom(a: Element): VodShow? {
            val href = a.attr("href").takeIf { it.isNotBlank() } ?: return null
            val path = runCatching { java.net.URI(href.absolute()).path }.getOrNull() ?: return null
            if (showPattern != null && !showPattern.matches(path)) return null
            val img = a.selectFirst("img")
            val title = cfg.showTitleSelectors.firstNotNullOfOrNull { a.selectFirst(it)?.text()?.takeIf(String::isNotBlank) }
                ?: img?.attr("alt")?.substringBefore('|')?.trim()?.takeIf { it.isNotBlank() }
                ?: return null
            return VodShow(providerId, href.absolute(), title, img?.attr("src")?.takeIf { it.isNotBlank() }?.absolute())
        }

        private suspend fun document(url: String, http: HttpFacade): Document {
            val key = url.absolute()
            cache.get(key)?.let { return it as Document }
            val response = http.fetch(key, cfg.blockMarkers)
            return Jsoup.parse(response.body, response.finalUrl).also { cache.put(key, it) }
        }

        private fun String.absolute(): String =
            if (startsWith("http") || startsWith("//")) normalizeProtocolRelative() else resolveAgainst(cfg.baseUrl + "/")
    }
}

/** A DRM block like `{"src": null}` (present but empty) is not DRM. */
private fun kotlinx.serialization.json.JsonElement.isNonEmptyDrm(): Boolean = when (this) {
    is JsonObject -> values.any { it !is JsonNull && (it.str() != null || it is JsonObject && it.isNonEmptyDrm()) }
    else -> str() != null
}
