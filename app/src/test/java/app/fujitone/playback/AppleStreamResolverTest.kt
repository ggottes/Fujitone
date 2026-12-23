package app.fujitone.playback

import app.fujitone.data.StreamTarget
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class AppleStreamResolverTest {

    private var now = 1_000_000L
    private val calls = AtomicInteger()
    private val freshCalls = AtomicInteger()
    private var gate: CountDownLatch? = null

    @Before
    fun setUp() {
        AppleStreamResolver.resetForTest()
        now = 1_000_000L
        calls.set(0)
        freshCalls.set(0)
        gate = null
        AppleStreamResolver.clock = { now }
        AppleStreamResolver.resolveStream = { id, quality ->
            calls.incrementAndGet()
            gate?.await(5, TimeUnit.SECONDS)
            Result.success(
                StreamTarget(
                    url = "http://127.0.0.1:9/$id/$quality",
                    codec = "alac",
                    quality = quality,
                    durationMs = 180_000,
                    size = 1_000,
                    soundCheckGainDb = -2.0,
                ),
            )
        }
    }

    @After
    fun tearDown() {
        AppleStreamResolver.resetForTest()
    }

    private fun target(id: String, quality: String = "high") = AppleStreamResolver.target(id, quality)

    @Test
    fun qualityPolicyFollowsRungAndBehavior() {
        val lossless = AppleStreamResolver.policyFor(
            app.fujitone.data.settings.AudioQuality.LOSSLESS,
            app.fujitone.data.settings.QualityPolicyMode.AUTO,
        )
        assertEquals("", lossless.mode)
        assertEquals(48_000, lossless.maxSampleRate)
        assertEquals(24, lossless.maxBitDepth)

        val hires = AppleStreamResolver.policyFor(
            app.fujitone.data.settings.AudioQuality.HIRES,
            app.fujitone.data.settings.QualityPolicyMode.STRICT,
        )
        assertEquals("strict", hires.mode)
        assertEquals(192_000, hires.maxSampleRate)
        assertEquals(24, hires.maxBitDepth)

        val high = AppleStreamResolver.policyFor(
            app.fujitone.data.settings.AudioQuality.HIGH,
            app.fujitone.data.settings.QualityPolicyMode.AUTO,
        )
        assertEquals(0, high.maxSampleRate)
        assertEquals(0, high.maxBitDepth)

        assertEquals(
            48_000,
            AppleStreamResolver.policyForQuality("lossless+headphones").maxSampleRate,
        )
        assertEquals(
            192_000,
            AppleStreamResolver.policyForQuality(
                "hires+ec3",
                app.fujitone.data.settings.QualityPolicyMode.STRICT,
            ).maxSampleRate,
        )
        assertEquals(
            "strict",
            AppleStreamResolver.policyForQuality(
                "hires",
                app.fujitone.data.settings.QualityPolicyMode.STRICT,
            ).mode,
        )
    }

    @Test
    fun qualityAsksForAtmosOnLosslessAndHiresToo() {
        val settings = app.fujitone.data.settings.AppSettings
        val savedMode = settings.atmosMode.value
        val savedForced = app.fujitone.data.DeviceCodecs.forced
        try {
            app.fujitone.data.DeviceCodecs.forced = true
            settings.atmosMode.value = app.fujitone.data.settings.AtmosMode.HEADPHONES
            assertEquals("lossless+headphones", AppleStreamResolver.quality())

            settings.audioQualityWifi.value = app.fujitone.data.settings.AudioQuality.HIRES
            settings.audioQualityCellular.value = app.fujitone.data.settings.AudioQuality.HIRES
            assertEquals("hires+headphones", AppleStreamResolver.quality())

            settings.atmosMode.value = app.fujitone.data.settings.AtmosMode.SPEAKERS
            assertEquals("hires+speakers", AppleStreamResolver.quality())

            settings.atmosMode.value = app.fujitone.data.settings.AtmosMode.OFF
            assertEquals("hires", AppleStreamResolver.quality())
        } finally {
            settings.atmosMode.value = savedMode
            settings.audioQualityWifi.value = app.fujitone.data.settings.AudioQuality.LOSSLESS
            settings.audioQualityCellular.value = app.fujitone.data.settings.AudioQuality.LOSSLESS
            app.fujitone.data.DeviceCodecs.forced = savedForced
        }
    }

    @Test
    fun pcmRenderHintFollowsAtmosModeAndRoute() {
        assertEquals("", AppleStreamResolver.pcmRenderFor(app.fujitone.data.settings.AtmosMode.OFF, app.fujitone.playback.AudioRouting.Kind.WIRED, false))
        assertEquals("binaural", AppleStreamResolver.pcmRenderFor(app.fujitone.data.settings.AtmosMode.HEADPHONES, app.fujitone.playback.AudioRouting.Kind.WIRED, false))
        assertEquals("downmix", AppleStreamResolver.pcmRenderFor(app.fujitone.data.settings.AtmosMode.SPEAKERS, app.fujitone.playback.AudioRouting.Kind.BLUETOOTH, false))
        assertEquals(
            "multichannel",
            AppleStreamResolver.pcmRenderFor(app.fujitone.data.settings.AtmosMode.DOLBY_ATMOS, app.fujitone.playback.AudioRouting.Kind.HDMI, true),
        )
        assertEquals(
            "binaural",
            AppleStreamResolver.pcmRenderFor(app.fujitone.data.settings.AtmosMode.DOLBY_ATMOS, app.fujitone.playback.AudioRouting.Kind.WIRED, false),
        )
        assertEquals(
            "downmix",
            AppleStreamResolver.pcmRenderFor(app.fujitone.data.settings.AtmosMode.DOLBY_ATMOS, app.fujitone.playback.AudioRouting.Kind.PHONE, false),
        )
        assertEquals(
            "binaural",
            AppleStreamResolver.policyForQuality("lossless+headphones").render,
        )
        assertEquals(
            "downmix",
            AppleStreamResolver.policyForQuality("hires+speakers").render,
        )
    }

    @Test
    fun recordPcmSourceCarriesRenderModeAndSoundCheckGain() {
        AppleStreamResolver.recordPcmSource(
            "track-pcm",
            app.fujitone.core.PcmInfo(
                handle = 1L,
                id = "track-pcm",
                codec = "ec3",
                container = "mp4",
                requestedQuality = "lossless+headphones",
                quality = "atmos-binaural",
                fallbackReason = "",
                sampleRate = 48_000,
                channels = 2,
                sourceBitDepth = 16,
                durationMs = 1000L,
                frames = 48_000L,
                sampleFormat = "f32le-interleaved",
                sourceBitRate = 256_000,
                soundCheckGainDb = -3.0,
                renderedAs = "binaural",
            ),
        )
        val declared = app.fujitone.data.NerdStats.declaredFormat("track-pcm")
        assertEquals("binaural", declared?.renderedAs)
        assertTrue(declared?.isDolbyAtmos == true)
        assertEquals("audio/eac3-joc", app.fujitone.data.NerdStats.displayMimeType("audio/raw", declared))
        assertEquals(-300, AppleStreamResolver.soundCheckGainMb("track-pcm"))
    }

    @Test
    fun targetIsCachedPerTrackAndQuality() {
        val first = target("111", "high")
        val second = target("111", "high")
        assertEquals(first.url, second.url)
        assertEquals("high", first.quality)
        assertEquals(1, calls.get())

        target("111", "lossless")
        assertEquals("a different quality is a different target", 2, calls.get())
        target("222", "high")
        assertEquals("a different track is a different target", 3, calls.get())
    }

    @Test
    fun expiredTargetIsResolvedAgainOnce() {
        target("111", "high")
        now += 19 * 60_000L
        target("111", "high")
        assertEquals("a fresh cache entry is reused", 1, calls.get())
        now += 3 * 60_000L
        target("111", "high")
        assertEquals("an expired entry is refreshed exactly once", 2, calls.get())
        target("111", "high")
        assertEquals("the refreshed entry is cached again", 2, calls.get())
    }

    @Test
    fun concurrentAsksShareOneResolve() = runBlocking {
        val held = CountDownLatch(1)
        gate = held
        val jobs = (1..8).map { async(Dispatchers.IO) { AppleStreamResolver.prepare("111", "high") } }
        Thread.sleep(150)
        held.countDown()
        val targets = jobs.awaitAll()
        assertEquals("single-flight: all callers share one core resolve", 1, calls.get())
        assertEquals(1, targets.map { it.url }.distinct().size)
    }

    @Test
    fun prepareRecordsSoundCheckGain() = runBlocking {
        AppleStreamResolver.prepare("111", "high")
        assertEquals(-200, AppleStreamResolver.soundCheckGainMb("111"))
        assertNull(AppleStreamResolver.soundCheckGainMb("999"))
        assertNull(AppleStreamResolver.soundCheckGainMb(null))
    }

    @Test
    fun soundCheckGainIsClampedAndSkippedWhenMissing() = runBlocking {
        AppleStreamResolver.resolveStream = { id, quality ->
            val gain = if (id == "loud") 200.0 else 0.0
            Result.success(StreamTarget(url = "http://127.0.0.1:9/$id", quality = quality, soundCheckGainDb = gain))
        }
        AppleStreamResolver.prepare("loud", "high")
        assertEquals(15_000, AppleStreamResolver.soundCheckGainMb("loud"))
        AppleStreamResolver.prepare("plain", "high")
        assertNull("zero gain (no metadata) records nothing", AppleStreamResolver.soundCheckGainMb("plain"))
    }

    @Test
    fun authFailureRefreshesOnceWithinCooldown() {
        target("111", "high")
        assertEquals(1, calls.get())
        AppleStreamResolver.resolveStream = { id, quality ->
            calls.incrementAndGet()
            freshCalls.incrementAndGet()
            Result.success(
                StreamTarget(
                    url = "http://127.0.0.1:9/fresh/$id/$quality",
                    quality = quality,
                    soundCheckGainDb = 1.5,
                ),
            )
        }

        AppleStreamResolver.refreshAfterAuthFailure("111", "high")
        waitFor { freshCalls.get() == 1 }
        val after = target("111", "high")
        assertTrue("the refreshed target replaces the cached one", after.url.contains("/fresh/"))

        // Repeated 401/403 for the same track inside the cooldown must not
        // start another resolve.
        AppleStreamResolver.refreshAfterAuthFailure("111", "high")
        AppleStreamResolver.refreshAfterAuthFailure("111", "high")
        Thread.sleep(150)
        assertEquals("only one refresh per cooldown window", 1, freshCalls.get())
        assertEquals(2, calls.get())

        // After the cooldown another failure may refresh again.
        now += 31_000L
        AppleStreamResolver.refreshAfterAuthFailure("111", "high")
        waitFor { freshCalls.get() == 2 }
        assertEquals(2, freshCalls.get())
    }

    @Test
    fun failedResolveIsNotCached() {
        AppleStreamResolver.resolveStream = { _, _ -> Result.failure(IllegalStateException("core said no")) }
        var threw = false
        try {
            target("111", "high")
        } catch (e: java.io.IOException) {
            threw = true
            assertTrue(e.message?.contains("core said no") == true)
        }
        assertTrue("a failed resolve surfaces as IOException for the retry policy", threw)

        AppleStreamResolver.resolveStream = { id, quality ->
            Result.success(StreamTarget(url = "http://127.0.0.1:9/ok/$id/$quality", quality = quality))
        }
        val ok = target("111", "high")
        assertTrue(ok.url.contains("/ok/"))
    }

    private fun waitFor(timeoutMs: Long = 5_000L, condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (!condition() && System.currentTimeMillis() < deadline) Thread.sleep(10)
        assertTrue("condition not met within ${timeoutMs}ms", condition())
    }
}
