package app.fujitone.playback

import app.fujitone.data.CoreBridge
import app.fujitone.data.CoreBridgeRegistry
import app.fujitone.data.model.PlaybackSourceType
import app.fujitone.data.model.QueueTier
import app.fujitone.data.model.Song
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StationAutoplayTest {

    private class Bridge(private val responder: (String, String) -> String) : CoreBridge {
        val calls = mutableListOf<Pair<String, String>>()
        override fun signedIn(): Boolean = true
        override suspend fun call(method: String, argsJson: String): String {
            calls += method to argsJson
            return responder(method, argsJson)
        }
    }

    @After
    fun clearBridge() {
        CoreBridgeRegistry.install(null)
    }

    private fun stationSong(id: String = "s1", title: String = "Track") = Song(
        videoId = id,
        title = title,
        artist = "Artist",
        thumbnailUrl = null,
        radioName = "Mertcan's Station",
        playbackSource = "Mertcan's Station",
        playbackSourceType = PlaybackSourceType.STATION,
        playbackSourceId = "ra.u-1",
    )

    @Test
    fun stationIdOnlyComesFromStationEntries() {
        assertEquals("ra.u-1", stationIdFor(stationSong()))
        assertEquals("ra.u-1", stationIdFor(stationSong().copy(queueTier = QueueTier.AUTOPLAY)))
        assertNull(stationIdFor(stationSong().copy(playbackSourceType = PlaybackSourceType.SHARED_LINK)))
        assertNull(stationIdFor(stationSong().copy(playbackSourceId = " ")))
        assertNull(stationIdFor(Song(videoId = "s1", title = "Track", artist = "Artist", thumbnailUrl = null)))
    }

    @Test
    fun stationQueueAsksStationNextAndKeepsStationMode() = runBlocking {
        val bridge = Bridge { method, args ->
            assertEquals("stationNext", method)
            assertTrue("args=$args", args.contains("\"stationId\":\"ra.u-1\""))
            """
                {"songs":[
                  {"id":"taken","title":"Taken","artist":"Artist"},
                  {"id":"fresh1","title":"Fresh One","artist":"Artist"},
                  {"id":"fresh2","title":"Fresh Two","artist":"Other"}
                ]}
            """.trimIndent()
        }
        CoreBridgeRegistry.install(bridge)
        val existing = listOf(Song(videoId = "taken", title = "Taken", artist = "Artist", thumbnailUrl = null))
        val extra = loadAutoplayTracks(existing, stationSong(), limit = 5).getOrThrow()
        assertEquals(listOf("Fresh One", "Fresh Two"), extra.map { it.title })
        assertEquals(1, bridge.calls.size)
        extra.forEach { song ->
            assertEquals("Mertcan's Station", song.radioName)
            assertEquals("Mertcan's Station", song.playbackSource)
            assertEquals(PlaybackSourceType.STATION, song.playbackSourceType)
            assertEquals("ra.u-1", song.playbackSourceId)
            assertEquals(QueueTier.AUTOPLAY, song.queueTier)
        }
        assertTrue(extra.all { it.queueEntryId != null })
    }

    @Test
    fun stationQueueRetriesAnEmptyBatch() = runBlocking {
        var attempts = 0
        val bridge = Bridge { method, _ ->
            assertEquals("stationNext", method)
            attempts++
            if (attempts == 1) {
                """{"songs":[]}"""
            } else {
                """{"songs":[{"id":"fresh","title":"Fresh","artist":"Artist"}]}"""
            }
        }
        CoreBridgeRegistry.install(bridge)
        val extra = loadAutoplayTracks(emptyList(), stationSong(), limit = 5).getOrThrow()
        assertEquals(listOf("Fresh"), extra.map { it.title })
        assertEquals(2, bridge.calls.size)
    }

    @Test
    fun songRadioStillAsksRadioNotStationNext() = runBlocking {
        val bridge = Bridge { method, _ ->
            assertEquals("radio", method)
            """{"songs":[{"id":"related","title":"Related","artist":"Artist"}]}"""
        }
        CoreBridgeRegistry.install(bridge)
        val seed = Song(
            videoId = "seed",
            title = "Seed",
            artist = "Artist",
            thumbnailUrl = null,
            radioName = "Seed",
            playbackSourceType = PlaybackSourceType.SHARED_LINK,
            playbackSourceId = "seed",
        )
        val extra = loadAutoplayTracks(listOf(seed), seed, limit = 5).getOrThrow()
        assertEquals(listOf("Related"), extra.map { it.title })
        assertEquals(1, bridge.calls.size)
        assertEquals(PlaybackSourceType.SHARED_LINK, extra[0].playbackSourceType)
        assertEquals("seed", extra[0].playbackSourceId)
    }
}
