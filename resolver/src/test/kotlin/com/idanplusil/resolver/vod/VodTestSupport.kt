package com.idanplusil.resolver.vod

import com.idanplusil.resolver.FakeHttpFacade
import com.idanplusil.resolver.config.ConfigLoader
import com.idanplusil.resolver.config.RemoteChannelConfig
import com.idanplusil.resolver.http.HttpFacade
import com.idanplusil.resolver.http.HttpResponse

internal fun vodFixture(path: String): String = FakeHttpFacade.fixture("vod/$path")

/** A config with one channel (so it is a valid file) and the given `vod` block. */
internal fun vodConfig(vodBlock: String): RemoteChannelConfig = ConfigLoader().parse(
    """
    {
      "schema": 1,
      "headerSets": { "browser": { "User-Agent": "TestBrowser/1.0", "Accept": "text/html", "Referer": "https://site.example/" } },
      "live": { "1": { "title": "One", "stream": "https://example.org/1.m3u8" } },
      "vod": $vodBlock
    }
    """.trimIndent()
)

/** Runs one source directly against a fake, bypassing the service's HTTP client plumbing. */
internal fun sourceFor(technique: VodTechnique, providerId: String, config: RemoteChannelConfig): VodSource =
    technique.create(providerId, config.vod!!.getValue(providerId).source!!, ConfigLoader.DefaultJson)

/** A fake whose responses are exact-URL matches; anything else is a 404, so a stray request shows up. */
internal fun exactFake(vararg pairs: Pair<String, HttpResponse>): FakeHttpFacade = FakeHttpFacade(pairs.toMap())

internal fun ok(url: String, body: String) = url to HttpResponse(200, body, url)

internal fun HttpFacade.asFake(): FakeHttpFacade = this as FakeHttpFacade
