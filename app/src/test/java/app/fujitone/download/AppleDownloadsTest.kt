package app.fujitone.download

import app.fujitone.data.StreamTarget
import app.fujitone.data.model.Song
import app.fujitone.data.settings.DownloadQuality
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.ByteArrayOutputStream

class AppleDownloadsTest {

    private lateinit var server: MockWebServer

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        AppleDownloads.retryDelayMs = { 1L }
    }

    @After
    fun tearDown() {
        server.shutdown()
        AppleDownloads.retryDelayMs = { app.fujitone.playback.StreamRetryPolicy.retryDelayMs(it) }
    }

    private fun song(id: String = "1440857781") = Song(
        videoId = id,
        title = "Track",
        artist = "Artist",
        thumbnailUrl = null,
    )

    @Test
    fun downloadQualityMapsToAppleLevels() {
        assertEquals("efficient", AppleDownloads.qualityFor(DownloadQuality.STANDARD))
        assertEquals("high", AppleDownloads.qualityFor(DownloadQuality.HIGH))
        assertEquals("lossless", AppleDownloads.qualityFor(DownloadQuality.LOSSLESS))
        assertEquals("hires", AppleDownloads.qualityFor(DownloadQuality.HIRES))
    }

    @Test
    fun downloadAskFollowsQualityAndAtmosMode() {
        assertEquals("lossless", AppleDownloads.qualityAskFor(DownloadQuality.LOSSLESS, app.fujitone.data.settings.AtmosMode.OFF, true))
        assertEquals(
            "hires+headphones",
            AppleDownloads.qualityAskFor(DownloadQuality.HIRES, app.fujitone.data.settings.AtmosMode.HEADPHONES, true),
        )
        assertEquals(
            "lossless+speakers",
            AppleDownloads.qualityAskFor(DownloadQuality.LOSSLESS, app.fujitone.data.settings.AtmosMode.SPEAKERS, false),
        )
        assertEquals(
            "lossless+ec3",
            AppleDownloads.qualityAskFor(DownloadQuality.LOSSLESS, app.fujitone.data.settings.AtmosMode.DOLBY_ATMOS, true),
        )
        assertEquals(
            "lossless",
            AppleDownloads.qualityAskFor(DownloadQuality.LOSSLESS, app.fujitone.data.settings.AtmosMode.DOLBY_ATMOS, false),
        )
    }

    @Test
    fun formatBadgeNamesAtmosAndHiRes() {
        assertEquals(
            "Atmos",
            AppleDownloads.formatBadge(StreamTarget(url = "http://127.0.0.1:9/a", codec = "eac3", quality = "atmos-binaural")),
        )
        assertEquals(
            "Hi-Res",
            AppleDownloads.formatBadge(StreamTarget(url = "http://127.0.0.1:9/a", codec = "pcm", bitDepth = 24, sampleRate = 96000)),
        )
    }

    @Test
    fun routeDescribesAppleStreamAndBadgesLossless() {
        val target = StreamTarget(
            url = "http://127.0.0.1:9/stream.m4a",
            type = "m4a",
            codec = "alac",
            quality = "lossless",
            sampleRate = 44100,
            bitDepth = 16,
            size = 5_000_000,
        )
        val route = AppleDownloads.route(song(), target) { target }
        assertEquals("m4a", route.extension)
        assertEquals("audio/mp4", route.mimeType)
        assertEquals("ALAC", route.downloadFormat)
        assertTrue(route.taggable)
        assertTrue(route.describe.contains("lossless"))
    }

    @Test
    fun routeHasNoBadgeForPlainAac() {
        val target = StreamTarget(url = "http://127.0.0.1:9/stream.m4a", codec = "aac", size = 100)
        assertEquals(null, AppleDownloads.formatBadge(target))
    }

    @Test
    fun fetchWritesEveryByteAndReportsProgress() = runBlocking {
        val payload = ByteArray(150_000) { (it % 251).toByte() }
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setHeader("Content-Type", "audio/mp4")
                .setBody(Buffer().write(payload)),
        )
        val target = StreamTarget(url = server.url("/song.m4a").toString(), size = payload.size.toLong())
        val out = ByteArrayOutputStream()
        val progress = mutableListOf<Pair<Long, Long>>()
        AppleDownloads.fetch("123", target, out, onProgress = { written, total -> progress += written to total })

        assertArrayEquals(payload, out.toByteArray())
        assertEquals(payload.size.toLong(), progress.last().first)
        assertEquals(payload.size.toLong(), progress.last().second)
        assertTrue(progress.size > 1)
    }

    @Test
    fun fetchRetriesAServerErrorThenSucceeds() = runBlocking {
        val payload = "hello apple music".toByteArray()
        server.enqueue(MockResponse().setResponseCode(503))
        server.enqueue(MockResponse().setResponseCode(200).setBody(Buffer().write(payload)))
        val target = StreamTarget(url = server.url("/song.m4a").toString(), size = payload.size.toLong())
        val out = ByteArrayOutputStream()
        AppleDownloads.fetch("123", target, out, onProgress = { _, _ -> })

        assertArrayEquals(payload, out.toByteArray())
        assertEquals(2, server.requestCount)
    }

    @Test
    fun fetchStopsAtOnceOnAPermanentClientError() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(404))
        val target = StreamTarget(url = server.url("/missing.m4a").toString(), size = 10)
        val out = ByteArrayOutputStream()
        var threw = false
        try {
            AppleDownloads.fetch("123", target, out, onProgress = { _, _ -> })
        } catch (e: java.io.IOException) {
            threw = true
            assertTrue(e.message?.contains("404") == true)
        }
        assertTrue("a permanent 404 must not be retried", threw)
        assertEquals(1, server.requestCount)
    }

    @Test
    fun fetchRefreshesTheTargetOnAuthFailure() = runBlocking {
        val payload = "fresh stream".toByteArray()
        server.enqueue(MockResponse().setResponseCode(401))
        server.enqueue(MockResponse().setResponseCode(200).setBody(Buffer().write(payload)))
        val oldTarget = StreamTarget(url = server.url("/old.m4a").toString(), size = payload.size.toLong())
        val newTarget = StreamTarget(url = server.url("/fresh.m4a").toString(), size = payload.size.toLong())
        var refreshes = 0
        val out = ByteArrayOutputStream()
        AppleDownloads.fetch("123", oldTarget, out, onProgress = { _, _ -> }, resolveAgain = {
            refreshes++
            newTarget
        })

        assertArrayEquals(payload, out.toByteArray())
        assertEquals(1, refreshes)
        assertEquals(2, server.requestCount)
        assertNotNull(server.takeRequest())
    }

    @Test
    fun unsatisfiedContentRangeParsesItsTotal() {
        assertEquals(5000L, AppleDownloads.parseUnsatisfiedTotal("bytes */5000"))
        assertEquals(null, AppleDownloads.parseUnsatisfiedTotal("bytes */"))
        assertEquals(null, AppleDownloads.parseUnsatisfiedTotal("bytes 0-10/5000"))
        assertEquals(null, AppleDownloads.parseUnsatisfiedTotal(null))
    }
}
