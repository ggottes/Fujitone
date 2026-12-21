package app.fujitone.data

import java.util.Locale

/**
 * What a stream is about to hand the decoder, as far as the service will say.
 *
 * Every field is nullable because most of them are genuinely unknown until the
 * bytes arrive. Nothing here is inferred — a null means "not stated", and the
 * player reports the decoder's own numbers over these once it has them.
 */
data class StreamFormat(
    /** Container/codec as the service names it, lowercased: `alac`, `aac`, `mp3`. */
    val codec: String? = null,
    val kbps: Int? = null,
    val sampleRateHz: Int? = null,
    val bitDepth: Int? = null,
    /** True when [kbps] was filled in from the tier asked for rather than stated. */
    val kbpsInferred: Boolean = false,
) {
    /** Whether this is a bit-exact copy of the master. */
    val isLossless: Boolean?
        get() = codec?.let { it in LOSSLESS_CODECS }

    /** Dolby Atmos carried in E-AC-3 JOC. This is immersive, but not lossless. */
    val isDolbyAtmos: Boolean
        get() = codec in DOLBY_ATMOS_CODECS

    /** "24-bit · 192 kHz", "ALAC", "320 kbps" — whichever parts are known. */
    val summary: String
        get() = if (isDolbyAtmos) "Dolby Atmos" else listOfNotNull(
            codec?.uppercase(Locale.ROOT),
            bitDepth?.let { "$it-bit" },
            sampleRateHz?.let { "${"%.1f".format(Locale.ROOT, it / 1000f).removeSuffix(".0")} kHz" },
            kbps?.takeIf { isLossless != true }?.let { "$it kbps" },
        ).joinToString(" · ").ifEmpty { "Unknown format" }

    private companion object {
        val LOSSLESS_CODECS = setOf("flac", "alac", "wav", "aiff", "ape", "wv", "dsf", "dff")
        val DOLBY_ATMOS_CODECS = setOf("eac3-joc", "ec3-joc", "dolby-atmos")
    }
}
