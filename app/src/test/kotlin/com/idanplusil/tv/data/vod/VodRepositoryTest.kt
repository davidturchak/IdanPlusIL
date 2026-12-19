package com.idanplusil.tv.data.vod

import com.idanplusil.resolver.http.HttpClientFactory
import com.idanplusil.resolver.vod.VodError
import com.idanplusil.resolver.vod.VodResult
import com.idanplusil.resolver.vod.VodService
import com.idanplusil.tv.data.config.ChannelRepository
import com.idanplusil.tv.data.config.ConfigCache
import com.idanplusil.tv.data.config.RemoteConfigSource
import java.io.File
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** Real sockets and real time: the service's time budget would expire instantly under a virtual clock. */
class VodRepositoryTest {

    @get:Rule val tmp = TemporaryFolder()

    private lateinit var configServer: MockWebServer
    private lateinit var feedServer: MockWebServer
    private lateinit var repository: VodRepository

    private val feed = """{"Category":{"Category":[{"Name":"New","Items":{"Item":[{"title":"Clip","stream_url":"https://cdn.example/a.m3u8"}]}}]}}"""

    @Before fun start() = runBlocking {
        configServer = MockWebServer().apply { start() }
        feedServer = MockWebServer().apply { start() }
        val channels = ChannelRepository(
            ConfigCache(File(tmp.root, "config")),
            RemoteConfigSource(configServer.url("/channels.json").toString(), OkHttpClient()),
        )
        configServer.enqueue(
            MockResponse().setBody(
                """{"live":{"1":{"title":"One","stream":"https://a/x.m3u8"}},
                   "vod":{"feed":{"title":"Feed","source":{"type":"json_feed","feedUrl":"${feedServer.url("/feed")}"}}}}"""
            )
        )
        channels.refresh()
        repository = VodRepository(channels, VodService(VodService.defaultTechniques(), HttpClientFactory()))
    }

    @After fun stop() {
        configServer.shutdown()
        feedServer.shutdown()
    }

    @Test
    fun `providers come from the published config`() {
        assertEquals(listOf("feed"), repository.providers().map { it.id })
    }

    @Test
    fun `a loaded catalogue is served from memory on the way back`() = runBlocking {
        feedServer.enqueue(MockResponse().setBody(feed))

        assertTrue(repository.home("feed") is VodResult.Ok)
        assertTrue(repository.home("feed") is VodResult.Ok)

        assertEquals("one request for two visits", 1, feedServer.requestCount)
    }

    @Test
    fun `a failure is not cached, so Retry really retries`() = runBlocking {
        feedServer.enqueue(MockResponse().setResponseCode(500))
        feedServer.enqueue(MockResponse().setBody(feed))

        val first = repository.home("feed")
        assertEquals(VodError.Network, (first as VodResult.Failed).error)
        assertTrue(repository.home("feed") is VodResult.Ok)
        assertEquals(2, feedServer.requestCount)
    }

    @Test
    fun `refresh bypasses the cache`() = runBlocking {
        feedServer.enqueue(MockResponse().setBody(feed))
        feedServer.enqueue(MockResponse().setBody(feed))

        repository.home("feed")
        repository.home("feed", refresh = true)

        assertEquals(2, feedServer.requestCount)
    }

    @Test
    fun `resume points are kept only between the first half-minute and the credits`() {
        val hour = 3_600_000L
        assertFalse("too early to be worth resuming", VodProgressStore.isWorthResuming(10_000, hour))
        assertTrue(VodProgressStore.isWorthResuming(600_000, hour))
        assertFalse("finished", VodProgressStore.isWorthResuming((hour * 0.97).toLong(), hour))
        assertFalse("unknown duration", VodProgressStore.isWorthResuming(600_000, 0))
    }

    @Test
    fun `stored progress decodes, and junk is ignored`() {
        assertEquals(VodProgress(5, 10, 3), VodProgressStore.decode("5|10|3"))
        assertEquals(0.5f, VodProgressStore.decode("5|10|3")!!.fraction)
        assertEquals(null, VodProgressStore.decode("garbage"))
        assertEquals(null, VodProgressStore.decode("a|b|c"))
    }
}
