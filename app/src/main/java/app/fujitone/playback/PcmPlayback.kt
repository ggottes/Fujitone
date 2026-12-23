package app.fujitone.playback

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSourceException
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.TransferListener
import androidx.media3.exoplayer.drm.DrmSessionManagerProvider
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.exoplayer.source.WrappingMediaSource
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy
import androidx.media3.extractor.wav.WavExtractor
import app.fujitone.core.CoreException
import app.fujitone.core.FujitoneCore
import app.fujitone.core.PcmInfo
import app.fujitone.data.AppleQualityPolicy
import app.fujitone.data.NerdStats
import app.fujitone.data.TrackLog
import java.io.IOException
import java.io.InterruptedIOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.Callable
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.ExecutionException
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.RejectedExecutionException

/**
 * A failure that came out of the Go PCM engine. Kept as an IOException so
 * Media3's loader treats it like any other source failure, with [pcmCode]
 * preserving the core's error code (`quality`, `network`, `session_expired`,
 * `closed`, `interrupted`, ...) for the retry policy.
 */
internal class PcmPlaybackException(
    val pcmCode: String,
    message: String,
    cause: Throwable? = null,
) : IOException(message, cause)

internal fun asPcmException(error: Throwable): IOException = when (error) {
    is PcmPlaybackException -> error
    is InterruptedIOException -> error
    is CoreException -> PcmPlaybackException(
        error.coreError.code,
        error.coreError.message.ifBlank { "Playback failed." },
        error,
    )
    is IOException -> error
    else -> PcmPlaybackException("playback", error.message ?: "Playback failed.", error)
}

/** The blocking Go core calls behind one PCM playback session. Replaceable in tests. */
internal interface PcmEngine {
    fun open(trackId: String, quality: String, policyJson: String): PcmInfo
    fun read(handle: Long, maxFrames: Int): ByteArray
    fun seek(handle: Long, positionMs: Long)
    fun close(handle: Long)
}

internal class CorePcmEngine(private val core: FujitoneCore) : PcmEngine {
    override fun open(trackId: String, quality: String, policyJson: String): PcmInfo =
        try {
            core.pcmOpenBlockingPolicy("", trackId, quality, policyJson)
        } catch (e: Throwable) {
            throw asPcmException(e)
        }

    override fun read(handle: Long, maxFrames: Int): ByteArray =
        try {
            core.pcmRead(handle, maxFrames)
        } catch (e: Throwable) {
            throw asPcmException(e)
        }

    override fun seek(handle: Long, positionMs: Long) {
        try {
            core.pcmSeekBlocking(handle, positionMs)
        } catch (e: Throwable) {
            throw asPcmException(e)
        }
    }

    override fun close(handle: Long) {
        runCatching { core.pcmClose(handle) }
    }
}

/** Which `bitchord://watch` rows are finite Apple catalog tracks the PCM engine can play. */
internal data class PcmAsk(
    val trackId: String,
    val quality: String,
    val policy: AppleQualityPolicy,
)

internal object PcmEligibility {

    fun askFor(uri: Uri): PcmAsk? = askFor(
        scheme = uri.scheme,
        host = uri.host,
        trackId = uri.getQueryParameter("v"),
        m = uri.getQueryParameter("m"),
        directYoutube = uri.getQueryParameter(DIRECT_YOUTUBE_PARAMETER),
        aq = uri.getQueryParameter(APPLE_QUALITY_PARAM),
        defaultQuality = AppleStreamResolver.quality(),
        policyForQuality = AppleStreamResolver::policyForQuality,
    )

    internal fun askFor(
        scheme: String?,
        host: String?,
        trackId: String?,
        m: String?,
        directYoutube: String?,
        aq: String?,
        defaultQuality: String,
        policyForQuality: (String) -> AppleQualityPolicy,
    ): PcmAsk? {
        if (scheme != "bitchord" || host != "watch") return null
        val id = trackId?.trim().orEmpty()
        if (id.isEmpty()) return null
        if (m == "1") return null
        if (directYoutube == "1") return null
        if (id.startsWith("ra.")) return null
        val requested = aq?.trim().orEmpty()
        if (requested.equals("live", ignoreCase = true)) return null
        val quality = requested.ifEmpty { defaultQuality }
        return PcmAsk(trackId = id, quality = quality, policy = policyForQuality(quality))
    }
}

/**
 * The virtual float WAV layout around one PCM decode: a canonical 44-byte
 * IEEE-float WAV header, or an 80-byte RF64 header when the decoded data
 * exceeds the 32-bit RIFF size (long Hi-Res tracks). This is the byte
 * translation layer Media3's WAV extractor and seek map see.
 */
internal class PcmWavLayout(val info: PcmInfo) {

    val channels: Int = info.channels.coerceAtLeast(1)
    val sampleRate: Int = info.sampleRate.coerceAtLeast(1)
    val bytesPerFrame: Int = channels * 4
    val blockAlign: Int = bytesPerFrame

    /** More than two channels need WAVEFORMATEXTENSIBLE to carry speaker positions. */
    val extensible: Boolean = channels > 2

    /** WAVEFORMATEXTENSIBLE speaker mask (WAV bit order) for [channels]. */
    val channelMask: Int = if (!extensible) {
        if (channels == 1) MASK_MONO else MASK_STEREO
    } else {
        val reported = info.channelMask
        if (reported != 0 && (reported ushr 18) == 0 && Integer.bitCount(reported) == channels) {
            reported
        } else {
            defaultChannelMask(channels)
        }
    }

    /**
     * The advertised frame count. FLAC without STREAMINFO total samples
     * reports -1, so fall back to duration; if both are absent the data size
     * is unknown and the DataSource streams to PCM EOF.
     */
    val frameCount: Long = when {
        info.frames > 0 -> info.frames
        info.durationMs > 0 -> info.durationMs * sampleRate / 1000L
        else -> -1L
    }

    val dataBytes: Long = when {
        frameCount > 0 -> {
            if (frameCount > Long.MAX_VALUE / bytesPerFrame) Long.MAX_VALUE
            else frameCount * bytesPerFrame
        }
        else -> -1L
    }

    val rf64: Boolean = dataBytes > (MAX_RIFF_DATA_BYTES - if (extensible) EXTENSIBLE_EXTRA_BYTES else 0)

    val headerSize: Int = (if (rf64) RF64_HEADER_BYTES else RIFF_HEADER_BYTES) +
        if (extensible) EXTENSIBLE_EXTRA_BYTES else 0

    val header: ByteArray = buildHeader()

    /** Total virtual file length, or -1 when the decoded length is unknown. */
    val totalBytes: Long = when {
        dataBytes >= 0 && dataBytes <= Long.MAX_VALUE - headerSize -> headerSize + dataBytes
        else -> C.LENGTH_UNSET.toLong()
    }

    private fun buildHeader(): ByteArray {
        val size = headerSize
        val bytes = ByteArray(size)
        val buffer = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        if (rf64) {
            buffer.put(ascii("RF64"))
            buffer.putInt(0xFFFFFFFF.toInt())
            buffer.put(ascii("WAVE"))
            buffer.put(ascii("ds64"))
            buffer.putInt(28)
            buffer.putLong(size + dataBytes - 8)
            buffer.putLong(dataBytes)
            buffer.putLong(frameCount)
            buffer.putInt(0)
        } else {
            buffer.put(ascii("RIFF"))
            val riffSize = if (dataBytes >= 0) headerSize.toLong() - 8L + dataBytes else 0xFFFFFFFFL
            buffer.putInt(riffSize.toInt())
            buffer.put(ascii("WAVE"))
        }
        buffer.put(ascii("fmt "))
        buffer.putInt(if (extensible) 40 else 16)
        buffer.putShort(if (extensible) 0xFFFE.toShort() else 3) // WAVE_FORMAT_EXTENSIBLE / IEEE_FLOAT
        buffer.putShort(channels.toShort())
        buffer.putInt(sampleRate)
        val byteRate = sampleRate.toLong() * bytesPerFrame
        buffer.putInt(byteRate.toInt())
        buffer.putShort(blockAlign.toShort())
        buffer.putShort(32)
        if (extensible) {
            buffer.putShort(22) // cbSize
            buffer.putShort(32) // wValidBitsPerSample == wBitsPerSample, required by Media3
            buffer.putInt(channelMask)
            buffer.put(FLOAT_SUBFORMAT_GUID)
        }
        buffer.put(ascii("data"))
        if (rf64) {
            buffer.putInt(0xFFFFFFFF.toInt())
        } else {
            buffer.putInt((if (dataBytes >= 0) dataBytes else 0xFFFFFFFFL).toInt())
        }
        return bytes
    }

    private fun ascii(text: String): ByteArray = text.toByteArray(Charsets.US_ASCII)

    companion object {
        const val RIFF_HEADER_BYTES = 44
        const val RF64_HEADER_BYTES = 80

        /** Extra fmt bytes a WAVEFORMATEXTENSIBLE header carries over canonical WAV. */
        const val EXTENSIBLE_EXTRA_BYTES = 24

        const val MASK_MONO = 0x4
        const val MASK_STEREO = 0x3

        /** KSDATAFORMAT_SUBTYPE_IEEE_FLOAT in GUID on-disk byte order. */
        private val FLOAT_SUBFORMAT_GUID = byteArrayOf(
            0x03, 0x00, 0x00, 0x00,
            0x00, 0x00, 0x10, 0x00,
            -0x80, 0x00, 0x00, -0x56, 0x00, 0x38, -0x65, 0x71,
        )

        /** Largest data chunk that still fits a RIFF header's 32-bit RIFF size. */
        const val MAX_RIFF_DATA_BYTES = 0xFFFFFFFFL - 36L

        /** Standard WAV speaker layouts matching the Go PCM engine's defaults. */
        fun defaultChannelMask(channels: Int): Int = when (channels) {
            1 -> 0x4
            2 -> 0x3
            3 -> 0x7
            4 -> 0x33
            5 -> 0x37
            6 -> 0x60f
            7 -> 0x70f
            8 -> 0x63f
            else -> 0
        }
    }
}

/**
 * One Go PCM handle shared by every DataSource open of a single MediaSource.
 *
 * Blocking Go calls run on one dedicated executor so Media3's loader thread
 * can be interrupted on cancellation; [positionAtFrame] calls Go's seek
 * directly on the loader thread because Go's seek cancels an in-flight read
 * and waiting behind that read on the executor would deadlock. A generation
 * counter makes results from an abandoned read disappear.
 */
internal class PcmSession(
    private val engine: PcmEngine,
    val trackId: String,
    val quality: String,
    val policyJson: String,
) {
    private val lock = Any()
    private val executor: ExecutorService = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "fujitone-pcm-$trackId").apply { isDaemon = true }
    }

    private var opening: Future<PcmInfo>? = null
    private var info: PcmInfo? = null
    private var handle: Long = 0L
    private var decoderFrame: Long = 0L
    private var generation: Long = 0L
    private var opens: Int = 0
    private var closed: Boolean = false

    fun ensureOpened(): PcmInfo {
        val future: Future<PcmInfo>
        synchronized(lock) {
            info?.let { return it }
            if (closed) throw closedError()
            future = opening ?: executor.submit(Callable {
                val opened = try {
                    engine.open(trackId, quality, policyJson)
                } catch (e: Throwable) {
                    throw asPcmException(e)
                }
                synchronized(lock) {
                    if (closed) {
                        runCatching { engine.close(opened.handle) }
                        throw closedError()
                    }
                    info = opened
                    handle = opened.handle
                    decoderFrame = 0L
                    val mode = NerdStats.renderedLabel(opened.renderedAs) ?: "Stereo"
                    TrackLog.i(
                        "DECODE",
                        "PCM $trackId <- ${NerdStats.sourceMimeType(opened.codec) ?: opened.codec} " +
                            "${opened.quality.ifBlank { opened.requestedQuality }} " +
                            "renderedAs=$mode ${opened.sampleRate}Hz ${opened.channels}ch " +
                            "mask=0x${Integer.toHexString(opened.channelMask)}",
                        about = trackId,
                    )
                    opened
                }
            }).also { opening = it }
        }
        return try {
            val opened = future.get()
            synchronized(lock) { if (opening === future) opening = null }
            opened
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
            throw InterruptedIOException("Interrupted while opening the PCM stream")
        } catch (e: ExecutionException) {
            synchronized(lock) { if (opening === future) opening = null }
            throw asPcmException(e.cause ?: e)
        }
    }

    /**
     * Positions the decoder at [targetFrame] (exact, including the frames Go's
     * millisecond seek truncates) for a new DataSource open. Reopens always
     * seek so an abandoned in-flight read is cancelled and the decoder is
     * resynced, even when the byte position did not move.
     */
    fun positionAtFrame(targetFrame: Long) {
        val opened = ensureOpened()
        val rate = opened.sampleRate.coerceAtLeast(1).toLong()
        val bpf = opened.channels.coerceAtLeast(1) * 4
        val safeTarget = targetFrame.coerceAtLeast(0L)
        val h: Long
        val gen: Long
        var seekNeeded: Boolean
        synchronized(lock) {
            if (closed) throw closedError()
            h = handle
            val first = opens == 0
            opens++
            seekNeeded = !first || decoderFrame != safeTarget
            if (seekNeeded) generation++
            gen = generation
        }
        if (!seekNeeded) return

        val ms = safeTarget * 1000L / rate
        try {
            engine.seek(h, ms)
        } catch (e: Throwable) {
            throw asPcmException(e)
        }
        val landed = ms * rate / 1000L
        synchronized(lock) {
            if (closed) throw closedError()
            if (generation == gen) decoderFrame = landed
        }
        var remaining = safeTarget - landed
        while (remaining > 0) {
            val want = minOf(remaining, MAX_READ_FRAMES.toLong()).toInt()
            val bytes = try {
                engine.read(h, want)
            } catch (e: Throwable) {
                throw asPcmException(e)
            }
            if (bytes.isEmpty()) break
            val got = bytes.size / bpf
            if (got <= 0) break
            synchronized(lock) {
                if (closed) throw closedError()
                if (generation == gen) decoderFrame += got
            }
            remaining -= got
        }
    }

    fun readFrames(maxFrames: Int): ByteArray {
        val opened = ensureOpened()
        val bpf = opened.channels.coerceAtLeast(1) * 4
        val h: Long
        val gen: Long
        synchronized(lock) {
            if (closed) throw closedError()
            h = handle
            gen = generation
        }
        val future = try {
            executor.submit(Callable {
                // The task may have been queued when the loader thread was
                // interrupted by a seek and only start after that seek has
                // already moved the decoder: reading then would silently eat
                // frames from the new position, so abandoned tasks never call
                // into the engine.
                synchronized(lock) {
                    if (closed) throw closedError()
                    if (gen != generation) throw InterruptedIOException("Playback position changed")
                }
                engine.read(h, maxFrames)
            })
        } catch (e: RejectedExecutionException) {
            throw closedError()
        }
        val bytes = try {
            future.get()
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
            throw InterruptedIOException("Interrupted while reading the PCM stream")
        } catch (e: ExecutionException) {
            synchronized(lock) { if (gen != generation) throw InterruptedIOException("Playback position changed") }
            throw asPcmException(e.cause ?: e)
        }
        synchronized(lock) {
            if (closed) throw closedError()
            if (gen != generation) throw InterruptedIOException("Playback position changed")
            if (bytes.isNotEmpty()) decoderFrame += bytes.size / bpf
        }
        return bytes
    }

    fun close() {
        val h: Long
        synchronized(lock) {
            if (closed) return
            closed = true
            generation++
            h = handle
            handle = 0L
            info = null
        }
        if (h != 0L) runCatching { engine.close(h) }
        executor.shutdown()
    }

    private fun closedError() = PcmPlaybackException("closed", "The player was closed.")

    private companion object {
        const val MAX_READ_FRAMES = 8192
    }
}

/**
 * A Media3 DataSource that presents [PcmSession]'s decoded float PCM as a
 * virtual WAV file: header bytes first, then the frame stream. Position maps
 * to an exact frame with Go's millisecond seek followed by frame/byte skips.
 */
internal class PcmWavDataSource(
    private val session: PcmSession,
    private val uri: Uri?,
    private val trackId: String,
) : DataSource {

    private val listeners = CopyOnWriteArrayList<TransferListener>()
    private var layout: PcmWavLayout? = null
    private var openSpec: DataSpec? = null
    private var started = false
    private var virtualPos = 0L
    /** Virtual end of the requested range, or -1 when the stream length is unknown. */
    private var limitEnd = C.LENGTH_UNSET.toLong()
    private var skipBytes = 0
    private var pending = ByteArray(0)
    private var pendingOffset = 0
    private var pendingLength = 0
    private var eof = false
    private var opened = false

    override fun addTransferListener(transferListener: TransferListener) {
        listeners += transferListener
    }

    override fun getUri(): Uri? = uri

    override fun getResponseHeaders(): Map<String, List<String>> = emptyMap()

    override fun open(dataSpec: DataSpec): Long = openAt(dataSpec.position, dataSpec.length, dataSpec)

    /** [open] without the DataSpec, so the byte mapping can be unit tested on the JVM. */
    internal fun openAt(position: Long, length: Long, dataSpec: DataSpec? = null): Long {
        val info = session.ensureOpened()
        val virtualLayout = PcmWavLayout(info)
        val start = position.coerceAtLeast(0L)
        val total = virtualLayout.totalBytes
        if (total >= 0 && start > total) {
            throw DataSourceException(DataSourceException.POSITION_OUT_OF_RANGE)
        }
        val end = when {
            total >= 0 && length >= 0 -> minOf(total, safeAdd(start, length))
            total >= 0 -> total
            length >= 0 -> safeAdd(start, length)
            else -> C.LENGTH_UNSET.toLong()
        }
        AppleStreamResolver.recordPcmSource(trackId, info)

        layout = virtualLayout
        openSpec = dataSpec
        limitEnd = end
        virtualPos = start
        val dataOffset = (start - virtualLayout.headerSize).coerceAtLeast(0L)
        val targetFrame = dataOffset / virtualLayout.bytesPerFrame
        val intraFrameBytes = (dataOffset % virtualLayout.bytesPerFrame).toInt()
        session.positionAtFrame(targetFrame)
        skipBytes = intraFrameBytes
        pending = ByteArray(0)
        pendingOffset = 0
        pendingLength = 0
        eof = false
        opened = true
        started = true
        if (dataSpec != null) {
            for (listener in listeners) {
                listener.onTransferInitializing(this, dataSpec, false)
                listener.onTransferStart(this, dataSpec, false)
            }
        }
        return if (end >= 0) end - start else C.LENGTH_UNSET.toLong()
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        if (!opened || eof) return C.RESULT_END_OF_INPUT
        val virtualLayout = layout ?: return C.RESULT_END_OF_INPUT

        var want = length
        if (limitEnd >= 0) {
            val remaining = limitEnd - virtualPos
            if (remaining <= 0) {
                eof = true
                return C.RESULT_END_OF_INPUT
            }
            if (want.toLong() > remaining) want = remaining.toInt()
        }

        if (virtualPos < virtualLayout.headerSize) {
            val take = minOf(want, (virtualLayout.headerSize - virtualPos).toInt())
            System.arraycopy(virtualLayout.header, virtualPos.toInt(), buffer, offset, take)
            virtualPos += take
            notifyBytes(take)
            return take
        }

        var written = 0
        while (written < want) {
            if (pendingLength > 0) {
                if (skipBytes > 0) {
                    val drop = minOf(skipBytes, pendingLength)
                    pendingOffset += drop
                    pendingLength -= drop
                    skipBytes -= drop
                    if (pendingLength == 0) {
                        pendingOffset = 0
                        pending = ByteArray(0)
                    }
                    continue
                }
                val take = minOf(want - written, pendingLength)
                System.arraycopy(pending, pendingOffset, buffer, offset + written, take)
                pendingOffset += take
                pendingLength -= take
                if (pendingLength == 0) {
                    pendingOffset = 0
                    pending = ByteArray(0)
                }
                written += take
                virtualPos += take
                continue
            }
            val needed = (want - written).toLong() + skipBytes
            val frames = ceilDiv(needed, virtualLayout.bytesPerFrame.toLong())
                .coerceIn(1L, MAX_FRAMES_PER_READ.toLong())
                .toInt()
            val chunk = session.readFrames(frames)
            if (chunk.isEmpty()) {
                eof = true
                break
            }
            pending = chunk
            pendingOffset = 0
            pendingLength = chunk.size
        }
        if (written > 0) {
            notifyBytes(written)
            return written
        }
        return C.RESULT_END_OF_INPUT
    }

    override fun close() {
        if (opened) {
            opened = false
            if (started) {
                started = false
                val spec = openSpec
                if (spec != null) {
                    for (listener in listeners) listener.onTransferEnd(this, spec, false)
                }
            }
        }
        layout = null
        openSpec = null
        pending = ByteArray(0)
        pendingOffset = 0
        pendingLength = 0
        skipBytes = 0
        virtualPos = 0L
        limitEnd = C.LENGTH_UNSET.toLong()
        eof = false
    }

    private fun notifyBytes(count: Int) {
        val spec = openSpec ?: return
        for (listener in listeners) listener.onBytesTransferred(this, spec, false, count)
    }

    private fun ceilDiv(value: Long, divisor: Long): Long =
        if (value <= 0) 0 else (value + divisor - 1) / divisor

    private fun safeAdd(a: Long, b: Long): Long =
        if (b > Long.MAX_VALUE - a) Long.MAX_VALUE else a + b

    private companion object {
        const val MAX_FRAMES_PER_READ = 8192
    }
}

/**
 * Builds PCM-backed MediaSources for finite Apple tracks and hands every
 * other item to the existing factory (cache, resolver, DSD, videos...).
 */
internal class PcmMediaSourceFactory(
    private val fallback: MediaSource.Factory,
    private val engineFactory: () -> PcmEngine,
    loadErrorPolicy: LoadErrorHandlingPolicy? = null,
    private var drmSessionManagerProvider: DrmSessionManagerProvider? = null,
) : MediaSource.Factory {

    private var loadErrorHandlingPolicy: LoadErrorHandlingPolicy? = loadErrorPolicy

    init {
        if (loadErrorPolicy != null) fallback.setLoadErrorHandlingPolicy(loadErrorPolicy)
    }

    override fun setLoadErrorHandlingPolicy(
        loadErrorHandlingPolicy: LoadErrorHandlingPolicy,
    ): MediaSource.Factory {
        this.loadErrorHandlingPolicy = loadErrorHandlingPolicy
        fallback.setLoadErrorHandlingPolicy(loadErrorHandlingPolicy)
        return this
    }

    override fun setDrmSessionManagerProvider(
        drmSessionManagerProvider: DrmSessionManagerProvider,
    ): MediaSource.Factory {
        this.drmSessionManagerProvider = drmSessionManagerProvider
        fallback.setDrmSessionManagerProvider(drmSessionManagerProvider)
        return this
    }

    override fun getSupportedTypes(): IntArray = fallback.supportedTypes

    override fun createMediaSource(mediaItem: MediaItem): MediaSource {
        val uri = mediaItem.localConfiguration?.uri
        val ask = uri?.let(PcmEligibility::askFor)
        if (uri == null || ask == null) return fallback.createMediaSource(mediaItem)
        val session = PcmSession(
            engine = engineFactory(),
            trackId = ask.trackId,
            quality = ask.quality,
            policyJson = ask.policy.toJson(),
        )
        val progressive = ProgressiveMediaSource.Factory(
            DataSource.Factory { PcmWavDataSource(session, uri, ask.trackId) },
            WavExtractor.FACTORY,
        )
        loadErrorHandlingPolicy?.let(progressive::setLoadErrorHandlingPolicy)
        drmSessionManagerProvider?.let(progressive::setDrmSessionManagerProvider)
        return PcmMediaSource(progressive.createMediaSource(mediaItem), session)
    }
}

private class PcmMediaSource(
    source: MediaSource,
    private val session: PcmSession,
) : WrappingMediaSource(source) {
    override fun releaseSourceInternal() {
        try {
            super.releaseSourceInternal()
        } finally {
            session.close()
        }
    }
}
