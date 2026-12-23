package app.fujitone.playback

import app.fujitone.core.CoreError
import app.fujitone.core.CoreException
import app.fujitone.core.PcmInfo
import app.fujitone.data.AppleQualityPolicy
import androidx.media3.common.C
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.InterruptedIOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

class PcmPlaybackTest {

    private companion object {
        const val RATE = 48_000
        const val CHANNELS = 2
        const val FRAMES = 12L

        fun encodeFrames(start: Long, count: Int, channels: Int = CHANNELS): ByteArray {
            val out = ByteBuffer.allocate(count * channels * 4).order(ByteOrder.LITTLE_ENDIAN)
            for (i in 0 until count) {
                for (c in 0 until channels) {
                    if (c == 0) out.putInt((start + i).toInt()) else out.putInt(0)
                }
            }
            return out.array()
        }
    }

    private class FakePcmEngine(
        private val totalFrames: Long = FRAMES,
        private val sampleRate: Int = RATE,
        private val channels: Int = CHANNELS,
        private val reportedFrames: Long = totalFrames,
        private val durationMs: Long = 0L,
        private val soundCheckGainDb: Double = 0.0,
        private val renderedAs: String = "",
    ) : PcmEngine {
        private val lock = Object()
        private var position = 0L
        private var inFlight = false

        var opens = 0
        var closes = 0
        val seeks = mutableListOf<Long>()
        val readRequests = mutableListOf<Int>()

        var failOpen: Throwable? = null
        var failRead: Throwable? = null

        var blockRead = false
        val readStarted = CountDownLatch(1)
        val unblockRead = CountDownLatch(1)

        override fun open(trackId: String, quality: String, policyJson: String): PcmInfo {
            synchronized(lock) { opens++ }
            failOpen?.let { throw it }
            return PcmInfo(
                handle = 77L,
                id = trackId,
                codec = "alac",
                container = "flac",
                requestedQuality = quality,
                quality = quality,
                fallbackReason = "",
                sampleRate = sampleRate,
                channels = channels,
                sourceBitDepth = 24,
                durationMs = durationMs,
                frames = reportedFrames,
                sampleFormat = "f32le-interleaved",
                soundCheckGainDb = soundCheckGainDb,
                renderedAs = renderedAs,
            )
        }

        override fun read(handle: Long, maxFrames: Int): ByteArray {
            val shouldBlock: Boolean
            synchronized(lock) {
                shouldBlock = blockRead
                if (shouldBlock) {
                    blockRead = false
                    inFlight = true
                }
            }
            if (shouldBlock) {
                readStarted.countDown()
                unblockRead.await(5, TimeUnit.SECONDS)
                synchronized(lock) {
                    inFlight = false
                    lock.notifyAll()
                }
                throw PcmPlaybackException("interrupted", "Playback was interrupted.")
            }
            synchronized(lock) {
                failRead?.let { throw it }
                readRequests += maxFrames
                val start = position
                val count = minOf(maxFrames.toLong(), totalFrames - start).coerceAtLeast(0L).toInt()
                if (count <= 0) return ByteArray(0)
                position += count
                return encodeFrames(start, count, channels)
            }
        }

        override fun seek(handle: Long, positionMs: Long) {
            synchronized(lock) {
                if (inFlight) {
                    unblockRead.countDown()
                    val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
                    while (inFlight && System.nanoTime() < deadline) {
                        lock.wait(100)
                    }
                }
                seeks += positionMs
                position = at(handle, positionMs)
            }
        }

        private fun at(@Suppress("UNUSED_PARAMETER") handle: Long, positionMs: Long): Long =
            positionMs * sampleRate / 1000L

        override fun close(handle: Long) {
            synchronized(lock) { closes++ }
        }

        fun positionNow(): Long = synchronized(lock) { position }
    }

    private fun info(
        sampleRate: Int = RATE,
        channels: Int = CHANNELS,
        frames: Long = FRAMES,
        durationMs: Long = 0L,
        channelMask: Int = 0,
        renderedAs: String = "",
    ) = PcmInfo(
        handle = 1L,
        id = "1",
        codec = "alac",
        container = "flac",
        requestedQuality = "high",
        quality = "high",
        fallbackReason = "",
        sampleRate = sampleRate,
        channels = channels,
        sourceBitDepth = 24,
        durationMs = durationMs,
        frames = frames,
        sampleFormat = "f32le-interleaved",
        renderedAs = renderedAs,
        channelMask = channelMask,
    )

    private fun session(engine: FakePcmEngine) =
        PcmSession(engine, trackId = "1", quality = "high", policyJson = "{}")

    private fun readAll(source: PcmWavDataSource, chunk: Int = 64): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        val buffer = ByteArray(chunk)
        while (true) {
            val n = source.read(buffer, 0, buffer.size)
            if (n == C.RESULT_END_OF_INPUT) break
            out.write(buffer, 0, n)
        }
        return out.toByteArray()
    }

    private fun frameIndexAt(bytes: ByteArray, offset: Int): Int =
        ByteBuffer.wrap(bytes, offset, 4).order(ByteOrder.LITTLE_ENDIAN).int

    @Test
    fun layoutBuildsCanonicalFloatWavHeader() {
        val layout = PcmWavLayout(info(frames = 1000))
        assertEquals(44, layout.headerSize)
        assertEquals(8, layout.bytesPerFrame)
        assertEquals(1000L, layout.frameCount)
        assertEquals(8000L, layout.dataBytes)
        assertEquals(8044L, layout.totalBytes)

        val h = layout.header
        assertEquals("RIFF", String(h, 0, 4, Charsets.US_ASCII))
        assertEquals(8036, littleInt(h, 4))
        assertEquals("WAVE", String(h, 8, 4, Charsets.US_ASCII))
        assertEquals("fmt ", String(h, 12, 4, Charsets.US_ASCII))
        assertEquals(16, littleInt(h, 16))
        assertEquals(3, littleShort(h, 20))
        assertEquals(2, littleShort(h, 22))
        assertEquals(48_000, littleInt(h, 24))
        assertEquals(48_000 * 8, littleInt(h, 28))
        assertEquals(8, littleShort(h, 32))
        assertEquals(32, littleShort(h, 34))
        assertEquals("data", String(h, 36, 4, Charsets.US_ASCII))
        assertEquals(8000, littleInt(h, 40))
    }

    @Test
    fun layoutBuildsExtensibleHeaderForMultichannel() {
        val layout = PcmWavLayout(info(channels = 6, frames = 1000))
        assertTrue(layout.extensible)
        assertEquals(68, layout.headerSize)
        assertEquals(0x60f, layout.channelMask)
        assertEquals(24, layout.bytesPerFrame)
        assertEquals(1000L * 24, layout.dataBytes)
        assertEquals(68L + 24_000L, layout.totalBytes)

        val h = layout.header
        assertEquals("RIFF", String(h, 0, 4, Charsets.US_ASCII))
        assertEquals(layout.totalBytes.toInt() - 8, littleInt(h, 4))
        assertEquals("fmt ", String(h, 12, 4, Charsets.US_ASCII))
        assertEquals(40, littleInt(h, 16))
        assertEquals(0xFFFE, littleShort(h, 20))
        assertEquals(6, littleShort(h, 22))
        assertEquals(48_000, littleInt(h, 24))
        assertEquals(48_000 * 24, littleInt(h, 28))
        assertEquals(24, littleShort(h, 32))
        assertEquals(32, littleShort(h, 34))
        assertEquals(22, littleShort(h, 36))
        assertEquals(32, littleShort(h, 38))
        assertEquals(0x60f, littleInt(h, 40))
        assertEquals(3, littleInt(h, 44))
        assertEquals("data", String(h, 60, 4, Charsets.US_ASCII))
        assertEquals(24_000, littleInt(h, 64))
    }

    @Test
    fun layoutUsesValidEngineChannelMaskAndFallsBackOtherwise() {
        val fromEngine = PcmWavLayout(info(channels = 8, channelMask = 0x63f))
        assertEquals(0x63f, fromEngine.channelMask)
        val wrongCount = PcmWavLayout(info(channels = 6, channelMask = 0x3))
        assertEquals(0x60f, wrongCount.channelMask)
        val stereo = PcmWavLayout(info(channels = 2, channelMask = 0x60f))
        assertTrue(!stereo.extensible)
        assertEquals(0x3, stereo.channelMask)
        assertEquals(44, stereo.headerSize)
    }

    @Test
    fun dataSourceServesExtensibleHeaderAndMultichannelFrames() {
        val engine = FakePcmEngine(totalFrames = 10, channels = 6)
        val s = session(engine)
        val source = PcmWavDataSource(s, uri = null, trackId = "1")
        val length = source.openAt(0L, C.LENGTH_UNSET.toLong())
        assertEquals(68L + 10 * 24L, length)
        val header = ByteArray(68)
        var read = 0
        while (read < header.size) {
            val n = source.read(header, read, header.size - read)
            assertTrue(n > 0)
            read += n
        }
        assertEquals("data", String(header, 60, 4, Charsets.US_ASCII))
        val payload = readAll(source, chunk = 13)
        assertEquals(10 * 24, payload.size)
        source.close()
        s.close()
    }

    @Test
    fun layoutUsesRf64WhenDataExceedsFourGigabytes() {
        // 2 channels, 192 kHz, ~50 minutes of float32 is > 4 GiB.
        val frames = 60L * 60L * 192_000L
        val layout = PcmWavLayout(info(sampleRate = 192_000, frames = frames))
        assertEquals(80, layout.headerSize)
        assertEquals(80 + frames * 8, layout.totalBytes)
        assertTrue(layout.dataBytes > 0xFFFFFFFFL)

        val h = layout.header
        assertEquals("RF64", String(h, 0, 4, Charsets.US_ASCII))
        assertEquals(-1, littleInt(h, 4))
        assertEquals("WAVE", String(h, 8, 4, Charsets.US_ASCII))
        assertEquals("ds64", String(h, 12, 4, Charsets.US_ASCII))
        assertEquals(28, littleInt(h, 16))
        assertEquals(layout.totalBytes - 8, littleLong(h, 20))
        assertEquals(layout.dataBytes, littleLong(h, 28))
        assertEquals(frames, littleLong(h, 36))
        assertEquals(0, littleInt(h, 44))
        assertEquals("fmt ", String(h, 48, 4, Charsets.US_ASCII))
        assertEquals("data", String(h, 72, 4, Charsets.US_ASCII))
        assertEquals(-1, littleInt(h, 76))
    }

    @Test
    fun layoutFallsBackToDurationWhenFramesAreUnknown() {
        val layout = PcmWavLayout(info(frames = -1, durationMs = 2_000))
        assertEquals(RATE * 2L, layout.frameCount)
        assertEquals(RATE * 2L * 8, layout.dataBytes)
        assertEquals(layout.headerSize + layout.dataBytes, layout.totalBytes)
    }

    @Test
    fun layoutUnknownLengthStreamsToEof() {
        val layout = PcmWavLayout(info(frames = -1, durationMs = 0))
        assertEquals(-1L, layout.frameCount)
        assertEquals(-1L, layout.dataBytes)
        assertEquals(-1L, layout.totalBytes)
        assertEquals(-1, littleInt(layout.header, 4))
        assertEquals(-1, littleInt(layout.header, 40))
    }

    @Test
    fun eligibilityCoversFiniteAppleTracksOnly() {
        val policy = AppleQualityPolicy(maxSampleRate = 48_000, maxBitDepth = 24)
        fun ask(
            scheme: String? = "bitchord",
            host: String? = "watch",
            v: String? = "1440857781",
            m: String? = null,
            direct: String? = null,
            aq: String? = null,
            defaultQuality: String = "high",
        ) = PcmEligibility.askFor(
            scheme = scheme,
            host = host,
            trackId = v,
            m = m,
            directYoutube = direct,
            aq = aq,
            defaultQuality = defaultQuality,
            policyForQuality = { policy },
        )

        val eligible = ask(aq = "lossless+headphones")
        assertNotNull(eligible)
        assertEquals("1440857781", eligible!!.trackId)
        assertEquals("lossless+headphones", eligible.quality)
        assertEquals(policy, eligible.policy)

        assertEquals("high", ask()!!.quality)
        assertNull("music videos stay on the existing path", ask(m = "1"))
        assertNull("direct YouTube stays on the existing path", ask(direct = "1"))
        assertNull("live radio has no finite PCM stream", ask(v = "ra.12345"))
        assertNull("aq=live is radio", ask(aq = "live"))
        assertNull("empty id", ask(v = "  "))
        assertNull("local files are not Apple catalog tracks", ask(scheme = "file", host = null))
        assertNull("other hosts are not Apple tracks", ask(host = "source"))
    }

    @Test
    fun policyForQualityUsesTheTierInTheUri() {
        assertEquals(48_000, AppleStreamResolver.policyForQuality("lossless").maxSampleRate)
        assertEquals(48_000, AppleStreamResolver.policyForQuality("lossless+headphones").maxSampleRate)
        assertEquals(192_000, AppleStreamResolver.policyForQuality("hires").maxSampleRate)
        assertEquals(0, AppleStreamResolver.policyForQuality("high+headphones").maxSampleRate)
        assertEquals(0, AppleStreamResolver.policyForQuality("atmos-binaural").maxSampleRate)
    }

    @Test
    fun sessionOpensOnceAndSeeksToExactFrame() {
        val engine = FakePcmEngine(totalFrames = 10_000, reportedFrames = 10_000)
        val s = session(engine)
        val first = s.ensureOpened()
        val second = s.ensureOpened()
        assertEquals(77L, first.handle)
        assertEquals(1, engine.opens)
        assertEquals(77L, second.handle)
        assertEquals(emptyList<Long>(), engine.seeks)

        val chunk = s.readFrames(100)
        assertEquals(100 * 8, chunk.size)
        assertEquals(0, frameIndexAt(chunk, 0))
        assertEquals(99, frameIndexAt(chunk, 99 * 8))
        assertEquals(emptyList<Long>(), engine.seeks)

        // 1005 frames at 48 kHz is 20.9375 ms: Go seeks to 20 ms (960 frames)
        // and the leading 45 frames are consumed to land on exactly 1005.
        s.positionAtFrame(1005)
        assertEquals(listOf(20L), engine.seeks)
        assertEquals(1005L, engine.positionNow())
        val after = s.readFrames(3)
        assertEquals(1005, frameIndexAt(after, 0))
        assertEquals(1007, frameIndexAt(after, 2 * 8))

        // A reopen at the same frame still seeks, cancelling any stale read.
        s.positionAtFrame(1005)
        assertEquals(listOf(20L, 20L), engine.seeks)
        s.close()
        assertEquals(1, engine.closes)
    }

    @Test
    fun positionAtFrameHandlesMonoAndFractionalMillisecondSeeks() {
        val engine = FakePcmEngine(totalFrames = 2000, sampleRate = 44_100, channels = 1)
        val s = session(engine)
        s.positionAtFrame(500)
        assertEquals(listOf(11L), engine.seeks)
        assertEquals(500L, engine.positionNow())
        val bytes = s.readFrames(2)
        assertEquals(500, frameIndexAt(bytes, 0))
        assertEquals(501, frameIndexAt(bytes, 4))
        s.close()
    }

    @Test
    fun staleReadAfterSeekIsInterruptedAndDoesNotEatFrames() {
        val engine = FakePcmEngine(totalFrames = 10_000, reportedFrames = 10_000)
        val s = session(engine)
        s.ensureOpened()
        engine.blockRead = true

        val failure = AtomicReference<Throwable?>()
        val reader = Thread {
            try {
                s.readFrames(10)
            } catch (e: Throwable) {
                failure.set(e)
            }
        }
        reader.start()
        assertTrue(engine.readStarted.await(5, TimeUnit.SECONDS))

        s.positionAtFrame(100)
        reader.join(5_000)
        assertTrue(reader.isAlive.not())
        assertTrue(
            "abandoned read must look like a cancellation, got ${failure.get()}",
            failure.get() is InterruptedIOException,
        )
        assertEquals(listOf(2L), engine.seeks)
        val bytes = s.readFrames(2)
        assertEquals(100, frameIndexAt(bytes, 0))
        assertEquals(101, frameIndexAt(bytes, 8))
        s.close()
    }

    @Test
    fun engineErrorsBecomePcmPlaybackExceptions() {
        val engine = FakePcmEngine()
        engine.failOpen = CoreException(CoreError("quality", "This song is not available in the requested quality."))
        val s = session(engine)
        try {
            s.ensureOpened()
            throw AssertionError("expected a failure")
        } catch (e: PcmPlaybackException) {
            assertEquals("quality", e.pcmCode)
            assertEquals("This song is not available in the requested quality.", e.message)
        }
        // A failed open is not cached: a later attempt asks the engine again.
        engine.failOpen = null
        assertEquals(77L, s.ensureOpened().handle)
        assertEquals(2, engine.opens)

        engine.failRead = CoreException(CoreError("network", "Check your connection and try again."))
        try {
            s.readFrames(4)
            throw AssertionError("expected a failure")
        } catch (e: PcmPlaybackException) {
            assertEquals("network", e.pcmCode)
        }
        s.close()
    }

    @Test
    fun dataSourceServesHeaderThenExactFrames() {
        val engine = FakePcmEngine()
        val s = session(engine)
        val source = PcmWavDataSource(s, uri = null, trackId = "1")
        val length = source.openAt(0L, C.LENGTH_UNSET.toLong())
        assertEquals(44L + FRAMES * 8, length)

        val header = ByteArray(44)
        var read = 0
        while (read < header.size) {
            val n = source.read(header, read, header.size - read)
            assertTrue(n > 0)
            read += n
        }
        assertArrayEquals(PcmWavLayout(info()).header, header)

        val payload = readAll(source, chunk = 10)
        assertArrayEquals(encodeFrames(0, FRAMES.toInt()), payload)
        assertEquals(C.RESULT_END_OF_INPUT, source.read(ByteArray(8), 0, 8))
        source.close()
        s.close()
    }

    @Test
    fun dataSourceSeekMapsBytePositionToExactFrameAndSkipsIntraFrameBytes() {
        val engine = FakePcmEngine(totalFrames = 1000, reportedFrames = 1000)
        val s = session(engine)
        val source = PcmWavDataSource(s, uri = null, trackId = "1")
        val frame = 500
        val intra = 3
        val position = 44L + frame * 8L + intra
        val length = source.openAt(position, C.LENGTH_UNSET.toLong())
        assertEquals(44L + 1000 * 8L - position, length)
        assertEquals(listOf(500L * 1000 / RATE), engine.seeks)

        val payload = readAll(source, chunk = 17)
        assertArrayEquals(encodeFrames(frame.toLong(), 500).copyOfRange(intra, 500 * 8), payload)
        source.close()

        // Reopening at zero serves the header again.
        val reopened = source.openAt(0L, C.LENGTH_UNSET.toLong())
        assertEquals(44L + 1000 * 8L, reopened)
        val head = ByteArray(4)
        assertEquals(4, source.read(head, 0, 4))
        assertEquals("RIFF", String(head, Charsets.US_ASCII))
        source.close()
        s.close()
    }

    @Test
    fun dataSourceHonoursRequestedByteRange() {
        val engine = FakePcmEngine()
        val s = session(engine)
        val source = PcmWavDataSource(s, uri = null, trackId = "1")
        val start = 44L + 2 * 8L
        val length = source.openAt(start, 16L)
        assertEquals(16L, length)
        val bytes = readAll(source, chunk = 5)
        assertArrayEquals(encodeFrames(2, 2), bytes)
        source.close()
        s.close()
    }

    @Test
    fun dataSourceStreamsUnknownLengthToEof() {
        val engine = FakePcmEngine(reportedFrames = -1, durationMs = 0)
        val s = session(engine)
        val source = PcmWavDataSource(s, uri = null, trackId = "1")
        assertEquals(-1L, source.openAt(0L, C.LENGTH_UNSET.toLong()))
        val bytes = readAll(source)
        assertEquals((44 + FRAMES * 8).toInt(), bytes.size)
        assertArrayEquals(encodeFrames(0, FRAMES.toInt()), bytes.copyOfRange(44, bytes.size))
        assertEquals(-1, littleInt(bytes, 40))
        source.close()
        s.close()
    }

    @Test
    fun openingPcmDataSourceFeedsSoundCheckGainAndRenderFacts() {
        AppleStreamResolver.resetForTest()
        try {
            val engine = FakePcmEngine(
                soundCheckGainDb = -2.5,
                renderedAs = "binaural",
            )
            val s = session(engine)
            val source = PcmWavDataSource(s, uri = null, trackId = "pcm-check")
            source.openAt(0L, C.LENGTH_UNSET.toLong())
            val declared = app.fujitone.data.NerdStats.declaredFormat("pcm-check")
            assertEquals("binaural", declared?.renderedAs)
            assertEquals(-250, AppleStreamResolver.soundCheckGainMb("pcm-check"))
            assertEquals(
                -250,
                AppleStreamResolver.soundCheckGainMb("pcm-check"),
            )
            source.close()
            s.close()
        } finally {
            AppleStreamResolver.resetForTest()
        }
    }

    @Test
    fun interruptedReadBecomesInterruptedIoException() {
        val engine = FakePcmEngine()
        val s = session(engine)
        engine.blockRead = true
        val failure = AtomicReference<Throwable?>()
        val reader = Thread {
            try {
                s.readFrames(4)
            } catch (e: Throwable) {
                failure.set(e)
            }
        }
        reader.start()
        assertTrue(engine.readStarted.await(5, TimeUnit.SECONDS))
        reader.interrupt()
        reader.join(5_000)
        assertTrue(reader.isAlive.not())
        assertTrue("expected InterruptedIOException, got ${failure.get()}", failure.get() is InterruptedIOException)
        engine.unblockRead.countDown()
        s.close()
    }

    @Test
    fun closedSessionRefusesFurtherWork() {
        val engine = FakePcmEngine()
        val s = session(engine)
        s.ensureOpened()
        s.close()
        try {
            s.readFrames(1)
            throw AssertionError("expected a failure")
        } catch (e: PcmPlaybackException) {
            assertEquals("closed", e.pcmCode)
        }
        s.close()
        assertEquals(1, engine.closes)
    }

    private fun littleInt(bytes: ByteArray, offset: Int): Int =
        ByteBuffer.wrap(bytes, offset, 4).order(ByteOrder.LITTLE_ENDIAN).int

    private fun littleLong(bytes: ByteArray, offset: Int): Long =
        ByteBuffer.wrap(bytes, offset, 8).order(ByteOrder.LITTLE_ENDIAN).long

    private fun littleShort(bytes: ByteArray, offset: Int): Int =
        ByteBuffer.wrap(bytes, offset, 2).order(ByteOrder.LITTLE_ENDIAN).short.toInt() and 0xFFFF
}
