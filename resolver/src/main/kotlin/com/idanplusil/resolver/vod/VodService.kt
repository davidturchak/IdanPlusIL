package com.idanplusil.resolver.vod

import com.idanplusil.resolver.ChannelResolutionService.Companion.forMedia
import com.idanplusil.resolver.ResolverLog
import com.idanplusil.resolver.config.ConfigLoader
import com.idanplusil.resolver.config.RemoteChannelConfig
import com.idanplusil.resolver.http.HttpClientFactory
import com.idanplusil.resolver.http.HttpFacade
import com.idanplusil.resolver.http.SourceSpec
import com.idanplusil.resolver.model.Stage
import com.idanplusil.resolver.model.StreamOption
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject

/**
 * The one entry point for VOD, with the live path's guarantees.
 *
 * Every call is total (a [VodResult], never an exception), bounded by a time
 * budget, and logged at the point it broke. Each provider gets its own HTTP
 * client derived from the shared base, with its own cookie jar, so a session
 * one site sets never leaks into another's requests.
 */
class VodService(
    techniques: List<VodTechnique>,
    private val clients: HttpClientFactory,
    private val budgetMs: Long = DEFAULT_BUDGET_MS,
    private val json: Json = ConfigLoader.DefaultJson,
) {
    private val byType = techniques.associateBy { it.type }

    // Keyed by the whole spec so a config push that changes a provider's
    // parameters builds a fresh source instead of reusing a stale one.
    private val sources = ConcurrentHashMap<Pair<String, JsonObject>, VodSource>()

    fun providers(config: RemoteChannelConfig): List<VodProvider> =
        config.visibleVod()
            .filter { (_, cfg) -> cfg.source?.type in byType }
            .map { (id, cfg) -> VodProvider(id, cfg.title ?: id, cfg.logo, cfg.sort) }

    suspend fun home(providerId: String, config: RemoteChannelConfig): VodResult<List<VodSection>> =
        call(providerId, config, "home") { source, http ->
            source.home(http).filter { it.items.isNotEmpty() }
        }

    suspend fun seasons(show: VodShow, config: RemoteChannelConfig): VodResult<List<VodSeason>> =
        call(show.providerId, config, "seasons") { source, http -> source.seasons(show, http) }

    suspend fun episodes(
        season: VodSeason,
        show: VodShow?,
        config: RemoteChannelConfig,
    ): VodResult<List<VodEpisode>> =
        call(season.providerId, config, "episodes") { source, http -> source.episodes(season, show, http) }

    /**
     * Playable options for [episode], best first, each carrying the headers the
     * player must send: the player fetches segments through its own client, so
     * the identity used while resolving (User-Agent, Referer, session cookies)
     * has to travel on the option, as it does for live channels.
     */
    suspend fun streams(episode: VodEpisode, config: RemoteChannelConfig): VodResult<List<StreamOption>> {
        val spec = config.vod?.get(episode.providerId)?.source
        val headers = spec?.let { config.headersFor(it) }.orEmpty()
        val sourceSpec = sourceSpecFor(episode.providerId, headers)
        return call(episode.providerId, config, "streams") { source, http ->
            val options = source.streams(episode, http)
            if (options.isEmpty()) throw VodUnplayableException("no stream")
            options.map { option ->
                val cookie = clients.cookieHeaderFor(sourceSpec, option.url)
                val merged = buildMap {
                    putAll(headers.forMedia())
                    if (cookie != null) put("Cookie", cookie)
                    putAll(option.headers)
                }
                option.copy(headers = merged, cookies = option.cookies ?: cookie)
            }.sortedByDescending { it.priority }
        }
    }

    private suspend fun <T> call(
        providerId: String,
        config: RemoteChannelConfig,
        stage: String,
        block: suspend (VodSource, HttpFacade) -> T,
    ): VodResult<T> {
        val cfg = config.vod?.get(providerId)?.takeIf { it.show }
            ?: return VodResult.Failed(VodError.Disabled, "provider '$providerId' is not enabled")
        val spec = cfg.source ?: return VodResult.Failed(VodError.Disabled, "no source block")
        val technique = byType[spec.type]
            ?: return VodResult.Failed(VodError.Disabled, "unknown VOD technique '${spec.type}'")

        val result: VodResult<T> = try {
            val source = sources.getOrPut(providerId to spec.raw) { technique.create(providerId, spec, json) }
            val http = clients.facadeFor(sourceSpecFor(providerId, config.headersFor(spec)))
            VodResult.Ok(withTimeout(budgetMs) { block(source, http) })
        } catch (e: TimeoutCancellationException) {
            VodResult.Failed(VodError.Network, "exceeded ${budgetMs}ms")
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            VodResult.Failed(e.toVodError(), e.message ?: e::class.java.simpleName)
        }
        if (result is VodResult.Failed) {
            ResolverLog.breakPoint("vod:$providerId", spec.type, result.error.toStage(), "$stage: ${result.message.orEmpty()}")
        }
        return result
    }

    private fun sourceSpecFor(providerId: String, headers: Map<String, String>) = SourceSpec(
        key = "vod:$providerId",
        headers = headers,
        useCookies = true,
    )

    private fun Throwable.toVodError(): VodError = when (this) {
        is VodBlockedException -> VodError.Blocked
        is VodUnplayableException -> VodError.Unplayable
        is VodParseException, is SerializationException, is IllegalArgumentException,
        is IllegalStateException, is NoSuchElementException, is IndexOutOfBoundsException -> VodError.Parse
        is IOException -> VodError.Network
        else -> VodError.Parse
    }

    private fun VodError.toStage(): Stage = when (this) {
        VodError.Network -> Stage.FETCH
        VodError.Blocked -> Stage.FETCH
        VodError.Parse -> Stage.PARSE
        VodError.Unplayable -> Stage.EXTRACT
        VodError.Disabled -> Stage.PARSE
    }

    companion object {
        /** Catalogue pages are bigger than a live resolve; the player has its own deadline on top. */
        const val DEFAULT_BUDGET_MS = 15_000L

        fun defaultTechniques(): List<VodTechnique> = listOf(
            NextDataVodTechnique(),
            SeasonPagesVodTechnique(),
            JsonFeedVodTechnique(),
        )
    }
}
