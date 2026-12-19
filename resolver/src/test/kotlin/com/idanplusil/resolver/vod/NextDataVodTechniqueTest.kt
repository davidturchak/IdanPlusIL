package com.idanplusil.resolver.vod

import com.idanplusil.resolver.http.HttpResponse
import com.idanplusil.resolver.model.Container
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest
import org.junit.Test

class NextDataVodTechniqueTest {

    private val base = "https://site.example"
    private val config = vodConfig(
        """
        { "p": { "title": "Provider", "source": {
            "type": "next_data", "headersRef": "browser",
            "baseUrl": "$base",
            "indexUrl": "$base/index?platform=responsive",
            "sections": [ { "prefix": "/vod-main/", "title": "Main" }, { "prefix": "/vod-kids/", "title": "Kids" } ],
            "entitlement": { "entitlementUrl": "https://ent.example/svc.jsp", "ticketTtlSeconds": 600 },
            "blockMarkers": [ "validate.example", "eudaEnableAgent" ]
        } } }
        """
    )
    private val source = sourceFor(NextDataVodTechnique(clockMillis = { 1_000L }), "p", config)

    @Test
    fun `home groups programmes into the configured sections and drops the rest`() = runTest {
        val http = exactFake(ok("$base/index?platform=responsive", vodFixture("next_data/index.json")))

        val sections = source.home(http)

        assertEquals(listOf("Main", "Kids"), sections.map { it.title })
        val main = sections[0].items.map { (it as VodItem.Show).show }
        // Deduplicated by path, untitled entries skipped, the shorts prefix matches no section.
        assertEquals(listOf("Show A"), main.map { it.title })
        assertEquals("/vod-main/show_a", main[0].key)
        assertEquals("https://img.example/a.jpg", main[0].image)
        assertEquals(listOf("Show B"), sections[1].items.map { it.title })
    }

    @Test
    fun `seasons come from the programme page and its episodes need no second request`() = runTest {
        val http = exactFake(ok("$base/vod-main/show_a", vodFixture("next_data/show.html")))
        val show = VodShow("p", "/vod-main/show_a", "Show A")

        val seasons = source.seasons(show, http)
        assertEquals(listOf("2026", "2025"), seasons.map { it.title })

        // The programme page *is* the current season's page (its canonical
        // path), so listing that season's episodes is served from the cache.
        val episodes = source.episodes(seasons[0], show, http)
        assertEquals(1, http.requests.size, "programme page fetched once")
        assertEquals(listOf("Episode 2", "Episode 1"), episodes.map { it.title })
        assertEquals("The second one", episodes[0].subtitle)
        assertEquals("https://img.example/e2.jpg", episodes[0].image)
        assertEquals("$base/img/e1.jpg", episodes[1].image, "relative image made absolute")
        assertEquals("Show A", episodes[0].showTitle)
    }

    @Test
    fun `a season page lists only its own episodes when the menu holds several`() = runTest {
        val http = exactFake(ok("$base/vod-main/show_a-2025", vodFixture("next_data/show.html")))

        val episodes = source.episodes(VodSeason("p", "/vod-main/show_a-2025", "2025"), null, http)

        assertEquals(listOf("Old"), episodes.map { it.title })
    }

    @Test
    fun `a programme without a season list is one season`() = runTest {
        val http = exactFake(ok("$base/vod-kids/show_b", vodFixture("next_data/single.html")))

        val seasons = source.seasons(VodShow("p", "/vod-kids/show_b", "Show B"), http)

        assertEquals(1, seasons.size)
        assertEquals("/vod-kids/show_b", seasons[0].key)
        assertEquals(listOf("Only"), source.episodes(seasons[0], null, http).map { it.title })
    }

    @Test
    fun `streams entitle the page's manifest and apply the ticket to the granted URL`() = runTest {
        val manifest = "https://vod-cdn.example/i/VOD/show_a/e1/,550,850,.mp4.csmil/master.m3u8"
        val http = com.idanplusil.resolver.FakeHttpFacade(
            mapOf(
                "$base/vod-main/show_a-2026/VOD-1.htm" to HttpResponse(200, vodFixture("next_data/episode.html"), "$base/vod-main/show_a-2026/VOD-1.htm"),
                "https://ent.example/svc.jsp" to HttpResponse(200, vodFixture("next_data/entitlement.json"), "https://ent.example/svc.jsp"),
            )
        )

        val options = source.streams(VodEpisode("p", "/vod-main/show_a-2026/VOD-1.htm", "Episode 1"), http)

        val option = options.single()
        assertEquals("$manifest?hdnea=st%3D1~exp%3D2~acl%3D%2F*~hmac%3Dabc", option.url)
        assertEquals(Container.HLS, option.container)
        assertEquals(1_000L + 600_000L, option.expiresAtMillis)
        val entitlementCall = http.requests[1].url
        assertTrue(entitlementCall.startsWith("https://ent.example/svc.jsp?et=gt&lp="), entitlementCall)
        assertTrue(entitlementCall.contains("lp=https%3A%2F%2Fvod-cdn.example%2F"), "the full manifest URL is entitled: $entitlementCall")
        assertTrue(entitlementCall.endsWith("&rv=AKAMAI"), entitlementCall)
    }

    @Test
    fun `a denied ticket is unplayable, not a network error`() = runTest {
        val http = com.idanplusil.resolver.FakeHttpFacade(
            mapOf(
                "$base/e" to HttpResponse(200, vodFixture("next_data/episode.html"), "$base/e"),
                "https://ent.example/svc.jsp" to HttpResponse(200, vodFixture("next_data/entitlement_denied.json"), "https://ent.example/svc.jsp"),
            )
        )
        assertFailsWith<VodUnplayableException> { source.streams(VodEpisode("p", "/e", "E"), http) }
    }

    @Test
    fun `an episode page without a manifest is unplayable`() = runTest {
        val http = exactFake(ok("$base/e", vodFixture("next_data/episode_nomanifest.html")))
        assertFailsWith<VodUnplayableException> { source.streams(VodEpisode("p", "/e", "E"), http) }
    }

    // ---- The JSON route: page data asked for as JSON, the episode's stream via the playlist service. ----

    private val jsonSource = sourceFor(
        NextDataVodTechnique(clockMillis = { 1_000L }),
        "p",
        vodConfig(
            """
            { "p": { "title": "Provider", "source": {
                "type": "next_data", "headersRef": "browser",
                "baseUrl": "$base",
                "indexUrl": "$base/index?platform=responsive",
                "pageQuery": "platform=responsive",
                "episodeQuery": "type=service&device=desktop",
                "manifestKeys": [],
                "playlist": {
                    "url": "$base/AjaxPage?jspName=playlist.jsp&vcmid={videoId}&videoChannelId={channelId}",
                    "formats": [ "AKAMAI_HLS", "CASTTIME_HLS" ]
                },
                "entitlement": { "entitlementUrl": "https://ent.example/svc.jsp", "ticketTtlSeconds": 600 }
            } } }
            """
        ),
    )

    @Test
    fun `with a page query, programme and season data are read from the JSON form`() = runTest {
        val http = exactFake(ok("$base/vod-main/show_a?platform=responsive", vodFixture("next_data/show.json")))
        val show = VodShow("p", "/vod-main/show_a", "Show A")

        val seasons = jsonSource.seasons(show, http)
        assertEquals(listOf("2026", "2025"), seasons.map { it.title })

        // The 2026 season page is the programme page's canonical path: served from cache.
        val episodes = jsonSource.episodes(seasons[0], show, http)
        assertEquals(listOf("Episode 2", "Episode 1"), episodes.map { it.title })
        assertEquals(1, http.requests.size)
    }

    @Test
    fun `a programme that is one video becomes a season with that one episode`() = runTest {
        val http = exactFake(ok("$base/vod-main/special?platform=responsive", vodFixture("next_data/single_video.json")))
        val show = VodShow("p", "/vod-main/special", "The Special")

        val season = jsonSource.seasons(show, http).single()
        val episode = jsonSource.episodes(season, show, http).single()

        assertEquals("/vod-main/special-s1/VOD-9.htm", episode.key)
        assertEquals("The Special", episode.title)
        assertEquals("The whole show, once", episode.subtitle)
        assertEquals("https://img.example/special.jpg", episode.image)
    }

    @Test
    fun `a season with neither a menu nor a video of its own is a parse failure`() = runTest {
        val http = exactFake(ok("$base/vod-main/empty-s1?platform=responsive", vodFixture("next_data/empty_season.json")))
        assertFailsWith<VodParseException> {
            jsonSource.episodes(VodSeason("p", "/vod-main/empty-s1", "S1"), null, http)
        }
    }

    @Test
    fun `an episode without a manifest is resolved through the playlist, best format first, ticketed for its CDN`() = runTest {
        val http = com.idanplusil.resolver.FakeHttpFacade(
            mapOf(
                "$base/vod-main/show_a-2026/VOD-1.htm?type=service&device=desktop" to
                    HttpResponse(200, vodFixture("next_data/episode_service.json"), "$base/vod-main/show_a-2026/VOD-1.htm"),
                "$base/AjaxPage?jspName=playlist.jsp" to HttpResponse(200, vodFixture("next_data/playlist.json"), "$base/AjaxPage"),
                "https://ent.example/svc.jsp" to HttpResponse(200, vodFixture("next_data/entitlement.json"), "https://ent.example/svc.jsp"),
            )
        )

        val option = jsonSource.streams(VodEpisode("p", "/vod-main/show_a-2026/VOD-1.htm", "Episode 1"), http).single()

        assertEquals("$base/AjaxPage?jspName=playlist.jsp&vcmid=guid-1&videoChannelId=chan-1", http.requests[1].url)
        val entitlementCall = http.requests[2].url
        // AKAMAI_HLS beats the CASTTIME_HLS entry listed before it; protocol-relative is made absolute.
        assertTrue(entitlementCall.contains("lp=https%3A%2F%2Fvod-cdn.example%2Fi%2FVOD%2Fshow_a%2Fe1%2F"), entitlementCall)
        assertTrue(entitlementCall.endsWith("&rv=AKAMAI"), entitlementCall)
        assertTrue(option.url.endsWith("master.m3u8?hdnea=st%3D1~exp%3D2~acl%3D%2F*~hmac%3Dabc"), option.url)
    }

    @Test
    fun `a playlist with no accepted format is unplayable`() = runTest {
        val http = com.idanplusil.resolver.FakeHttpFacade(
            mapOf(
                "$base/e?type=service&device=desktop" to HttpResponse(200, vodFixture("next_data/episode_service.json"), "$base/e"),
                "$base/AjaxPage" to HttpResponse(200, vodFixture("next_data/playlist_nohls.json"), "$base/AjaxPage"),
            )
        )
        assertFailsWith<VodUnplayableException> { jsonSource.streams(VodEpisode("p", "/e", "E"), http) }
    }

    @Test
    fun `a bot check is recognised from the redirect target or the page body`() = runTest {
        val redirected = com.idanplusil.resolver.FakeHttpFacade(
            mapOf("$base/vod-main/show_a" to HttpResponse(200, "<html>please wait</html>", "https://validate.example/?ssa=1"))
        )
        assertFailsWith<VodBlockedException> { source.seasons(VodShow("p", "/vod-main/show_a", "A"), redirected) }

        val challenged = exactFake(ok("$base/vod-main/show_a", vodFixture("next_data/challenge.html")))
        assertFailsWith<VodBlockedException> { source.seasons(VodShow("p", "/vod-main/show_a", "A"), challenged) }
    }
}
