package app.fujitone

import app.fujitone.data.model.Song
import app.fujitone.data.model.usesDeviceLikes
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DeviceSongTest {
    private fun song(id: String, uri: String?) = Song(
        videoId = id,
        title = "Song",
        artist = "Artist",
        thumbnailUrl = null,
        localUri = uri,
    )

    @Test
    fun `downloaded and streamed catalogue songs use account identity`() {
        assertFalse(song("abcdefghijk", null).usesDeviceLikes())
        assertFalse(song("abcdefghijk", "content://downloads/1").usesDeviceLikes())
        assertFalse(song("abcdefghijk", "file:///downloads/song.mp3").usesDeviceLikes())
    }

    @Test
    fun `external content and file songs use device identity`() {
        assertTrue(song("content://media/1", "content://media/1").usesDeviceLikes())
        assertTrue(song("file:///music/song.mp3", "file:///music/song.mp3").usesDeviceLikes())
        assertFalse(song("content://media/1", null).usesDeviceLikes())
    }

    @Test
    fun `signed out, an in-app download falls back to the device's likes`() {
        val download = song("abcdefghijk", "content://downloads/1")
        assertFalse(download.usesDeviceLikes(signedIn = true))
        assertTrue(download.usesDeviceLikes(signedIn = false))
        assertFalse(song("abcdefghijk", null).usesDeviceLikes(signedIn = false))
        assertTrue(song("content://media/1", "content://media/1").usesDeviceLikes(signedIn = true))
    }
}
