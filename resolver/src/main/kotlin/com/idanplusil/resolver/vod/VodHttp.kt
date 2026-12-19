package com.idanplusil.resolver.vod

import com.idanplusil.resolver.config.ConfigLoader
import com.idanplusil.resolver.dto.EntitlementResponse
import com.idanplusil.resolver.http.HttpFacade
import com.idanplusil.resolver.http.HttpResponse
import com.idanplusil.resolver.http.appendQuery
import com.idanplusil.resolver.http.normalizeProtocolRelative
import java.io.IOException
import java.net.URLEncoder
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * GET a catalogue page or feed, turning the ways a site says "not for you"
 * into [VodBlockedException].
 *
 * A bot manager typically answers 302 to a validation host (which OkHttp
 * follows, so it shows up in [HttpResponse.finalUrl]) or serves a 200 page
 * whose body is a challenge script. Both are recognised from the
 * provider's configured [markers]. A 403 or 429 is reported the same way: for
 * a catalogue page it means the site refused this client, and hammering it
 * with retries is exactly what gets a client flagged.
 */
internal suspend fun HttpFacade.fetch(url: String, markers: List<String>): HttpResponse {
    val response = get(url)
    if (response.code == 403 || response.code == 429) throw VodBlockedException("HTTP ${response.code} from $url")
    if (!response.isSuccessful) throw IOException("HTTP ${response.code} from $url")
    val probe = response.finalUrl + "\n" + response.body.take(BLOCK_SNIFF_CHARS)
    markers.firstOrNull { it.isNotBlank() && probe.contains(it) }?.let {
        throw VodBlockedException("bot check ($it) at ${response.finalUrl}")
    }
    return response
}

/** Challenge scripts announce themselves in the first few kilobytes. */
private const val BLOCK_SNIFF_CHARS = 16_384

/** The entitlement parameters a provider needs; the names match the live `entitlement` resolver's. */
@Serializable
data class VodEntitlementConfig(
    val entitlementUrl: String = "",
    val lpParam: String = "lp",
    val cdnParam: String = "rv",
    val etParam: String = "et",
    val etValue: String = "gt",
    val cdn: String = "AKAMAI",
    val ticketTtlSeconds: Long = 600,
)

/**
 * Asks the provider's entitlement service for a ticket for exactly [manifest]
 * and returns the URL the response grants, ticket appended. As on the live
 * path, the ticket is applied only to the URL the response names.
 *
 * @return the ticketed URL and its expiry (epoch millis).
 */
internal suspend fun HttpFacade.entitle(
    cfg: VodEntitlementConfig,
    manifest: String,
    nowMillis: Long = System.currentTimeMillis(),
    /** The CDN the manifest is served from, when the provider says (a playlist entry's `cdn`). */
    cdn: String = cfg.cdn,
): Pair<String, Long> {
    val url = cfg.entitlementUrl
        .appendQuery("${cfg.etParam}=${cfg.etValue}")
        .appendQuery("${cfg.lpParam}=${URLEncoder.encode(manifest, "UTF-8")}")
        .appendQuery("${cfg.cdnParam}=${URLEncoder.encode(cdn, "UTF-8")}")
    val response = get(url)
    if (!response.isSuccessful) throw IOException("entitlement HTTP ${response.code}")
    val parsed = runCatching {
        ConfigLoader.DefaultJson.decodeFromString(EntitlementResponse.serializer(), response.body)
    }.getOrElse { throw VodParseException("unparseable entitlement") }
    if (!parsed.granted) throw VodUnplayableException("entitlement denied (caseId=${parsed.caseId})")
    val ticket = parsed.tickets.first { it.ticket.isNotBlank() }
    val granted = ticket.url.takeIf { it.startsWith("http") || it.startsWith("//") }
        ?.normalizeProtocolRelative() ?: manifest
    return granted.appendQuery(ticket.ticket) to nowMillis + cfg.ticketTtlSeconds * 1000
}

// ---- Small JSON helpers: catalogue JSON is loosely typed and fields come and go. ----

internal fun JsonElement?.obj(): JsonObject? = this as? JsonObject

internal fun JsonElement?.arr(): List<JsonElement> = (this as? JsonArray).orEmpty()

internal fun JsonElement?.str(): String? = (this as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }

/** Walks a `/a/b/0/c` pointer; numeric segments index arrays. */
internal fun JsonElement?.at(pointer: String): JsonElement? =
    pointer.split('/').filter { it.isNotEmpty() }.fold(this) { node, segment ->
        when (node) {
            is JsonObject -> node[segment]
            is JsonArray -> segment.toIntOrNull()?.let { node.getOrNull(it) }
            else -> null
        }
    }

/** The first non-blank string among [keys]; each key may itself be a pointer. */
internal fun JsonObject.firstString(keys: List<String>): String? =
    keys.firstNotNullOfOrNull { key -> (if ('/' in key) at(key) else this[key]).str() }
