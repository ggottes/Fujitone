package app.fujitone.playback

import android.net.Uri
import androidx.media3.datasource.DataSpec
import app.fujitone.data.AppleRepository
import app.fujitone.data.DeviceCodecs
import app.fujitone.data.NerdStats
import app.fujitone.data.StreamFormat
import app.fujitone.data.StreamTarget
import app.fujitone.data.settings.AppSettings
import app.fujitone.data.settings.AudioQuality
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import java.io.IOException

/**
 * Turns an app-built `bitchord://watch?v=<id>` request into the stream the
 * Apple Music core hands back for that track at the quality the settings ask
 * for.
 *
 * Runs on the player's loader thread, which is why it blocks on the core call
 * the same way the old resolver did. Every other scheme (local files, content
 * URIs) passes through untouched.
 */
object AppleStreamResolver {

    fun resolve(dataSpec: DataSpec): DataSpec {
        val uri = dataSpec.uri
        if (uri.scheme != "bitchord" || uri.host != "watch") return dataSpec
        val trackId = uri.getQueryParameter("v")?.trim().orEmpty()
        if (trackId.isEmpty()) return dataSpec
        val target = try {
            runBlocking(Dispatchers.IO) {
                AppleRepository.resolveStream(trackId, quality()).getOrThrow()
            }
        } catch (e: Throwable) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            throw IOException(e.message ?: "Could not resolve this song.", e)
        }
        recordSource(trackId, target)
        var resolved = dataSpec.withUri(Uri.parse(target.url))
        if (target.headers.isNotEmpty()) resolved = resolved.withRequestHeaders(target.headers)
        return resolved
    }

    /**
     * Records what the Apple core is about to hand the decoder so the Signal
     * Path screen names Apple Music and its claimed format instead of falling
     * back to the legacy YouTube label for any `bitchord://watch` URI.
     */
    private fun recordSource(trackId: String, target: StreamTarget) {
        val codec = target.codec.trim().lowercase().ifEmpty { null }
        val format = StreamFormat(
            codec = codec,
            kbps = target.bitRate.takeIf { it > 0 }?.let { (it + 500) / 1000 },
            sampleRateHz = target.sampleRate.takeIf { it > 0 },
            bitDepth = target.bitDepth.takeIf { it > 0 },
        )
        NerdStats.onSourceStream(trackId, format, "Apple Music")
        NerdStats.recordSource(trackId, "Apple Music")
    }

    /** The Apple quality string for the connection and settings in hand. */
    fun quality(): String {
        val base = when (AppSettings.effectiveAudioQuality) {
            AudioQuality.LOW, AudioQuality.MEDIUM -> "efficient"
            AudioQuality.HIGH -> "high"
            AudioQuality.LOSSLESS -> "lossless"
            AudioQuality.HIRES -> "hires"
        }
        // Apple answers the "+headphones" Atmos ask with a binaural AAC
        // rendition for Atmos songs, even when the catalogue lists an ALAC
        // lossless version. A lossless request therefore always asks for the
        // plain level so the song actually plays as ALAC.
        val lossless = base == "lossless" || base == "hires"
        val atmos = !lossless && DeviceCodecs.atmosWanted
        return if (atmos) "$base+headphones" else base
    }
}
