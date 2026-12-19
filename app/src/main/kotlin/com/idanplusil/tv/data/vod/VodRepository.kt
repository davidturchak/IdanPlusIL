package com.idanplusil.tv.data.vod

import com.idanplusil.resolver.model.StreamOption
import com.idanplusil.resolver.vod.VodEpisode
import com.idanplusil.resolver.vod.VodProvider
import com.idanplusil.resolver.vod.VodResult
import com.idanplusil.resolver.vod.VodSeason
import com.idanplusil.resolver.vod.VodSection
import com.idanplusil.resolver.vod.VodService
import com.idanplusil.resolver.vod.VodShow
import com.idanplusil.tv.data.config.ChannelRepository
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * The app's view of the VOD catalogue: [VodService] over the current channel
 * configuration, with a short-lived memory cache in front of it.
 *
 * The cache is not only about speed. Going back from a programme to its
 * provider's home, or from the player to the episode list, must not re-request
 * the same pages: the sites behind these catalogues flag clients by request
 * volume. Stream lookups are never cached here - a ticket is only good for
 * minutes, and the service fetches a fresh one per play.
 */
class VodRepository(
    private val channels: ChannelRepository,
    private val service: VodService,
    private val clockMillis: () -> Long = System::currentTimeMillis,
    private val ttlMillis: Long = 10 * 60_000L,
) {
    private class Entry(val at: Long, val value: Any)

    private val cache = ConcurrentHashMap<String, Entry>()

    fun providers(): List<VodProvider> = service.providers(channels.localSnapshot().config)

    fun provider(id: String): VodProvider? = providers().firstOrNull { it.id == id }

    suspend fun home(providerId: String, refresh: Boolean = false): VodResult<List<VodSection>> =
        cached("home:$providerId", refresh) { service.home(providerId, config()) }

    suspend fun seasons(show: VodShow, refresh: Boolean = false): VodResult<List<VodSeason>> =
        cached("seasons:${show.providerId}:${show.key}", refresh) { service.seasons(show, config()) }

    suspend fun episodes(season: VodSeason, show: VodShow?, refresh: Boolean = false): VodResult<List<VodEpisode>> =
        cached("episodes:${season.providerId}:${season.key}", refresh) { service.episodes(season, show, config()) }

    suspend fun streams(episode: VodEpisode): VodResult<List<StreamOption>> =
        withContext(Dispatchers.IO) { service.streams(episode, config()) }

    private fun config() = channels.localSnapshot().config

    /** Only successes are cached: a failure must be retryable at once. */
    private suspend fun <T> cached(
        key: String,
        refresh: Boolean,
        load: suspend () -> VodResult<T>,
    ): VodResult<T> {
        val now = clockMillis()
        if (!refresh) {
            cache[key]?.takeIf { now - it.at < ttlMillis }?.let {
                @Suppress("UNCHECKED_CAST")
                return VodResult.Ok(it.value as T)
            }
        }
        val result = withContext(Dispatchers.IO) { load() }
        if (result is VodResult.Ok) {
            if (cache.size >= MAX_ENTRIES) cache.entries.minByOrNull { it.value.at }?.let { cache.remove(it.key) }
            cache[key] = Entry(now, result.value as Any)
        }
        return result
    }

    private companion object {
        const val MAX_ENTRIES = 64
    }
}
