package app.fujitone.playback

import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.HttpDataSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

class StreamRetryPolicyTest {

    @Test
    fun permanentStatusesStopRetrying() {
        for (code in listOf(400, 404, 405, 410, 416, 451)) {
            assertTrue("$code should be permanent", StreamRetryPolicy.isPermanentStatus(code))
            assertFalse("$code is not transient", StreamRetryPolicy.isTransientStatus(code))
        }
    }

    @Test
    fun authStatusesAreNotPermanentAndTriggerRefreshPath() {
        for (code in listOf(401, 403)) {
            assertTrue("$code is auth", StreamRetryPolicy.isAuthStatus(code))
            assertFalse("$code is not permanent", StreamRetryPolicy.isPermanentStatus(code))
            assertFalse("$code is not transient-server", StreamRetryPolicy.isTransientStatus(code))
        }
    }

    @Test
    fun serverTroubleAndThrottlingAreTransient() {
        for (code in listOf(408, 429, 500, 502, 503, 504, 522)) {
            assertTrue("$code should be transient", StreamRetryPolicy.isTransientStatus(code))
            assertFalse("$code is not permanent", StreamRetryPolicy.isPermanentStatus(code))
        }
    }

    @Test
    fun backoffGrowsAndIsCapped() {
        assertEquals(1_000L, StreamRetryPolicy.retryDelayMs(1))
        assertEquals(2_000L, StreamRetryPolicy.retryDelayMs(2))
        assertEquals(4_000L, StreamRetryPolicy.retryDelayMs(3))
        assertEquals(8_000L, StreamRetryPolicy.retryDelayMs(4))
        assertEquals(8_000L, StreamRetryPolicy.retryDelayMs(5))
        assertEquals(1_000L, StreamRetryPolicy.retryDelayMs(0))
    }

    @Test
    fun connectionFailuresAreTransientButOthersAreNot() {
        assertTrue(StreamRetryPolicy.isTransientIo(IOException("connection reset")))
        assertTrue(
            StreamRetryPolicy.isTransientIo(IOException("wrapped", IOException("socket closed"))),
        )
        assertFalse(StreamRetryPolicy.isTransientIo(IllegalStateException("not io")))
        assertFalse(StreamRetryPolicy.isTransientIo(null))
    }

    @Test
    fun httpStatusIsFoundInTheCauseChain() {
        val http = invalidResponse(503)
        assertEquals(503, StreamRetryPolicy.httpStatus(http))
        assertEquals(503, StreamRetryPolicy.httpStatus(IOException("wrapped", http)))
        assertNull(StreamRetryPolicy.httpStatus(IOException("plain")))
        assertNull(StreamRetryPolicy.httpStatus(null))
        assertFalse(StreamRetryPolicy.isTransientIo(http))
    }

    @Test
    fun pcmErrorsAreClassifiedByTheirCoreCode() {
        for (code in listOf("quality", "no_account", "no_subscription", "session_expired", "unavailable", "closed")) {
            val error = PcmPlaybackException(code, "failed")
            assertTrue("$code should be permanent", StreamRetryPolicy.isPermanentPcmCode(code))
            assertFalse("$code is not transient", StreamRetryPolicy.isTransientIo(IOException("wrapped", error)))
            assertEquals(code, StreamRetryPolicy.pcmException(IOException("wrapped", error))?.pcmCode)
        }
        for (code in listOf("network", "timeout", "rate_limited", "interrupted", "playback")) {
            val error = PcmPlaybackException(code, "failed")
            assertFalse("$code should be retryable", StreamRetryPolicy.isPermanentPcmCode(code))
            assertTrue("$code should be transient", StreamRetryPolicy.isTransientIo(error))
        }
        assertNull(StreamRetryPolicy.pcmException(IOException("plain")))
        assertNull(StreamRetryPolicy.pcmException(null))
    }

    private fun invalidResponse(code: Int): HttpDataSource.InvalidResponseCodeException =
        HttpDataSource.InvalidResponseCodeException(
            code,
            "status $code",
            null,
            emptyMap(),
            dataSpecStub(),
            ByteArray(0),
        )

    /** Android's Uri is a stub in local unit tests, so DataSpec can't be built normally here. */
    private fun dataSpecStub(): DataSpec {
        val field = Class.forName("sun.misc.Unsafe").getDeclaredField("theUnsafe")
        field.isAccessible = true
        val unsafe = field.get(null)
        val allocate = unsafe.javaClass.getMethod("allocateInstance", Class::class.java)
        return allocate.invoke(unsafe, DataSpec::class.java) as DataSpec
    }
}
