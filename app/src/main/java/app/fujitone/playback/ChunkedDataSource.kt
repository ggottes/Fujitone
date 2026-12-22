package app.fujitone.playback

import android.net.Uri
import app.fujitone.data.TrackLog
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.TransferListener
import java.io.InterruptedIOException

/**
 * Fetches a stream as a run of bounded ranges instead of one open-ended read.
 *
 * googlevideo paces a continuous response down to roughly playback speed:
 * ask for a whole track in one request and it arrives at about 15kB/s, barely
 * ahead of the rate it is being consumed at. Ask for the same bytes as bounded
 * ranges and each one is served at line rate — measured on the same track,
 * over the same connection, seconds apart:
 *
 * ```
 *   GET (unbounded)               15.5 kB/s
 *   Range: bytes=0-2097151         5.7 MB/s
 * ```
 *
 * That is the difference between a player that can build a buffer and one that
 * can only just keep up, and it is why a stall never recovers into a cushion:
 * there is no spare bandwidth to catch up with.
 *
 * [AudioCache] already fetches this way — it is why read-ahead can put a whole
 * track on disk in the time between songs. This puts the player's own reads on
 * the same footing, which matters for the track being listened to right now:
 * read-ahead deliberately never touches it (Media3 locks a cache entry to one
 * writer), so without this it is the one track that always streams throttled.
 *
 * The total size comes from the URL's `clen` query parameter when the source
 * carries one (googlevideo) and otherwise from the first bounded response's
 * `Content-Range`/`Content-Length` headers (the core's loopback stream bridge
 * serves a normal file with both). Keeping that length is what lets the
 * player show the duration and seek: every reopen at a new position is just
 * another bounded range. Only a server that reports no length at all is read
 * open-ended, and even that stays on the ranged path for everything else.
 *
 * Transparent to everything above it. [CacheDataSource][androidx.media3.datasource.cache.CacheDataSource]
 * sees one continuous stream of the length it asked for. Bounded requests are
 * split too, so no caller can exceed [PlayerClient.rangeBytesFor].
 */
@UnstableApi
class ChunkedDataSource(
    private val upstream: DataSource,
    private val chunkBytes: Long,
) : DataSource {

    private var baseSpec: DataSpec? = null
    private var position = 0L
    private var bytesRemaining = 0L
    private var chunkRemaining = 0L
    private var chunkOpen = false
    private var rangeBytes = chunkBytes

    /** Set only for a source that reported no length at all; read until EOF. */
    private var openEnded = false

    override fun addTransferListener(transferListener: TransferListener) {
        upstream.addTransferListener(transferListener)
    }

    override fun open(dataSpec: DataSpec): Long {
        baseSpec = dataSpec
        position = dataSpec.position
        rangeBytes = chunkBytes
        openEnded = false
        chunkRemaining = 0
        chunkOpen = false

        val hint = dataSpec.uri.getQueryParameter("clen")?.toLongOrNull()?.takeIf { it > 0 }
        if (hint != null) {
            val end = if (dataSpec.length == C.LENGTH_UNSET.toLong()) {
                hint
            } else {
                minOf(hint, position + dataSpec.length)
            }
            bytesRemaining = (end - position).coerceAtLeast(0L)
            if (bytesRemaining > 0) openChunk()
            return bytesRemaining
        }

        // No `clen`: probe with the first bounded range and learn the total
        // from the response headers. This is the path every Apple Music stream
        // through the core bridge takes.
        val probeLength = if (dataSpec.length == C.LENGTH_UNSET.toLong()) {
            chunkBytes
        } else {
            minOf(chunkBytes, dataSpec.length)
        }
        if (probeLength <= 0) {
            bytesRemaining = 0L
            return 0L
        }
        val probe = dataSpec.buildUpon()
            .setPosition(position)
            .setLength(probeLength)
            .build()
        val returned = try {
            upstream.open(probe)
        } catch (e: Exception) {
            logOpenFailure(probe, e)
            throw e
        }
        chunkOpen = true
        val total = ChunkedRange.totalFromHeaders(upstream.responseHeaders, position, returned)
        if (total == null || total < 0) {
            openEnded = true
            bytesRemaining = C.LENGTH_UNSET.toLong()
            chunkRemaining = C.LENGTH_UNSET.toLong()
            TrackLog.d(
                TAG,
                "stream from ${hostOf(probe.uri)} reported no length; reading open-ended",
            )
            return C.LENGTH_UNSET.toLong()
        }
        val end = if (dataSpec.length == C.LENGTH_UNSET.toLong()) {
            total
        } else {
            minOf(total, position + dataSpec.length)
        }
        bytesRemaining = (end - position).coerceAtLeast(0L)
        if (bytesRemaining == 0L) {
            closeChunk()
            return 0L
        }
        chunkRemaining = minOf(probeLength, bytesRemaining)
        return bytesRemaining
    }

    private fun openChunk() {
        val length = minOf(rangeBytes, bytesRemaining)
        val spec = requireNotNull(baseSpec).buildUpon()
            .setPosition(position)
            .setLength(length)
            .build()
        try {
            upstream.open(spec)
        } catch (e: Exception) {
            logOpenFailure(spec, e)
            throw e
        }
        chunkRemaining = length
        chunkOpen = true
    }

    private fun logOpenFailure(spec: DataSpec, e: Exception) {
        if (e is InterruptedIOException) return
        // Which server refused the range is the first thing worth knowing when
        // it surfaces as a playback error. `host` is null only when the URL was
        // too broken to parse, so name the string itself rather than "null".
        val who = hostOf(spec.uri)
        TrackLog.w(
            TAG,
            "stream request at ${spec.position} (${spec.length} bytes) refused by $who: ${e.message}",
        )
    }

    private fun hostOf(uri: Uri): String = uri.host ?: uri.toString().take(120)

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        if (openEnded) {
            val read = upstream.read(buffer, offset, length)
            if (read != C.RESULT_END_OF_INPUT) position += read
            return read
        }
        if (bytesRemaining == 0L) return C.RESULT_END_OF_INPUT

        // A range that ends early is re-opened for the part that didn't
        // arrive, which is also how the step to the next range happens. The
        // attempt limit is what stops a server that has decided to send
        // nothing from spinning here forever.
        repeat(MAX_EMPTY_RANGES) {
            if (chunkRemaining == 0L) {
                closeChunk()
                openChunk()
            }
            val want = minOf(length.toLong(), chunkRemaining).toInt()
            val read = upstream.read(buffer, offset, want)
            if (read != C.RESULT_END_OF_INPUT) {
                position += read
                chunkRemaining -= read
                bytesRemaining -= read
                return read
            }
            chunkRemaining = 0L
        }
        return C.RESULT_END_OF_INPUT
    }

    private fun closeChunk() {
        if (chunkOpen) {
            upstream.close()
            chunkOpen = false
        }
    }

    override fun getUri(): Uri? = upstream.uri ?: baseSpec?.uri

    override fun getResponseHeaders(): Map<String, List<String>> = upstream.responseHeaders

    override fun close() {
        closeChunk()
        baseSpec = null
        bytesRemaining = 0L
        chunkRemaining = 0L
        openEnded = false
    }

    private companion object {
        const val TAG = "FujitoneStream"

        /** Enough to ride out a truncated range, not enough to hang on a dead one. */
        const val MAX_EMPTY_RANGES = 3
    }

    /** Wraps [upstream]'s sources so everything opened through it is ranged. */
    class Factory(
        private val upstream: DataSource.Factory,
        private val chunkBytes: Long,
    ) : DataSource.Factory {
        override fun createDataSource(): DataSource =
            ChunkedDataSource(upstream.createDataSource(), chunkBytes)
    }
}

/**
 * Reading a stream's total length out of the first ranged response's headers.
 * Pure so the decision can be unit tested without a real network stack.
 */
internal object ChunkedRange {

    data class ContentRange(val start: Long, val end: Long, val total: Long?)

    /** Parses `bytes <start>-<end>/<total|*>`; null when the header is absent or malformed. */
    fun parseContentRange(value: String?): ContentRange? {
        val text = value?.trim() ?: return null
        if (!text.startsWith("bytes ", ignoreCase = true)) return null
        val rest = text.substring(6).trim()
        val slash = rest.indexOf('/')
        if (slash <= 0) return null
        val rangePart = rest.substring(0, slash).trim()
        val totalPart = rest.substring(slash + 1).trim()
        val dash = rangePart.indexOf('-')
        if (dash <= 0) return null
        val start = rangePart.substring(0, dash).trim().toLongOrNull() ?: return null
        val end = rangePart.substring(dash + 1).trim().toLongOrNull() ?: return null
        if (start < 0 || end < start) return null
        val total = if (totalPart == "*") {
            null
        } else {
            val parsed = totalPart.toLongOrNull() ?: return null
            if (parsed <= end) return null
            parsed
        }
        return ContentRange(start, end, total)
    }

    fun header(headers: Map<String, List<String>>, name: String): String? =
        headers.entries.firstOrNull { it.key.equals(name, ignoreCase = true) }?.value?.firstOrNull()

    /**
     * The resource's full length implied by [headers] for a request starting at
     * [requestedStart] whose `open` returned [returnedLength]; null when the
     * response says nothing trustworthy about it.
     */
    fun totalFromHeaders(headers: Map<String, List<String>>, requestedStart: Long, returnedLength: Long): Long? {
        parseContentRange(header(headers, "Content-Range"))?.total?.let { return it }
        val length = header(headers, "Content-Length")?.toLongOrNull()
            ?: returnedLength.takeIf { it >= 0 }
            ?: return null
        if (length < 0) return null
        // A response without Content-Range can only be read as the whole
        // resource when it starts at byte zero; at any other start the server
        // ignored the range and its Content-Length describes something else.
        return length.takeIf { requestedStart == 0L }
    }
}
