package com.idanplusil.resolver.vod

import com.idanplusil.resolver.model.Container
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlinx.coroutines.test.runTest
import org.junit.Test

class SeasonPagesVodTechniqueTest {

    private val base = "https://kids.example"
    private val config = vodConfig(
        """
        { "k": { "title": "Kids", "source": {
            "type": "season_pages",
            "baseUrl": "$base",
            "lobbies": [ { "url": "$base/lobby/tiny/", "title": "Tiny" } ],
            "showPathPattern": "^/content/kids/[^/]+/[^/]+/$"
        } } }
        """
    )
    private val source = sourceFor(SeasonPagesVodTechnique(), "k", config)

    @Test
    fun `a lobby yields its programmes, once each, and nothing else`() = runTest {
        val http = exactFake(ok("$base/lobby/tiny/", vodFixture("season_pages/lobby.html")))

        val section = source.home(http).single()

        assertEquals("Tiny", section.title)
        val shows = section.items.map { (it as VodItem.Show).show }
        // Nav links, episode links and off-site links fail the path pattern;
        // the repeat card for Show One is dropped; Show Two's title comes from alt text.
        assertEquals(listOf("Show One", "Show Two"), shows.map { it.title })
        assertEquals("$base/content/kids/main/show_one/", shows[0].key)
        assertEquals("$base/media/one.png?width=233", shows[0].image)
        assertEquals("https://cdn.example/two.png", shows[1].image)
    }

    @Test
    fun `a lobby scope keeps site-wide carousels out of the section`() = runTest {
        val scoped = sourceFor(SeasonPagesVodTechnique(), "k", scopedConfig(".content-grid-section"))
        val http = exactFake(ok("$base/lobby/tiny/", vodFixture("season_pages/lobby_scoped.html")))

        val shows = scoped.home(http).single().items.map { (it as VodItem.Show).show }

        assertEquals(listOf("Tiny One", "Tiny Two"), shows.map { it.title })
    }

    @Test
    fun `a lobby scope that matches nothing is a parse failure, not an empty row`() = runTest {
        val scoped = sourceFor(SeasonPagesVodTechnique(), "k", scopedConfig(".gone"))
        val http = exactFake(ok("$base/lobby/tiny/", vodFixture("season_pages/lobby_scoped.html")))

        assertFailsWith<VodParseException> { scoped.home(http) }
    }

    private fun scopedConfig(scope: String) = vodConfig(
        """
        { "k": { "title": "Kids", "source": {
            "type": "season_pages",
            "baseUrl": "$base",
            "lobbies": [ { "url": "$base/lobby/tiny/", "title": "Tiny" } ],
            "showPathPattern": "^/content/kids/[^/]+/[^/]+/$",
            "lobbyScope": "$scope"
        } } }
        """
    )

    @Test
    fun `season tabs become seasons and the episode list is scoped to its container`() = runTest {
        val http = exactFake(
            ok("$base/content/kids/main/show_one/", vodFixture("season_pages/show.html")),
            ok("$base/content/kids/main/show_one/s2/", vodFixture("season_pages/show.html")),
        )
        val show = VodShow("k", "$base/content/kids/main/show_one/", "Show One")

        val seasons = source.seasons(show, http)
        assertEquals(listOf("Season 2", "Season 1"), seasons.map { it.title })
        assertEquals("$base/content/kids/main/show_one/s2/", seasons[0].key)

        val episodes = source.episodes(seasons[0], show, http)
        // "Elsewhere" sits outside #program-episodes and must not leak in.
        assertEquals(listOf("First", "Second label"), episodes.map { it.title })
        assertEquals("$base/content/kids/main/show_one/s2/201/", episodes[0].key)
        assertEquals("$base/media/201.jpg?width=490", episodes[0].image)
        assertEquals("Show One", episodes[0].showTitle)
    }

    @Test
    fun `a programme without season tabs is its own single season`() = runTest {
        val url = "$base/content/kids/main/show_two/"
        val http = exactFake(ok(url, vodFixture("season_pages/noseasons.html")))

        val seasons = source.seasons(VodShow("k", url, "Show Two"), http)

        assertEquals(listOf(url), seasons.map { it.key })
        assertEquals(listOf("Seven"), source.episodes(seasons[0], null, http).map { it.title })
        assertEquals(1, http.requests.size, "the page is read once for both")
    }

    @Test
    fun `the player config yields HLS first, then DASH`() = runTest {
        val url = "$base/content/kids/main/show_one/s2/201/"
        val http = exactFake(ok(url, vodFixture("season_pages/episode.html")))

        val options = source.streams(VodEpisode("k", url, "First"), http)

        assertEquals(
            listOf(
                "https://cdn.example/hls/vod/201/Manifest.ism/playlist.m3u8?fmp4" to Container.HLS,
                "https://cdn.example/dash/vod/201/Manifest.ism" to Container.DASH,
            ),
            options.map { it.url to it.container },
        )
        assertEquals(options.sortedByDescending { it.priority }, options)
    }

    @Test
    fun `a DRM-protected episode is unplayable, not handed to the player`() = runTest {
        val url = "$base/e/"
        val http = exactFake(ok(url, vodFixture("season_pages/episode_drm.html")))
        assertFailsWith<VodUnplayableException> { source.streams(VodEpisode("k", url, "E"), http) }
    }

    @Test
    fun `a page with no player is unplayable`() = runTest {
        val url = "$base/e/"
        val http = exactFake(ok(url, "<html><body>nothing here</body></html>"))
        assertFailsWith<VodUnplayableException> { source.streams(VodEpisode("k", url, "E"), http) }
    }
}
