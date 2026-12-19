package com.idanplusil.resolver.vod

import com.idanplusil.resolver.config.ResolverSpec
import com.idanplusil.resolver.http.HttpFacade
import com.idanplusil.resolver.http.appendQuery
import com.idanplusil.resolver.http.normalizeProtocolRelative
import com.idanplusil.resolver.http.resolveAgainst
import com.idanplusil.resolver.model.Container
import com.idanplusil.resolver.model.StreamOption
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import java.net.URLEncoder
import org.jsoup.Jsoup

/**
 * A catalogue served by a Next.js site.
 *
 * Such a site has its full data model behind every page: as JSON when the page
 * is asked for its data form ([Config.pageQuery], e.g. `platform=responsive`), or
 * embedded in the HTML as `<script id="__NEXT_DATA__">`. Either is read as data
 * rather than scraped as markup, whichever the response turns out to be:
 *
 *  - home: one JSON index of every programme, grouped into sections by the
 *    programme's path prefix (the provider's sub-brands);
 *  - programme page: its seasons, each with its own page;
 *  - season page: a menu whose entries carry the episode lists;
 *  - episode: its manifest - straight from the page data when the page names
 *    one, otherwise from the provider's playlist service, keyed by the video id
 *    and channel id the episode's service JSON ([Config.episodeQuery]) carries.
 *    An entitlement service then tickets it, the same service the live
 *    entitlement resolver uses.
 *
 * Requests are kept to the minimum the viewer's navigation needs and pages are
 * cached briefly: sites of this kind sit behind bot managers that flag clients
 * by request volume.
 */
class NextDataVodTechnique(
    private val clockMillis: () -> Long = System::currentTimeMillis,
) : VodTechnique {

    override val type: String = "next_data"

    @Serializable
    data class Section(val prefix: String, val title: String)

    /**
     * The provider's playlist service: given an episode's video id and channel
     * id, it lists the episode's media, one entry per format and CDN.
     */
    @Serializable
    data class Playlist(
        /** With `{videoId}` and `{channelId}` placeholders. */
        val url: String = "",
        /** Pointers into the episode's data for the two ids. */
        val videoIdKeys: List<String> = listOf("root/video/guid"),
        val channelIdKeys: List<String> = listOf("root/channelId"),
        val mediaPointer: String = "/media",
        val formatKey: String = "format",
        val urlKey: String = "url",
        val cdnKey: String = "cdn",
        /** Acceptable formats, best first. Entries in any other format are ignored. */
        val formats: List<String> = emptyList(),
    )

    @Serializable
    data class Config(
        val baseUrl: String = "",
        /** JSON listing every programme. */
        val indexUrl: String = "",
        val indexItemsPointer: String = "/items",
        val itemTitleKeys: List<String> = listOf("title"),
        val itemPathKeys: List<String> = listOf("pageUrl"),
        val itemImageKeys: List<String> = listOf("pic", "picUrl", "image"),
        /** Programmes are grouped by path prefix, in this order. A programme matching none is dropped. */
        val sections: List<Section> = emptyList(),
        val pageDataPointer: String = "/props/pageProps/data",
        /** Appended to programme and season page URLs to get their data as JSON. Blank fetches the HTML page. */
        val pageQuery: String = "",
        /** Where the data sits in a page's JSON form ("" = the whole response). */
        val jsonDataPointer: String = "",
        /** Appended to an episode page URL when reading it for its stream. */
        val episodeQuery: String = "",
        val seasonsKey: String = "seasons",
        val seasonTitleKeys: List<String> = listOf("seasonTitle", "title"),
        val seasonPathKeys: List<String> = listOf("pageUrl"),
        val menuKey: String = "menu",
        val vodsKey: String = "vods",
        val episodeTitleKeys: List<String> = listOf("title"),
        val episodeSubtitleKeys: List<String> = listOf("subtitle", "shortSubtitle", "extraInfo", "description"),
        val episodeImageKeys: List<String> = listOf("pic", "picUrl", "pics/0/picUrl", "image"),
        val episodePathKeys: List<String> = listOf("pageUrl"),
        /**
         * A programme that is one video (a special, a film) has no episode menu;
         * its page names the video itself. Pointers into the page data, for that
         * one episode's page and its art and blurb; its title is the programme's.
         */
        val singleVideoPathKeys: List<String> = listOf("vod/pageUrl"),
        val singleVideoImageKeys: List<String> = listOf("hero/pics/0/picUrl", "seo/image"),
        val singleVideoSubtitleKeys: List<String> = listOf("hero/description"),
        val singleVideoTitleKeys: List<String> = listOf("seo/title"),
        /** Where an episode's data names its manifest directly, as pointers into that data. Tried before [playlist]. */
        val manifestKeys: List<String> = listOf("seo/schema/video/contentUrl"),
        val playlist: Playlist? = null,
        val entitlement: VodEntitlementConfig? = null,
        /** Substrings of a redirect URL or page body that mean "bot check", not content. */
        val blockMarkers: List<String> = emptyList(),
        val defaultSeasonTitle: String = "Episodes",
        val cacheTtlSeconds: Long = 300,
    )

    override fun create(providerId: String, spec: ResolverSpec, json: Json): VodSource =
        Source(providerId, spec.decode(json), json, clockMillis)

    private class Source(
        private val providerId: String,
        private val cfg: Config,
        private val json: Json,
        private val clockMillis: () -> Long,
    ) : VodSource {

        private val cache = PageCache(clockMillis, cfg.cacheTtlSeconds * 1000)

        override suspend fun home(http: HttpFacade): List<VodSection> {
            if (cfg.indexUrl.isBlank()) throw VodParseException("no indexUrl configured")
            val body = http.fetch(cfg.indexUrl, cfg.blockMarkers).body
            val items = runCatching { json.parseToJsonElement(body) }
                .getOrElse { throw VodParseException("index is not JSON") }
                .at(cfg.indexItemsPointer).arr()
                .mapNotNull { it.obj() }
            if (items.isEmpty()) throw VodParseException("index lists no programmes")

            val shows = items.mapNotNull { item ->
                val path = item.firstString(cfg.itemPathKeys) ?: return@mapNotNull null
                val title = item.firstString(cfg.itemTitleKeys) ?: return@mapNotNull null
                VodShow(providerId, path, title, item.firstString(cfg.itemImageKeys)?.absolute())
            }.distinctBy { it.key }

            return cfg.sections.map { section ->
                VodSection(
                    section.title,
                    shows.filter { it.key.startsWith(section.prefix) }.map { VodItem.Show(it) },
                )
            }
        }

        override suspend fun seasons(show: VodShow, http: HttpFacade): List<VodSeason> {
            val page = pageData(show.key, http)
            val seasons = page.data[cfg.seasonsKey].arr().mapNotNull { it.obj() }.mapNotNull { s ->
                val path = s.firstString(cfg.seasonPathKeys) ?: return@mapNotNull null
                VodSeason(providerId, path, s.firstString(cfg.seasonTitleKeys) ?: cfg.defaultSeasonTitle)
            }.distinctBy { it.key }
            // A programme without a season list is its own single season.
            return seasons.ifEmpty { listOf(VodSeason(providerId, page.canonicalPath ?: show.key, cfg.defaultSeasonTitle)) }
        }

        override suspend fun episodes(season: VodSeason, show: VodShow?, http: HttpFacade): List<VodEpisode> {
            val page = pageData(season.key, http)
            val menu = page.data[cfg.menuKey].arr().mapNotNull { it.obj() }
            // The menu can describe several seasons; take the one for this page
            // (by the path asked for, then by the page's own canonical path), and
            // only fall back to "the one that has episodes" when unambiguous.
            fun entryFor(path: String?) = path?.let { p -> menu.firstOrNull { it.firstString(cfg.seasonPathKeys) == p } }
            val entry = entryFor(season.key)
                ?: entryFor(page.canonicalPath)
                ?: menu.filter { it[cfg.vodsKey].arr().isNotEmpty() }.singleOrNull()
                ?: menu.firstOrNull { it[cfg.vodsKey].arr().isNotEmpty() }
                ?: return listOfNotNull(singleVideo(page.data, show))
                    .ifEmpty { throw VodParseException("no episode list on ${season.key}") }

            return entry[cfg.vodsKey].arr().mapNotNull { it.obj() }.mapNotNull { vod ->
                val path = vod.firstString(cfg.episodePathKeys) ?: return@mapNotNull null
                VodEpisode(
                    providerId = providerId,
                    key = path,
                    title = vod.firstString(cfg.episodeTitleKeys) ?: return@mapNotNull null,
                    subtitle = vod.firstString(cfg.episodeSubtitleKeys),
                    image = vod.firstString(cfg.episodeImageKeys)?.absolute(),
                    showTitle = show?.title,
                )
            }.distinctBy { it.key }
        }

        override suspend fun streams(episode: VodEpisode, http: HttpFacade): List<StreamOption> {
            // Not cached: the page is only read to find the manifest, once per play.
            val data = readData(fetchPage(episode.key, cfg.episodeQuery, http))
            val (manifest, cdn) = cfg.manifestKeys.firstNotNullOfOrNull { data.at(it).str() }
                ?.let { it.normalizeProtocolRelative() to null }
                ?: fromPlaylist(data, episode.key, http)

            val (url, expiresAt) = cfg.entitlement
                ?.takeIf { it.entitlementUrl.isNotBlank() }
                ?.let { http.entitle(it, manifest, clockMillis(), cdn ?: it.cdn) }
                ?: (manifest to null)

            return listOf(
                StreamOption(
                    url = url,
                    label = episode.title,
                    priority = 100,
                    expiresAtMillis = expiresAt,
                    container = Container.HLS,
                )
            )
        }

        /** The one episode of a programme that is a single video, if the page names it. */
        private fun singleVideo(data: JsonObject, show: VodShow?): VodEpisode? {
            val path = data.firstString(cfg.singleVideoPathKeys) ?: return null
            val title = show?.title ?: data.firstString(cfg.singleVideoTitleKeys) ?: return null
            return VodEpisode(
                providerId = providerId,
                key = path,
                title = title,
                subtitle = data.firstString(cfg.singleVideoSubtitleKeys),
                image = data.firstString(cfg.singleVideoImageKeys)?.absolute(),
                showTitle = show?.title,
            )
        }

        /** The manifest and its CDN, from the playlist service. */
        private suspend fun fromPlaylist(data: JsonObject, path: String, http: HttpFacade): Pair<String, String?> {
            val playlist = cfg.playlist?.takeIf { it.url.isNotBlank() }
                ?: throw VodUnplayableException("no manifest on $path")
            val videoId = playlist.videoIdKeys.firstNotNullOfOrNull { data.at(it).str() }
                ?: throw VodUnplayableException("no video id on $path")
            val channelId = playlist.channelIdKeys.firstNotNullOfOrNull { data.at(it).str() }.orEmpty()
            val url = playlist.url
                .replace("{videoId}", URLEncoder.encode(videoId, "UTF-8"))
                .replace("{channelId}", URLEncoder.encode(channelId, "UTF-8"))
            val body = http.fetch(url, cfg.blockMarkers).body
            val media = runCatching { json.parseToJsonElement(body.trim()) }
                .getOrElse { throw VodParseException("playlist is not JSON") }
                .at(playlist.mediaPointer).arr().mapNotNull { it.obj() }
            val best = playlist.formats.firstNotNullOfOrNull { format ->
                media.firstOrNull { it[playlist.formatKey].str() == format && it[playlist.urlKey].str() != null }
            } ?: throw VodUnplayableException("no playable format in the playlist for $path")
            return best[playlist.urlKey].str()!!.normalizeProtocolRelative() to best[playlist.cdnKey].str()
        }

        private class Page(val data: JsonObject, val canonicalPath: String?)

        private suspend fun pageData(path: String, http: HttpFacade): Page {
            cache.get(path)?.let { return it as Page }
            val data = readData(fetchPage(path, cfg.pageQuery, http))
            val page = Page(data, data.firstString(cfg.seasonPathKeys))
            cache.put(path, page)
            page.canonicalPath?.let { cache.put(it, page) }
            return page
        }

        private suspend fun fetchPage(path: String, query: String, http: HttpFacade): String {
            val url = path.absolute()
            return http.fetch(if (query.isBlank()) url else url.appendQuery(query), cfg.blockMarkers).body
        }

        /** A page's data, from its JSON form or from the `__NEXT_DATA__` its HTML embeds - whichever came back. */
        private fun readData(body: String): JsonObject {
            val text = body.trimStart('\uFEFF', ' ', '\n', '\r', '\t')
            if (text.startsWith("{")) {
                val root = runCatching { json.parseToJsonElement(text) }
                    .getOrElse { throw VodParseException("page data is not JSON") }
                return root.at(cfg.jsonDataPointer).obj() ?: throw VodParseException("no page data at ${cfg.jsonDataPointer}")
            }
            val raw = Jsoup.parse(body).selectFirst("script#__NEXT_DATA__")?.data()
                ?: throw VodParseException("no __NEXT_DATA__")
            val root: JsonElement = runCatching { json.parseToJsonElement(raw) }
                .getOrElse { throw VodParseException("__NEXT_DATA__ is not JSON") }
            return root.at(cfg.pageDataPointer).obj() ?: throw VodParseException("no page data at ${cfg.pageDataPointer}")
        }

        private fun String.absolute(): String =
            if (startsWith("http") || startsWith("//")) normalizeProtocolRelative() else resolveAgainst(cfg.baseUrl + "/")
    }
}

/** A tiny TTL cache for parsed pages. Bounded, so browsing a long catalogue cannot grow it without limit. */
internal class PageCache(
    private val clockMillis: () -> Long,
    private val ttlMillis: Long,
    private val maxEntries: Int = 32,
) {
    private val entries = object : LinkedHashMap<String, Pair<Long, Any>>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Pair<Long, Any>>?) = size > maxEntries
    }

    @Synchronized
    fun get(key: String): Any? {
        val (at, value) = entries[key] ?: return null
        if (clockMillis() - at > ttlMillis) { entries.remove(key); return null }
        return value
    }

    @Synchronized
    fun put(key: String, value: Any) {
        entries[key] = clockMillis() to value
    }
}
