package app.fujitone.data

import android.content.Context
import android.media.MediaCodecList
import androidx.media3.common.Format
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.audio.AudioCapabilities
import androidx.media3.exoplayer.mediacodec.MediaCodecUtil
import app.fujitone.data.settings.AppSettings
import app.fujitone.data.settings.AtmosMode
import app.fujitone.playback.AudioOutputStatus
import app.fujitone.playback.AudioRouting
import app.fujitone.playback.audio.bitperfect.BitPerfectOutput
import java.util.Locale

/**
 * What this particular phone can actually do with **Dolby Atmos**.
 *
 * ## Where the audio is actually decoded
 *
 * Finite Apple tracks play through the Go PCM engine, whose E-AC-3/JOC decoder
 * and render pipeline are compiled into `fujitone-core` and therefore exist on
 * every device. That is the primary capability now: [softwareDecoder] and
 * [renderPipeline] are constants of the build, not of the vendor image. The
 * engine renders a JOC stream to binaural stereo for headphones, to a stereo
 * Lo/Ro downmix, or to discrete multichannel output (up to 8 channels) when the
 * route can take it, with a plain E-AC-3 fallback when spatial metadata or the
 * sample rate is not usable.
 *
 * ## Hardware decode and passthrough
 *
 * The old route handed `audio/eac3-joc` straight to MediaCodec, which is
 * licensed and ships with the *vendor* image rather than with Android. That
 * answer is still useful as diagnostics ([hardwareDecoder]): a vendor decoder
 * is what Android's own renderer would find, and [passthroughSupported] asks
 * the current audio route whether it can receive the bitstream over HDMI/USB
 * to a receiver. Passthrough is route-dependent (it changes the moment
 * headphones are plugged in), so it is queried live and never cached.
 *
 * [playsDolbyAtmos] is the single verdict every caller reads: true when the
 * software decoder and render pipeline are present (always in this build) or
 * when the current route supports passthrough. The [forced] seam lets a test
 * or a diagnostic stand in for a device without support.
 *
 * ## Explaining a refusal
 *
 * When [playsDolbyAtmos] is false, [unavailableReason] says which leg is
 * missing rather than leaving the greyed-out option unexplained. Streaming
 * also refuses Atmos for reasons that are not codec related: bit-perfect output
 * is stereo-only and bypasses the mixer, and the listener may have switched
 * Atmos off. [atmosRefusal] names those for the log.
 */
object DeviceCodecs {

    private const val TAG = "Fujitone"

    /** E-AC-3 JOC, and the plain E-AC-3 core it degrades to. */
    private val DOLBY_MIMES = listOf("audio/eac3-joc", "audio/eac3")

    @Volatile
    private var probed: Boolean? = null

    /**
     * Test seam, and the field override of last resort. `true`/`false` replaces
     * the capability verdict so a caller can stand in for a device without
     * support.
     */
    @Volatile
    internal var forced: Boolean? = null

    /** The Go PCM engine's E-AC-3/JOC decoder is part of this build. */
    val softwareDecoder: Boolean = true

    /** The Go PCM engine can render EC-3 to binaural, downmix or multichannel. */
    val renderPipeline: Boolean = true

    /**
     * Whether a vendor E-AC-3 decoder exists on this device, by the same
     * Media3 query the renderer would use, with the platform codec list as a
     * fallback. Answered once per process.
     */
    val hardwareDecoder: Boolean
        get() = probed ?: probe().also { probed = it }

    /**
     * Whether the *current* output route accepts an E-AC-3 JOC bitstream for
     * passthrough (HDMI or a capable USB interface). Queried live because the
     * answer changes with the route. False when there is no Android context
     * (unit tests) or the query fails.
     */
    val passthroughSupported: Boolean
        get() {
            val context = AppSettings.appContext ?: return false
            return runCatching { probePassthrough(context) }
                .onFailure { TrackLog.w(TAG, "Dolby Atmos passthrough probe failed — ${it.message}") }
                .getOrDefault(false)
        }

    /**
     * Whether this device can play Dolby Atmos (E-AC-3/JOC) at all: the Go
     * decoder + render pipeline, or bitstream passthrough on the active route.
     */
    val playsDolbyAtmos: Boolean
        get() = forced ?: ((softwareDecoder && renderPipeline) || passthroughSupported)

    /** Why [playsDolbyAtmos] is false, or null when Atmos is available. */
    fun unavailableReason(): String? {
        if (playsDolbyAtmos) return null
        if (!softwareDecoder) return "the E-AC-3 decoder is not in this build"
        if (!renderPipeline) return "the PCM render pipeline is not in this build"
        if (!passthroughSupported) return "no E-AC-3 decoder and no passthrough-capable output route"
        return "Dolby Atmos support is disabled on this device"
    }

    /**
     * Whether sources should be asked for Dolby Atmos at all: the device can
     * play it, the listener has it on, and no bit-perfect output is ready to
     * take the music. Bit-perfect output carries stereo PCM only and bypasses
     * the mixer where Atmos is rendered, so the stereo lossless version plays
     * bit-perfect instead.
     */
    val atmosWanted: Boolean
        get() = atmosModeAllowed && !BitPerfectOutput.ready.value

    /**
     * Whether the chosen [AtmosMode] can be honoured by this phone at all.
     * Binaural and downmix are stereo AAC renders handled anywhere; the native
     * E-AC-3/JOC mode needs [playsDolbyAtmos].
     */
    private val atmosModeAllowed: Boolean
        get() {
            val mode = AppSettings.atmosMode.value
            return mode != AtmosMode.OFF && (mode != AtmosMode.DOLBY_ATMOS || playsDolbyAtmos)
        }

    /** Why [atmosWanted] is false, for logs. */
    fun atmosRefusal(): String = when {
        BitPerfectOutput.ready.value -> "which bit-perfect output cannot carry"
        AppSettings.atmosMode.value == AtmosMode.OFF -> "which is switched off in Settings"
        AppSettings.atmosMode.value == AtmosMode.DOLBY_ATMOS && !playsDolbyAtmos ->
            "which this device cannot play: ${unavailableReason() ?: "unknown reason"}"
        else -> "which is switched off in Settings"
    }

    /**
     * Whether the active output route can take more than two channels, so a
     * multichannel PCM render would be heard as discrete channels rather than
     * folded by the mixer. Cached per route snapshot; re-probed when the route
     * changes. False without an Android context.
     */
    val surroundOutputSupported: Boolean
        get() {
            val context = AppSettings.appContext ?: return false
            val snapshot = AudioOutputStatus.current.value
            val key = "${snapshot.routeKind}:${snapshot.activeDeviceId}:${snapshot.deviceName}:${snapshot.isUsb}"
            surroundCache?.let { if (it.first == key) return it.second }
            val supported = runCatching {
                AudioCapabilities.getCapabilities(context).maxChannelCount > 2
            }.getOrElse { false }
            surroundCache = key to supported
            return supported
        }

    /** True when the route is headphone-shaped (wired or Bluetooth). */
    val headphonesRoute: Boolean
        get() {
            val kind = AudioOutputStatus.current.value.routeKind
            return kind == AudioRouting.Kind.WIRED || kind == AudioRouting.Kind.BLUETOOTH
        }

    @Volatile
    private var surroundCache: Pair<String, Boolean>? = null

    @UnstableApi
    private fun probePassthrough(context: Context): Boolean {
        val format = Format.Builder()
            .setSampleMimeType("audio/eac3-joc")
            .setChannelCount(6)
            .setSampleRate(48_000)
            .build()
        return AudioCapabilities.getCapabilities(context).isPassthroughPlaybackSupported(format)
            .also { TrackLog.d(TAG, "Dolby Atmos passthrough on this route: $it") }
    }

    /**
     * Yes on anything that cannot be established, as the hardware probe did
     * before: the cost of guessing "no" on a capable device is losing a tier it
     * pays for, while guessing "yes" keeps the old behaviour.
     */
    private fun probe(): Boolean {
        val viaMedia3 = media3Decoders()
        if (viaMedia3 != null) {
            TrackLog.d(TAG, "Dolby Atmos decoders (Media3): ${viaMedia3.ifEmpty { "none" }}")
            return viaMedia3.isNotEmpty()
        }
        return runCatching {
            MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.filter { info ->
                !info.isEncoder && info.supportedTypes.any {
                    it.lowercase(Locale.ROOT) in DOLBY_MIMES
                }
            }.map { it.name }
        }.onSuccess {
            TrackLog.d(TAG, "Dolby Atmos decoders (platform): ${it.ifEmpty { "none" }}")
        }.map {
            it.isNotEmpty()
        }.getOrElse {
            TrackLog.w(TAG, "could not read the codec list; assuming a hardware Dolby Atmos decoder exists — ${it.message}")
            true
        }
    }

    /**
     * The decoders Media3 itself would offer the renderer for an Atmos stream,
     * by name, or null if the query failed.
     */
    @UnstableApi
    private fun media3Decoders(): List<String>? = runCatching {
        DOLBY_MIMES.flatMap { MediaCodecUtil.getDecoderInfos(it, false, false) }
            .map { it.name }
            .distinct()
    }.getOrElse {
        TrackLog.w(TAG, "Media3 could not enumerate Dolby decoders — ${it.message}")
        null
    }
}
