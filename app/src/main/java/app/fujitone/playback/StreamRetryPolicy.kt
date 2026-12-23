package app.fujitone.playback

import androidx.media3.common.ParserException
import androidx.media3.datasource.HttpDataSource
import java.io.IOException

/**
 * Retry rules for the player's load error policy, kept pure so they can be
 * unit tested without an ExoPlayer.
 *
 * The shape is the one Faz 1 asks for: an expired signed URL (401/403) gets
 * one stream-target refresh and a retry; an answer the server will keep giving
 * (most 4xx) is permanent and stops at once instead of looping; server errors
 * (5xx, 408, 429) and connection-level failures are retried with a growing
 * backoff.
 */
internal object StreamRetryPolicy {

    /** Total attempts Media3 may make for one load before handing it to service recovery. */
    const val MAX_RETRIES = 5

    private const val BASE_DELAY_MS = 1_000L
    private const val MAX_DELAY_MS = 8_000L
    private const val CAUSE_DEPTH = 8

    /** HTTP status hiding anywhere in [error]'s cause chain, or null. */
    fun httpStatus(error: Throwable?): Int? {
        var current: Throwable? = error
        var depth = 0
        while (current != null && depth < CAUSE_DEPTH) {
            if (current is HttpDataSource.InvalidResponseCodeException) return current.responseCode
            current = current.cause
            depth++
        }
        return null
    }

    /** The stream URL has expired or was rejected; refresh it once and retry. */
    fun isAuthStatus(code: Int): Boolean = code == HttpStatusCode.UNAUTHORIZED || code == HttpStatusCode.FORBIDDEN

    /** An answer that retrying the same request cannot change. */
    fun isPermanentStatus(code: Int): Boolean =
        code in 400..499 && !isAuthStatus(code) && code != HttpStatusCode.REQUEST_TIMEOUT && code != HttpStatusCode.TOO_MANY_REQUESTS

    /** Temporary server-side trouble worth another attempt. */
    fun isTransientStatus(code: Int): Boolean =
        code in 500..599 || code == HttpStatusCode.REQUEST_TIMEOUT || code == HttpStatusCode.TOO_MANY_REQUESTS

    /** Growing backoff: 1s, 2s, 4s, 8s, then 8s. [errorCount] is Media3's 1-based attempt count. */
    fun retryDelayMs(errorCount: Int): Long {
        val shift = (errorCount.coerceAtLeast(1) - 1).coerceIn(0, 4)
        return minOf(BASE_DELAY_MS shl shift, MAX_DELAY_MS)
    }

    /**
     * Whether [error] is a connection-level failure worth retrying: an
     * IOException that is neither an HTTP status answer nor a parser
     * rejection of the bytes themselves.
     */
    fun isTransientIo(error: Throwable?): Boolean {
        // A PCM failure wrapped in an IOException must be classified by its
        // core code, not by the plain IOException around it.
        pcmException(error)?.let { return isTransientPcmCode(it.pcmCode) }
        var current: Throwable? = error
        var depth = 0
        while (current != null && depth < CAUSE_DEPTH) {
            if (current is ParserException) return false
            if (current is HttpDataSource.InvalidResponseCodeException) return false
            if (current is IOException) return true
            current = current.cause
            depth++
        }
        return false
    }

    /** The PCM engine failure hiding anywhere in [error]'s cause chain, or null. */
    fun pcmException(error: Throwable?): PcmPlaybackException? {
        var current: Throwable? = error
        var depth = 0
        while (current != null && depth < CAUSE_DEPTH) {
            if (current is PcmPlaybackException) return current
            current = current.cause
            depth++
        }
        return null
    }

    /** A PCM failure that retrying the same ask cannot fix. */
    fun isPermanentPcmCode(code: String?): Boolean = when (code) {
        "quality",
        "no_account",
        "no_subscription",
        "unavailable",
        "song_id",
        "credentials",
        "auth_failed",
        "session_expired",
        "closed",
        -> true
        else -> false
    }

    /** A PCM failure that should be retried (usually with backoff). */
    fun isTransientPcmCode(code: String?): Boolean = !isPermanentPcmCode(code)
}

/** The few HTTP status codes the retry rules name. */
internal object HttpStatusCode {
    const val BAD_REQUEST = 400
    const val UNAUTHORIZED = 401
    const val FORBIDDEN = 403
    const val NOT_FOUND = 404
    const val REQUEST_TIMEOUT = 408
    const val GONE = 410
    const val TOO_MANY_REQUESTS = 429
}
