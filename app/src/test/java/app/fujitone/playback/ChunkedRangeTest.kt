package app.fujitone.playback

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ChunkedRangeTest {

    @Test
    fun parsesContentRangeWithTotal() {
        val range = ChunkedRange.parseContentRange("bytes 0-1048575/30000000")
        assertEquals(0L, range?.start)
        assertEquals(1_048_575L, range?.end)
        assertEquals(30_000_000L, range?.total)
    }

    @Test
    fun parsesContentRangeWithUnknownTotal() {
        val range = ChunkedRange.parseContentRange("bytes 100-199/*")
        assertEquals(100L, range?.start)
        assertEquals(199L, range?.end)
        assertNull(range?.total)
    }

    @Test
    fun rejectsMalformedContentRange() {
        assertNull(ChunkedRange.parseContentRange(null))
        assertNull(ChunkedRange.parseContentRange(""))
        assertNull(ChunkedRange.parseContentRange("items 0-10/100"))
        assertNull(ChunkedRange.parseContentRange("bytes nope/100"))
        assertNull(ChunkedRange.parseContentRange("bytes 10-5/100"))
        assertNull(ChunkedRange.parseContentRange("bytes 0-5/5"))
        assertNull(ChunkedRange.parseContentRange("bytes 0-5/x"))
    }

    @Test
    fun totalComesFromContentRangeFirst() {
        val headers = mapOf(
            "Content-Range" to listOf("bytes 0-99/5000"),
            "Content-Length" to listOf("100"),
        )
        assertEquals(5000L, ChunkedRange.totalFromHeaders(headers, 0L, 100L))
        assertEquals(5000L, ChunkedRange.totalFromHeaders(headers, 200L, 100L))
    }

    @Test
    fun totalFallsBackToContentLengthForAResponseFromZero() {
        val headers = mapOf("content-length" to listOf("12345"))
        assertEquals(12345L, ChunkedRange.totalFromHeaders(headers, 0L, 12_345L))
        assertNull(
            "a length without Content-Range says nothing at a non-zero start",
            ChunkedRange.totalFromHeaders(headers, 500L, 500L),
        )
    }

    @Test
    fun totalFallsBackToTheLengthOpenReturned() {
        assertEquals(4096L, ChunkedRange.totalFromHeaders(emptyMap(), 0L, 4096L))
        assertNull(ChunkedRange.totalFromHeaders(emptyMap(), 100L, 4096L))
        assertNull(ChunkedRange.totalFromHeaders(emptyMap(), 0L, -1L))
    }
}
