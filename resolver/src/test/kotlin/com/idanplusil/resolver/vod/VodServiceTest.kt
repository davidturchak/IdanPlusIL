package com.idanplusil.resolver.vod

import com.idanplusil.resolver.config.ConfigLoader
import com.idanplusil.resolver.http.HttpClientFactory
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Test

/**
 * Real sockets (MockWebServer) and real time: under runTest's virtual clock the
 * service's withTimeout would expire the moment a request suspended.
 */
class VodServiceTest {

    private val server = MockWebServer().apply { start() }
    private val service = VodService(VodService.defaultTechniques(), HttpClientFactory())

    @After
    fun tearDown() = server.shutdown()

    private fun feedConfig(extra: String = "") = vodConfig(
        """
        {
          "feed": { "title": "Feed", "sort": 20, "source": { "type": "json_feed", "headersRef": "browser", "feedUrl": "${server.url("/feed")}" } },
          "off":  { "show": false, "source": { "type": "json_feed", "feedUrl": "x" } },
          "future": { "title": "Future", "source": { "type": "hologram" } },
          "bare": { "title": "No source" }
          $extra
        }
        """
    )

    @Test
    fun `providers lists only visible ones with a known technique, in sort order`() {
        val config = feedConfig(""", "first": { "title": "First", "sort": 10, "source": { "type": "json_feed", "feedUrl": "y" } }""")

        assertEquals(listOf("first", "feed"), service.providers(config).map { it.id })
    }

    @Test
    fun `a hidden, unknown or missing provider is Disabled, never an exception`() = runBlocking {
        val config = feedConfig()
        for (id in listOf("off", "future", "bare", "nope")) {
            val result = service.home(id, config)
            assertIs<VodResult.Failed>(result, id)
            assertEquals(VodError.Disabled, result.error, id)
        }
    }

    @Test
    fun `a 403 from a catalogue page is Blocked, a 500 is Network, junk is Parse`() = runBlocking {
        val config = feedConfig()
        server.enqueue(MockResponse().setResponseCode(403))
        assertEquals(VodError.Blocked, (service.home("feed", config) as VodResult.Failed).error)
        server.enqueue(MockResponse().setResponseCode(500))
        assertEquals(VodError.Network, (service.home("feed", config) as VodResult.Failed).error)
        server.enqueue(MockResponse().setBody("<html>"))
        assertEquals(VodError.Parse, (service.home("feed", config) as VodResult.Failed).error)
    }

    @Test
    fun `catalogue requests carry the provider's header set`() = runBlocking {
        server.enqueue(MockResponse().setBody(vodFixture("json_feed/feed.txt")))

        val result = service.home("feed", feedConfig())

        assertIs<VodResult.Ok<List<VodSection>>>(result)
        assertEquals("TestBrowser/1.0", server.takeRequest().getHeader("User-Agent"))
    }

    @Test
    fun `stream options carry the media part of the header set, not page-navigation headers`() = runBlocking {
        val episode = VodEpisode("feed", "https://cdn.example/c/playlist.m3u8", "Clip")

        val options = (service.streams(episode, feedConfig()) as VodResult.Ok).value

        val headers = options.single().headers
        assertEquals("TestBrowser/1.0", headers["User-Agent"])
        assertEquals("https://site.example/", headers["Referer"])
        assertNull(headers["Accept"], "a navigation Accept header does not belong on a segment request")
    }

    @Test
    fun `a slow site fails as Network within the budget`() = runBlocking {
        val slow = VodService(VodService.defaultTechniques(), HttpClientFactory(), budgetMs = 300)
        server.enqueue(MockResponse().setBody("{}").setHeadersDelay(5, java.util.concurrent.TimeUnit.SECONDS))

        val result = slow.home("feed", feedConfig())

        assertEquals(VodError.Network, (result as VodResult.Failed).error)
    }

    @Test
    fun `a published file without a vod block keeps the bundled providers`() {
        val loader = ConfigLoader()
        val bundled = feedConfig()
        val remoteWithout = loader.parse("""{ "live": { "2": { "title": "Two" } } }""")
        val remoteEmpty = loader.parse("""{ "live": { "2": { "title": "Two" } }, "vod": {} }""")

        assertNotNull(loader.merge(bundled, remoteWithout).vod?.get("feed"), "no block: bundled providers stay")
        assertEquals(emptyMap(), loader.merge(bundled, remoteEmpty).vod, "an explicit empty block switches VOD off")
    }

    @Test
    fun `one malformed provider entry does not cost the others`() {
        val bad = mutableListOf<String>()
        val config = ConfigLoader(onBadEntry = { id, _ -> bad += id }).parse(
            """{ "live": {}, "vod": { "good": { "title": "G", "source": { "type": "json_feed" } }, "broken": { "sort": "not a number", "show": [1] } } }"""
        )

        assertEquals(setOf("good"), config.vod?.keys)
        assertEquals(listOf("vod:broken"), bad)
    }
}
