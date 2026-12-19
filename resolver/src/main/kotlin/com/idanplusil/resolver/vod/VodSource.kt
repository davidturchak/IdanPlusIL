package com.idanplusil.resolver.vod

import com.idanplusil.resolver.config.ResolverSpec
import com.idanplusil.resolver.http.HttpFacade
import com.idanplusil.resolver.model.StreamOption
import kotlinx.serialization.json.Json

/**
 * One way of reading a broadcaster's VOD catalogue.
 *
 * Same split as the live resolvers: the technique is code, everything that
 * breaks - URLs, selectors, section names, entitlement parameters - comes from
 * the provider's `source` block in channels.json.
 *
 * Implementations may throw: [VodService] owns totality, the time budget and
 * the classification of failures, exactly as the registry does for live
 * resolvers. Throw [VodBlockedException] for a bot check and
 * [VodUnplayableException] for an episode that cannot be played; anything else
 * is classified by type.
 */
interface VodSource {
    suspend fun home(http: HttpFacade): List<VodSection>

    suspend fun seasons(show: VodShow, http: HttpFacade): List<VodSeason>

    suspend fun episodes(season: VodSeason, show: VodShow?, http: HttpFacade): List<VodEpisode>

    suspend fun streams(episode: VodEpisode, http: HttpFacade): List<StreamOption>
}

/** Builds a [VodSource] for one provider from its config block. */
interface VodTechnique {
    val type: String

    fun create(providerId: String, spec: ResolverSpec, json: Json): VodSource
}

/** The site served a bot check (a challenge page or a redirect to one) instead of content. */
class VodBlockedException(message: String) : Exception(message)

/** The episode exists but has nothing this app can play - no manifest, or DRM. */
class VodUnplayableException(message: String) : Exception(message)

/** The page or feed did not have the shape the technique expects. */
class VodParseException(message: String) : Exception(message)
