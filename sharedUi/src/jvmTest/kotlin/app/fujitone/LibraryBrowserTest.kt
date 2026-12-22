package app.fujitone

import app.fujitone.data.model.ShelfItem
import app.fujitone.data.settings.LibrarySort
import app.fujitone.ui.screens.LibraryDownloads
import app.fujitone.ui.screens.LibraryFilter
import app.fujitone.ui.screens.LibrarySectionKind
import app.fujitone.ui.screens.applyPin
import app.fujitone.ui.screens.filterDownloads
import app.fujitone.ui.screens.filterLibraryItems
import app.fujitone.ui.screens.hasFavoritesFilter
import app.fujitone.ui.screens.isItemPinned
import app.fujitone.ui.screens.isPaged
import app.fujitone.ui.screens.isRemotePaged
import app.fujitone.ui.screens.libraryItemKey
import app.fujitone.ui.screens.librarySortParam
import app.fujitone.ui.screens.markPinned
import app.fujitone.ui.screens.mergeLibraryItems
import app.fujitone.ui.screens.sortLibraryItems
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The pure rules behind the iOS 27 Library: chips, sorting, paging and optimistic pins. */
class LibraryBrowserTest {

    private fun item(
        title: String,
        subtitle: String = "",
        libraryId: String = "",
        browseId: String? = null,
        videoId: String? = null,
        pinned: Boolean = false,
    ) = ShelfItem(
        title = title,
        subtitle = subtitle,
        thumbnailUrl = null,
        videoId = videoId,
        browseId = browseId,
        libraryId = libraryId,
        pinned = pinned,
    )

    @Test
    fun `only the four collection chips are paged remote kinds`() {
        assertFalse(LibraryFilter.ALL.isPaged)
        assertFalse(LibraryFilter.DOWNLOADS.isPaged)
        assertTrue(LibraryFilter.PLAYLISTS.isPaged)
        assertTrue(LibraryFilter.ALBUMS.isPaged)
        assertTrue(LibraryFilter.ARTISTS.isPaged)
        assertTrue(LibraryFilter.SONGS.isPaged)
        assertEquals("albums", LibraryFilter.ALBUMS.kind)
    }

    @Test
    fun `sort enum maps to the core's sort keys`() {
        assertEquals("-dateAdded", librarySortParam(LibrarySort.DEFAULT))
        assertEquals("name", librarySortParam(LibrarySort.TITLE_ASC))
        assertEquals("-name", librarySortParam(LibrarySort.TITLE_DESC))
        assertEquals("artist", librarySortParam(LibrarySort.ARTIST_ASC))
        assertEquals("-artist", librarySortParam(LibrarySort.ARTIST_DESC))
    }

    @Test
    fun `item keys prefer the library id`() {
        assertEquals("l.1", libraryItemKey(item("A", libraryId = "l.1", browseId = "am:album:1")))
        assertEquals("am:album:1", libraryItemKey(item("A", browseId = "am:album:1")))
        assertEquals("s1", libraryItemKey(item("A", videoId = "s1")))
        assertEquals("A", libraryItemKey(item("A")))
    }

    @Test
    fun `merging pages drops duplicates while keeping order`() {
        val first = listOf(item("A", libraryId = "l.1"), item("B", libraryId = "l.2"))
        val second = listOf(item("B", libraryId = "l.2"), item("C", libraryId = "l.3"))
        val merged = mergeLibraryItems(first, second)
        assertEquals(listOf("l.1", "l.2", "l.3"), merged.map { it.libraryId })
        assertEquals(first, mergeLibraryItems(first, emptyList()))
    }

    @Test
    fun `pinning puts an item first and unpinning removes it`() {
        val a = item("A", libraryId = "l.1", pinned = true)
        val b = item("B", libraryId = "l.2")
        val pins = listOf(a)
        val pinned = applyPin(pins, b, true)
        assertEquals(listOf("l.2", "l.1"), pinned.map { it.libraryId })
        assertTrue(pinned.first().pinned)
        assertEquals(listOf("l.1"), applyPin(pinned, b, false).map { it.libraryId })
        // An item with no library id cannot be pinned.
        assertEquals(pins, applyPin(pins, item("No id"), true))
    }

    @Test
    fun `live pins win over a row's own flag`() {
        val row = item("Album", libraryId = "l.1", pinned = false)
        assertFalse(isItemPinned(row, emptyList()))
        assertTrue(isItemPinned(row, listOf(item("Album", libraryId = "l.1", pinned = true))))
        // Without a library id the row's flag is the only answer.
        assertTrue(isItemPinned(item("Old", pinned = true), emptyList()))
    }

    @Test
    fun `markPinned flips only the matching row`() {
        val rows = listOf(item("A", libraryId = "l.1"), item("B", libraryId = "l.2"))
        val marked = markPinned(rows, "l.2", true)
        assertFalse(marked[0].pinned)
        assertTrue(marked[1].pinned)
        assertEquals(rows, markPinned(rows, "", true))
    }

    @Test
    fun `local search matches title and subtitle ignoring case`() {
        val rows = listOf(item("Kind of Blue", subtitle = "Miles Davis"), item("Abbey Road", subtitle = "The Beatles"))
        assertEquals(listOf("Abbey Road"), filterLibraryItems(rows, "  beatles ").map { it.title })
        assertEquals(rows, filterLibraryItems(rows, "   "))
    }

    @Test
    fun `downloads split into sub-sections and filter together`() {
        val album = item("Album", libraryId = "l.1")
        val playlist = item("Mix", libraryId = "l.2")
        val song = item("Song", libraryId = "l.3")
        val downloads = LibraryDownloads(albums = listOf(album), playlists = listOf(playlist), songs = listOf(song))
        assertFalse(downloads.isEmpty)
        assertTrue(LibraryDownloads().isEmpty)
        val filtered = filterDownloads(downloads, "mix")
        assertTrue(filtered.albums.isEmpty())
        assertEquals(listOf("Mix"), filtered.playlists.map { it.title })
        assertTrue(filtered.songs.isEmpty())
        assertTrue(LibrarySectionKind.ALBUMS.isRemotePaged)
        assertTrue(LibrarySectionKind.ALBUMS.hasFavoritesFilter)
        assertFalse(LibrarySectionKind.PLAYLISTS.hasFavoritesFilter)
        assertFalse(LibrarySectionKind.DOWNLOADS.isRemotePaged)
        assertFalse(LibrarySectionKind.LOCAL_FILES.isRemotePaged)
    }

    @Test
    fun `local sort orders by title and artist`() {
        val rows = listOf(
            item("Zebra", subtitle = "Alpha"),
            item("Apple", subtitle = "Zulu"),
            item("Mango", subtitle = "Beta"),
        )
        assertEquals(listOf("Apple", "Mango", "Zebra"), sortLibraryItems(rows, LibrarySort.TITLE_ASC).map { it.title })
        assertEquals(listOf("Zebra", "Mango", "Apple"), sortLibraryItems(rows, LibrarySort.TITLE_DESC).map { it.title })
        assertEquals(listOf("Zebra", "Mango", "Apple"), sortLibraryItems(rows, LibrarySort.ARTIST_ASC).map { it.title })
        assertEquals(listOf("Apple", "Mango", "Zebra"), sortLibraryItems(rows, LibrarySort.ARTIST_DESC).map { it.title })
        assertEquals(rows, sortLibraryItems(rows, LibrarySort.DEFAULT))
    }
}
