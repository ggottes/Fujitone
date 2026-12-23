package app.fujitone.playback

import android.net.Uri
import androidx.media3.datasource.DataSpec
import app.fujitone.core.PcmInfo
import app.fujitone.data.AppleQualityPolicy
import app.fujitone.data.AppleRepository
import app.fujitone.data.DeviceCodecs
import app.fujitone.data.NerdStats
import app.fujitone.data.StreamFormat
import app.fujitone.data.StreamTarget
import app.fujitone.data.TrackLog
import app.fujitone.data.model.Song
import app.fujitone.data.settings.AppSettings
import app.fujitone.data.settings.AtmosMode
import app.fujitone.data.settings.AudioQuality
import app.fujitone.data.settings.QualityPolicyMode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CompletionException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutionException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.math.roundToInt

/**
 * Turns an app-built `bitchord://watch?v=<id>` request into the stream the
 * Apple Music core hands back for that track at the quality the settings ask
 * for.
 *
 * The core resolves a track once and serves it through its loopback bridge
 * (seekable progressive M4A with a real length), so there is no reason — and
 * no longer a resolve — per open. Targets are cached by `(trackId, quality)`,
 * concurrent asks for the same key share one in-flight resolve (single
 * flight), and a target older than [TTL_MS] is refreshed once. A signed URL
 * that Apple rejects (401/403) is refreshed at most once per cooldown window —
 * see [refreshAfterAuthFailure].
 *
 * [prepare] warms the next track before it is played and [resolve] never calls
 * `runBlocking`: it waits on the single-flight future the background resolve
 * completes, so the loader thread blocks only for the one resolution of the
 * track it is opening, never again on seeks. Every other scheme (local files,
 * content URIs) passes through untouched.
 */
object AppleStreamResolver {

    private const val TAG = "FujitoneStream"

    /** How long a resolved target (and its keyed bridge session) is trusted before a re-resolve. */
    private const val TTL_MS = 20 * 60 * 1000L

    /** How long one target may wait for its resolve before the player retries. */
    private const val WAIT_MS = 25_000L

    /** Minimum gap between forced refreshes of the same track after a 401/403. */
    private const val AUTH_REFRESH_COOLDOWN_MS = 30_000L

    /** Sound Check is bounded the way the platform effect was: no more than ±15 dB. */
    private const val SOUND_CHECK_MAX_MB = 15_000

    internal data class Entry(val target: StreamTarget, val resolvedAtMs: Long)

    private val cache = ConcurrentHashMap<String, Entry>()
    private val inFlight = ConcurrentHashMap<String, CompletableFuture<StreamTarget>>()
    private val lastAuthRefresh = ConcurrentHashMap<String, Long>()
    private val soundCheckMb = ConcurrentHashMap<String, Int>()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** The core call behind a resolve; replaceable in unit tests. */
    @Volatile
    internal var resolveStream: suspend (String, String) -> Result<StreamTarget> = { trackId, quality ->
        AppleRepository.resolveStream(trackId, quality, qualityPolicy())
    }

    /** Wall clock for cache freshness; replaceable in unit tests. */
    @Volatile
    internal var clock: () -> Long = { System.currentTimeMillis() }

    /** The core call behind a music-video row's resolve; replaceable in unit tests. */
    @Volatile
    internal var resolveVideo: suspend (String) -> String? = { trackId ->
        AppleRepository.resolveVideo(
            Song(
                videoId = trackId,
                title = "",
                artist = "",
                thumbnailUrl = null,
                fromAutoplay = false,
                isVideo = true,
            ),
        )?.localUri
    }

    /** How long a music-video row may wait for its download to finish. */
    private const val VIDEO_WAIT_MS = 6 * 60 * 1000L

    /** Forgets every cached target, in-flight resolve and Sound Check figure. */
    internal fun resetForTest() {
        cache.clear()
        inFlight.clear()
        lastAuthRefresh.clear()
        soundCheckMb.clear()
    }

    fun resolve(dataSpec: DataSpec): DataSpec {
        val uri = dataSpec.uri
        if (uri.scheme != "bitchord" || uri.host != "watch") return dataSpec
        val trackId = uri.getQueryParameter("v")?.trim().orEmpty()
        if (trackId.isEmpty()) return dataSpec
        if (uri.getQueryParameter("m") == "1") {
            val url = try {
                videoUrl(trackId)
            } catch (e: Throwable) {
                if (e is CancellationException) throw e
                throw if (e is IOException) e else IOException(e.message ?: "Could not resolve this video.", e)
            }
            return dataSpec.withUri(Uri.parse(url))
        }
        val quality = uri.getQueryParameter("aq")?.trim()?.takeIf { it.isNotEmpty() } ?: quality()
        val target = try {
            target(trackId, quality)
        } catch (e: Throwable) {
            if (e is CancellationException) throw e
            throw if (e is IOException) e else IOException(e.message ?: "Could not resolve this song.", e)
        }
        recordSource(trackId, target)
        var resolved = dataSpec.withUri(Uri.parse(target.url))
        if (target.headers.isNotEmpty()) resolved = resolved.withRequestHeaders(target.headers)
        return resolved
    }

    /**
     * The loopback MP4 URL for a catalog music-video row. The core downloads
     * (or reuses) the clip before answering, so the wait covers a first play.
     */
    private fun videoUrl(trackId: String): String {
        val url = runBlocking {
            withTimeoutOrNull(VIDEO_WAIT_MS) { resolveVideo(trackId) }
        }?.takeIf { it.isNotBlank() }
        if (url == null) throw IOException("Could not resolve this video.")
        return url
    }

    /**
     * Warms the stream for [trackId] before the player opens it: returns the
     * cached target immediately, joins a resolve already in flight, or starts
     * one. Called from coroutines (track transitions, queue prefetch) so the
     * first open is a cache hit.
     */
    suspend fun prepare(trackId: String, quality: String = quality(), force: Boolean = false): StreamTarget {
        val id = trackId.trim()
        if (id.isEmpty()) throw IllegalArgumentException("This song cannot be played.")
        val key = keyOf(id, quality)
        if (!force) fresh(key)?.let { return it }
        val future = futureFor(key, id, quality, force)
        return future.awaitTarget(id)
    }

    /**
     * Synchronous target for the player's resolving data source. A cache hit
     * returns at once; otherwise waits on the single-flight resolve (started
     * here or by an earlier [prepare]) with a bounded timeout.
     */
    internal fun target(trackId: String, quality: String, force: Boolean = false): StreamTarget {
        val key = keyOf(trackId, quality)
        if (!force) fresh(key)?.let { return it }
        val future = futureFor(key, trackId, quality, force)
        return try {
            future.get(WAIT_MS, TimeUnit.MILLISECONDS)
        } catch (e: ExecutionException) {
            throw unwrap(e, trackId)
        } catch (e: java.util.concurrent.TimeoutException) {
            throw IOException("Timed out resolving this song.", e)
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
            throw IOException("Interrupted while resolving this song.", e)
        }
    }

    /**
     * Called when the player saw a 401/403 for [trackId]: drops cached targets
     * for the track and re-resolves once, asynchronously. Rapid repeat failures
     * inside [AUTH_REFRESH_COOLDOWN_MS] do not start a second refresh, so one
     * expired URL costs at most one extra resolve.
     */
    fun refreshAfterAuthFailure(trackId: String, quality: String = quality()) {
        val id = trackId.trim()
        if (id.isEmpty()) return
        val now = clock()
        val last = lastAuthRefresh[id]
        if (last != null && now - last < AUTH_REFRESH_COOLDOWN_MS) {
            TrackLog.d(TAG, "auth refresh for $id already attempted; not repeating", about = id)
            return
        }
        lastAuthRefresh[id] = now
        cache.keys.toList().filter { it.startsWith("$id|") }.forEach(cache::remove)
        TrackLog.d(TAG, "auth failure on $id; refreshing stream target once", about = id)
        scope.launch {
            runCatching { prepare(id, quality, force = true) }
                .onFailure { e ->
                    if (e !is CancellationException) {
                        TrackLog.w(TAG, "stream target refresh failed for $id: ${e.message}", about = id)
                    }
                }
        }
    }

    /** Sound Check normalization gain in millibels for [mediaId], or null when unknown. */
    fun soundCheckGainMb(mediaId: String?): Int? {
        val id = mediaId?.takeIf { it.isNotBlank() } ?: return null
        return soundCheckMb[id]
    }

    /**
     * Records what the Apple core is about to hand the decoder so the Signal
     * Path screen names Apple Music and its claimed format instead of falling
     * back to the legacy YouTube label for any `bitchord://watch` URI.
     */
    private fun recordSource(trackId: String, target: StreamTarget) {
        recordSourceFacts(
            trackId = trackId,
            codec = target.codec,
            sourceBitRate = target.bitRate,
            sampleRate = target.sampleRate,
            sourceBitDepth = target.bitDepth,
            soundCheckGainDb = target.soundCheckGainDb,
            renderedAs = target.renderedAs.ifBlank {
                NerdStats.sourceRenderedAs(target.codec, target.quality)
            },
        )
    }

    /**
     * Records what the Go PCM engine opened for the Signal Path and Sound
     * Check screens. The PCM open resolves inside Go, so this is the only
     * place the Kotlin side learns the format and loudness facts.
     */
    internal fun recordPcmSource(trackId: String, info: PcmInfo) {
        recordSourceFacts(
            trackId = trackId,
            codec = info.codec,
            sourceBitRate = info.sourceBitRate,
            sampleRate = info.sampleRate,
            sourceBitDepth = info.sourceBitDepth,
            soundCheckGainDb = info.soundCheckGainDb,
            renderedAs = info.renderedAs.ifBlank {
                NerdStats.sourceRenderedAs(info.codec, info.quality)
            },
        )
    }

    private fun recordSourceFacts(
        trackId: String,
        codec: String,
        sourceBitRate: Int,
        sampleRate: Int,
        sourceBitDepth: Int,
        soundCheckGainDb: Double,
        renderedAs: String = "",
    ) {
        val normalized = codec.trim().lowercase().ifEmpty { null }
        val format = StreamFormat(
            codec = normalized,
            kbps = sourceBitRate.takeIf { it > 0 }?.let { (it + 500) / 1000 },
            sampleRateHz = sampleRate.takeIf { it > 0 },
            bitDepth = sourceBitDepth.takeIf { it > 0 },
            renderedAs = renderedAs.trim().lowercase(),
        )
        NerdStats.onSourceStream(trackId, format, "Apple Music")
        NerdStats.recordSource(trackId, "Apple Music")
        if (soundCheckGainDb.isFinite() && soundCheckGainDb != 0.0) {
            soundCheckMb[trackId] = (soundCheckGainDb * 100.0).roundToInt()
                .coerceIn(-SOUND_CHECK_MAX_MB, SOUND_CHECK_MAX_MB)
        } else {
            soundCheckMb.remove(trackId)
        }
    }

    private fun keyOf(trackId: String, quality: String): String = "$trackId|$quality"

    private fun fresh(key: String): StreamTarget? {
        val entry = cache[key] ?: return null
        return entry.target.takeIf { clock() - entry.resolvedAtMs < TTL_MS }
    }

    /**
     * Returns the future resolving [key], starting a background resolve when
     * none is in flight. Exactly one caller wins the `putIfAbsent`, so
     * concurrent asks for the same `(trackId, quality)` share one core call.
     */
    private fun futureFor(key: String, trackId: String, quality: String, force: Boolean): CompletableFuture<StreamTarget> {
        if (force) cache.remove(key)
        while (true) {
            inFlight[key]?.let { return it }
            val future = CompletableFuture<StreamTarget>()
            if (inFlight.putIfAbsent(key, future) != null) continue
            scope.launch {
                try {
                    val target = resolveStream(trackId, quality).getOrThrow()
                    val entry = Entry(target, clock())
                    cache[key] = entry
                    recordSource(trackId, target)
                    TrackLog.d(
                        TAG,
                        "resolved $trackId at $quality " +
                            "(codec=${target.codec}, ${target.durationMs}ms, ${target.size} bytes)",
                        about = trackId,
                    )
                    future.complete(target)
                } catch (t: Throwable) {
                    if (t !is CancellationException) {
                        TrackLog.w(TAG, "stream resolve failed for $trackId: ${t.message}", about = trackId)
                    }
                    future.completeExceptionally(t)
                } finally {
                    inFlight.remove(key, future)
                }
            }
            return future
        }
    }

    private fun unwrap(error: Throwable, trackId: String): Throwable {
        val cause = if (error is ExecutionException || error is CompletionException) error.cause ?: error else error
        if (cause is CancellationException) return cause
        return if (cause is IOException) cause else IOException(cause.message ?: "Could not resolve this song.", cause)
    }

    private suspend fun CompletableFuture<StreamTarget>.awaitTarget(trackId: String): StreamTarget =
        suspendCancellableCoroutine { continuation ->
            whenComplete { value, error ->
                if (error == null) {
                    continuation.resume(value)
                } else {
                    continuation.resumeWithException(unwrap(error, trackId))
                }
            }
        }

    /**
     * The quality policy that goes with the connection and settings in hand:
     * prefer quality, with ALAC capped to the ceiling the listener picked
     * (CD-rate for Lossless, 192 kHz for Hi-Res). Lossy rungs have no ALAC
     * ceiling; their tier already names the rung.
     */
    fun policyFor(
        quality: AudioQuality,
        mode: QualityPolicyMode = AppSettings.qualityPolicyMode.value,
    ): AppleQualityPolicy {
        val policyMode = mode.appleMode()
        val render = renderHint()
        return when (quality) {
            AudioQuality.LOSSLESS -> AppleQualityPolicy(
                mode = policyMode,
                maxSampleRate = 48_000,
                maxBitDepth = 24,
                render = render,
            )
            AudioQuality.HIRES -> AppleQualityPolicy(
                mode = policyMode,
                maxSampleRate = 192_000,
                maxBitDepth = 24,
                render = render,
            )
            else -> AppleQualityPolicy(mode = policyMode, render = render)
        }
    }

    /**
     * The same policy for an Apple quality string carried by a playback URI
     * (`lossless`, `lossless+headphones`, `hires`, `atmos-binaural`, ...).
     * The render hint follows the Atmos ask in the URI when it names one, so a
     * queued `lossless+speakers` or `atmos-ec3` row renders as it was asked
     * even if the global mode has moved since.
     */
    fun policyForQuality(
        quality: String,
        mode: QualityPolicyMode = AppSettings.qualityPolicyMode.value,
    ): AppleQualityPolicy {
        val base = quality.substringBefore('+').substringBefore('-').trim().lowercase()
        val policyMode = mode.appleMode()
        val render = renderHint(atmosModeOf(quality))
        return when {
            base == "lossless" || base == "lossless-fallback" ->
                AppleQualityPolicy(
                    mode = policyMode,
                    maxSampleRate = 48_000,
                    maxBitDepth = 24,
                    render = render,
                )
            base == "hires" || base == "hi-res" ->
                AppleQualityPolicy(
                    mode = policyMode,
                    maxSampleRate = 192_000,
                    maxBitDepth = 24,
                    render = render,
                )
            else -> AppleQualityPolicy(mode = policyMode, render = render)
        }
    }

    /** The Atmos mode named by a quality string, or the current setting when it names none. */
    private fun atmosModeOf(quality: String): AtmosMode {
        val q = quality.trim().lowercase()
        return when {
            q.contains("headphones") || q.contains("binaural") -> AtmosMode.HEADPHONES
            q.contains("speakers") || q.contains("downmix") -> AtmosMode.SPEAKERS
            q.contains("ec3") || q.contains("ec-3") || q.contains("surround") || q.contains("native") ->
                AtmosMode.DOLBY_ATMOS
            else -> AppSettings.atmosMode.value
        }
    }

    /** The PCM render hint for the current route and Atmos setting. */
    internal fun renderHint(mode: AtmosMode = AppSettings.atmosMode.value): String =
        pcmRenderFor(mode, AudioOutputStatus.current.value.routeKind, DeviceCodecs.surroundOutputSupported)

    /**
     * The Go PCM engine's render request for [mode] on a route of [routeKind].
     * Pure so it can be tested without an audio stack; [multichannelOutput]
     * says whether the route takes more than two channels.
     */
    internal fun pcmRenderFor(
        mode: AtmosMode,
        routeKind: AudioRouting.Kind,
        multichannelOutput: Boolean,
    ): String = when (mode) {
        AtmosMode.OFF -> ""
        AtmosMode.HEADPHONES -> "binaural"
        AtmosMode.SPEAKERS -> "downmix"
        AtmosMode.DOLBY_ATMOS -> when {
            multichannelOutput -> "multichannel"
            routeKind == AudioRouting.Kind.WIRED || routeKind == AudioRouting.Kind.BLUETOOTH -> "binaural"
            else -> "downmix"
        }
    }

    /** `""` is the core's "prefer quality" and `"strict"` refuses a fallback. */
    private fun QualityPolicyMode.appleMode(): String = when (this) {
        QualityPolicyMode.AUTO -> ""
        QualityPolicyMode.STRICT -> "strict"
    }

    fun qualityPolicy(): AppleQualityPolicy = policyFor(AppSettings.effectiveAudioQuality)

    /** The Apple quality string for the connection and settings in hand. */
    fun quality(): String {
        val base = when (AppSettings.effectiveAudioQuality) {
            AudioQuality.LOW, AudioQuality.MEDIUM -> "efficient"
            AudioQuality.HIGH -> "high"
            AudioQuality.LOSSLESS -> "lossless"
            AudioQuality.HIRES -> "hires"
        }
        // Atmos stays requested on every rung, Lossless and Hi-Res included:
        // the Go resolver offers the Atmos rendition first for a track that has
        // one and falls back to ALAC at the chosen ceiling for a track that
        // does not (`lossless+headphones`, `hires+speakers`, `lossless+ec3`).
        // With Atmos mode Off the plain level is asked for and plays as ALAC.
        if (!DeviceCodecs.atmosWanted) return base
        val suffix = AppSettings.atmosMode.value.ask
        return if (suffix.isEmpty()) base else "$base+$suffix"
    }
}
