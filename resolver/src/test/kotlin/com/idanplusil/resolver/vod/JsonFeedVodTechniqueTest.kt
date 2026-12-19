package com.idanplusil.resolver.vod

import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest
import org.junit.Test

class JsonFeedVodTechniqueTest {

    private val feedUrl = "https://feed.example/vod.txt"
    private val config = vodConfig(
        """{ "s": { "title": "Sport", "source": { "type": "json_feed", "feedUrl": "$feedUrl", "streamParam": "src" } } }"""
    )
    private val source = sourceFor(JsonFeedVodTechnique(), "s", config)

    @Test
    fun `the feed parses despite its BOM and raw control characters`() = runTest {
        val http = exactFake(ok(feedUrl, vodFixture("json_feed/feed.txt")))

        val sections = source.home(http)

        // The combo grouping has no clips of its own and is dropped; its child
        // category is read; the empty category is dropped.
        assertEquals(listOf("New", "League"), sections.map { it.title })
        val clips = sections[0].items.map { (it as VodItem.Episode).episode }
        assertEquals(listOf("Goal of the week", "Second"), clips.map { it.title })
        assertEquals("17:10 - 18.12.26", clips[0].subtitle)
        assertEquals("https://img.example/1.jpg", clips[0].image)
    }

    @Test
    fun `the manifest is unwrapped from the player URL, encoded or not`() = runTest {
        val http = exactFake(ok(feedUrl, vodFixture("json_feed/feed.txt")))

        val clips = source.home(http).flatMap { it.items }.map { (it as VodItem.Episode).episode }

        assertEquals(
            listOf(
                "https://cdn.example/a/HLS/playlist.m3u8",
                "https://cdn.example/b/playlist.m3u8",
                "https://cdn.example/c/playlist.m3u8",
            ),
            clips.map { it.key },
        )
    }

    @Test
    fun `a clip plays from its key with no further request`() = runTest {
        val http = exactFake()
        val options = source.streams(VodEpisode("s", "https://cdn.example/c/playlist.m3u8", "Lone clip"), http)

        assertEquals(listOf("https://cdn.example/c/playlist.m3u8"), options.map { it.url })
        assertTrue(http.requests.isEmpty())
    }

    @Test
    fun `a clip key that is not a URL is unplayable`() = runTest {
        assertFailsWith<VodUnplayableException> {
            source.streams(VodEpisode("s", "javascript:alert(1)", "x"), exactFake())
        }
    }

    @Test
    fun `a feed that is not JSON is a parse failure`() = runTest {
        val http = exactFake(ok(feedUrl, "<html>maintenance</html>"))
        assertFailsWith<VodParseException> { source.home(http) }
    }
}
