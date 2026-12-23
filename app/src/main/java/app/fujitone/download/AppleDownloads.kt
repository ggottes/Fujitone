package app.fujitone.download

import app.fujitone.data.DeviceCodecs
import app.fujitone.data.StreamTarget
import app.fujitone.data.TrackLog
import app.fujitone.data.model.Song
import app.fujitone.data.settings.AppSettings
import app.fujitone.data.settings.AtmosMode
import app.fujitone.data.settings.DownloadQuality
import app.fujitone.playback.ChunkedRange
import app.fujitone.playback.StreamRetryPolicy
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.io.OutputStream
import java.util.concurrent.TimeUnit

/**
 * Turns a resolved Apple Music stream target into a download route.
 *
 * The core's stream bridge (Faz 1) serves the decoded song as a normal
 * progressive M4A with a length and byte ranges, so a download is just the
 * same GET the player makes — written to the pending destination instead of
 * decoded. A dropped connection resumes from the byte already on disk with a
 * `Range` request; an expired signed URL (401/403) re-resolves the target once
 * before resuming, so a long queue outlives the session URL's lifetime.
 */
internal object AppleDownloads {

    private const val TAG = "FujitoneDownload"

    /** Attempts for one transfer before the queue marks the track failed. */
    private const val MAX_ATTEMPTS = 4

    private const val BUFFER_BYTES = 64 * 1024

    /** Apple's level name for each download rung. */
    fun qualityFor(quality: DownloadQuality): String = when (quality) {
        DownloadQuality.STANDARD -> "efficient"
        DownloadQuality.HIGH -> "high"
        DownloadQuality.LOSSLESS -> "lossless"
        DownloadQuality.HIRES -> "hires"
    }

    /**
     * The ask for a download: the quality rung plus the chosen Atmos rendering.
     * An E-AC-3/JOC ask is only made on a device that has a Dolby decoder;
     * elsewhere the song downloads in the selected quality, exactly as the
     * Settings row promises when that option is greyed out.
     */
    fun qualityAskFor(
        quality: DownloadQuality,
        atmos: AtmosMode = AppSettings.downloadAtmosMode.value,
        atmosSupported: Boolean = DeviceCodecs.playsDolbyAtmos,
    ): String {
        val base = qualityFor(quality)
        val mode = if (atmos == AtmosMode.DOLBY_ATMOS && !atmosSupported) AtmosMode.OFF else atmos
        return if (mode == AtmosMode.OFF) base else "$base+${mode.ask}"
    }

    /** The short badge the Downloads page shows for a premium rendition. */
    fun formatBadge(target: StreamTarget): String? {
        val codec = target.codec.trim().lowercase()
        val quality = target.quality.lowercase()
        return when {
            quality.contains("atmos") || codec.contains("eac3") || codec.contains("ec-3") -> "Atmos"
            codec.contains("alac") -> "ALAC"
            target.bitDepth >= 24 || target.sampleRate >= 96000 -> "Hi-Res"
            else -> null
        }
    }

    fun route(
        track: Song,
        target: StreamTarget,
        resolveAgain: suspend () -> StreamTarget,
    ): Downloads.Route = Downloads.Route(
        extension = "m4a",
        mimeType = "audio/mp4",
        describe = "Apple Music ${target.codec.ifBlank { "m4a" }}, ${target.quality.ifBlank { "stream" }}" +
            ", ${target.size} bytes",
        downloadFormat = formatBadge(target),
        taggable = true,
        write = { sink, onProgress ->
            fetch(track.videoId, target, sink, onProgress, resolveAgain)
        },
    )

    /** How long to wait before retrying a failed attempt; replaceable in tests. */
    @Volatile
    internal var retryDelayMs: (Int) -> Long = { attempt -> StreamRetryPolicy.retryDelayMs(attempt) }

    /** The HTTP client downloads use; replaceable in tests. */
    @Volatile
    internal var client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .build()

    internal suspend fun fetch(
        trackId: String,
        initial: StreamTarget,
        sink: OutputStream,
        onProgress: (written: Long, total: Long) -> Unit,
        resolveAgain: suspend () -> StreamTarget = { initial },
    ): Unit = withContext(Dispatchers.IO) {
        var target = initial
        var written = 0L
        var attempts = 0
        val total = initial.size.takeIf { it > 0 } ?: 0L
        while (true) {
            currentCoroutineContext().ensureActive()
            val call = client.newCall(requestFor(target, written))
            val cancelHandle = currentCoroutineContext()[Job]?.invokeOnCompletion { cause ->
                if (cause != null) call.cancel()
            }
            try {
                call.execute().use { response ->
                    val code = response.code
                    if (code == 416 && written > 0) {
                        val rangeTotal = parseUnsatisfiedTotal(
                            ChunkedRange.header(response.headers.toMultimap(), "Content-Range"),
                        )
                        if (rangeTotal != null && rangeTotal <= written) {
                            sink.flush()
                            return@withContext
                        }
                        throw IOException("Server rejected resume at byte $written")
                    }
                    if (!response.isSuccessful) {
                        throw HttpFailure(code, response.message.ifBlank { "HTTP $code" })
                    }
                    val body = response.body.byteStream()
                    var knownTotal = ChunkedRange.totalFromHeaders(
                        response.headers.toMultimap(),
                        written,
                        response.body.contentLength().takeIf { it >= 0 } ?: -1L,
                    ) ?: total.takeIf { it > 0 }
                    // A server that ignored our Range header sent the whole
                    // file again; skip the bytes already on disk rather than
                    // appending a second copy.
                    if (written > 0 && code == 200) {
                        var skip = written
                        val discard = ByteArray(BUFFER_BYTES)
                        while (skip > 0) {
                            currentCoroutineContext().ensureActive()
                            val read = body.read(discard, 0, minOf(skip, discard.size.toLong()).toInt())
                            if (read < 0) break
                            skip -= read
                        }
                        if (knownTotal == null) knownTotal = response.body.contentLength().takeIf { it > 0 }
                    }
                    val buffer = ByteArray(BUFFER_BYTES)
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val read = body.read(buffer)
                        if (read < 0) break
                        sink.write(buffer, 0, read)
                        written += read
                        onProgress(written, knownTotal ?: total)
                    }
                    sink.flush()
                    val expected = knownTotal ?: total
                    if (expected > 0 && written < expected) {
                        throw IOException("Stream ended at $written of $expected bytes")
                    }
                    if (written > 0) {
                        TrackLog.i(TAG, "downloaded $trackId ($written bytes, ${target.codec})", about = trackId)
                    }
                    return@withContext
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val http = e as? HttpFailure
                if (http != null && StreamRetryPolicy.isPermanentStatus(http.code)) {
                    throw IOException("Apple Music refused the download (HTTP ${http.code})", e)
                }
                attempts++
                if (attempts >= MAX_ATTEMPTS) {
                    throw when (e) {
                        is IOException -> e
                        else -> IOException(e.message ?: "Download failed", e)
                    }
                }
                TrackLog.w(
                    TAG,
                    "download attempt $attempts for $trackId failed at $written bytes (${e.message}); retrying",
                    about = trackId,
                )
                delay(retryDelayMs(attempts))
                if (http != null && StreamRetryPolicy.isAuthStatus(http.code)) {
                    target = try {
                        resolveAgain()
                    } catch (c: CancellationException) {
                        throw c
                    } catch (r: Exception) {
                        throw if (r is IOException) r else IOException(r.message ?: "Could not refresh the stream.", r)
                    }
                    TrackLog.d(TAG, "refreshed stream target for $trackId after HTTP ${http.code}", about = trackId)
                }
            } finally {
                cancelHandle?.dispose()
            }
        }
    }

    private fun requestFor(target: StreamTarget, written: Long): Request {
        val builder = Request.Builder().url(target.url).get()
        target.headers.forEach { (name, value) -> builder.header(name, value) }
        if (written > 0) builder.header("Range", "bytes=$written-")
        return builder.build()
    }

    /** Parses the total of an unsatisfied-range 416 Content-Range; null when absent or unknown. */
    internal fun parseUnsatisfiedTotal(contentRange: String?): Long? {
        val text = contentRange?.trim() ?: return null
        if (!text.startsWith("bytes ", ignoreCase = true)) return null
        val rest = text.substring(6).trim()
        if (!rest.startsWith("*/")) return null
        return rest.substring(2).trim().toLongOrNull()?.takeIf { it >= 0 }
    }

    private class HttpFailure(val code: Int, message: String) : IOException(message)
}
