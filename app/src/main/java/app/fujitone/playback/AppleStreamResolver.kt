package app.fujitone.playback

import android.net.Uri
import androidx.media3.datasource.DataSpec
import app.fujitone.data.AppleRepository
import app.fujitone.data.DeviceCodecs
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
        var resolved = dataSpec.withUri(Uri.parse(target.url))
        if (target.headers.isNotEmpty()) resolved = resolved.withRequestHeaders(target.headers)
        return resolved
    }

    /** The Apple quality string for the connection and settings in hand. */
    fun quality(): String {
        val base = when (AppSettings.effectiveAudioQuality) {
            AudioQuality.LOW, AudioQuality.MEDIUM -> "efficient"
            AudioQuality.HIGH -> "high"
            AudioQuality.LOSSLESS -> "lossless"
        }
        val atmos = base == "lossless" && AppSettings.dolbyAtmos.value && DeviceCodecs.playsDolbyAtmos
        return if (atmos) "lossless+headphones" else base
    }
}
