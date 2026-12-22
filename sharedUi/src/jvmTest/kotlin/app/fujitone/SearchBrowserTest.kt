package app.fujitone

import app.fujitone.data.model.BrowseItem
import app.fujitone.data.model.BrowseType
import app.fujitone.data.model.HomeShelf
import app.fujitone.data.model.SearchFilter
import app.fujitone.data.model.SearchResult
import app.fujitone.data.model.ShelfItem
import app.fujitone.data.model.Song
import app.fujitone.ui.screens.SearchLandingMode
import app.fujitone.ui.screens.searchBrowseSections
import app.fujitone.ui.screens.searchCategoryShelf
import app.fujitone.ui.screens.searchDiscoverMatches
import app.fujitone.ui.screens.searchFilterFor
import app.fujitone.ui.screens.searchLandingMode
import app.fujitone.ui.screens.searchLandingShelvesOrdered
import app.fujitone.ui.screens.searchShowsLanding
import app.fujitone.ui.screens.searchSongTracks
import app.fujitone.ui.screens.searchTopResult
import app.fujitone.ui.screens.searchTypeFilters
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The pure rules behind the iOS 27 search page: chips, top result and its shelves. */
class SearchBrowserTest {

    private fun song(id: String, title: String = id) =
        Song(videoId = id, title = title, artist = "Artist", thumbnailUrl = null, fromAutoplay = false)

    private fun browse(id: String, type: BrowseType, title: String = id) = SearchResult.Browse(
        BrowseItem(browseId = id, title = title, subtitle = "", thumbnailUrl = null, type = type),
    )

    @Test
    fun `type chips lead with All and leave Library and Videos out`() {
        assertEquals(
            listOf(
                SearchFilter.ALL,
                SearchFilter.SONGS,
                SearchFilter.ALBUMS,
                SearchFilter.ARTISTS,
                SearchFilter.PLAYLISTS,
            ),
            searchTypeFilters,
        )
        assertFalse(SearchFilter.LIBRARY in searchTypeFilters)
        assertFalse(SearchFilter.VIDEOS in searchTypeFilters)
    }

    @Test
    fun `the landing shows only while the field is empty and nothing is being typed or shown`() {
        assertTrue(searchShowsLanding("", hasResults = false, suggesting = false))
        assertTrue(searchShowsLanding("   ", hasResults = false, suggesting = false))
        assertFalse(searchShowsLanding("beatles", hasResults = false, suggesting = false))
        assertFalse(searchShowsLanding("", hasResults = true, suggesting = false))
        assertFalse(searchShowsLanding("", hasResults = false, suggesting = true))
    }

    @Test
    fun `the empty query shows categories until the field is tapped with history`() {
        assertEquals(SearchLandingMode.LANDING, searchLandingMode("", focused = false, hasHistory = true))
        assertEquals(SearchLandingMode.LANDING, searchLandingMode("", focused = true, hasHistory = false))
        assertEquals(SearchLandingMode.RECENTS, searchLandingMode("", focused = true, hasHistory = true))
        assertEquals(SearchLandingMode.TYPING, searchLandingMode("pop", focused = true, hasHistory = true))
        assertEquals(SearchLandingMode.TYPING, searchLandingMode("pop", focused = false, hasHistory = false))
    }

    @Test
    fun `category tiles lead the landing shelves`() {
        val categories = HomeShelf(title = "Browse Categories", items = emptyList(), style = "brick")
        val discover = HomeShelf(title = "Discover", items = emptyList(), style = "square")
        val landing = listOf(discover, categories)
        assertEquals(categories, searchCategoryShelf(landing))
        assertEquals(listOf(categories, discover), searchLandingShelvesOrdered(landing))
        val brickOnly = HomeShelf(title = "Genres", items = emptyList(), style = "Brick")
        assertEquals(brickOnly, searchCategoryShelf(listOf(brickOnly)))
        assertNull(searchCategoryShelf(listOf(discover)))
        assertEquals(listOf(discover), searchLandingShelvesOrdered(listOf(discover)))
    }

    @Test
    fun `top result prefers the promoted track and falls back to the first row`() {
        val promoted = SearchResult.TopTrack(song("s1"))
        val rows = listOf(promoted, SearchResult.Track(song("s2")), browse("am:artist:1", BrowseType.ARTIST))
        assertEquals(promoted, searchTopResult(rows))
        val onlyArtist = listOf(browse("am:artist:1", BrowseType.ARTIST))
        assertEquals(onlyArtist.first(), searchTopResult(onlyArtist))
        assertNull(searchTopResult(emptyList()))
    }

    @Test
    fun `discover cards related to the term sit below the results`() {
        fun card(title: String, subtitle: String = "") = ShelfItem(
            title = title,
            subtitle = subtitle,
            thumbnailUrl = null,
            videoId = null,
            browseId = "am:playlist:$title",
        )
        val landing = listOf(
            HomeShelf(
                title = "Browse Categories",
                items = listOf(card("Pop"), card("Hip-Hop"), card("Rock")),
                style = "brick",
            ),
            HomeShelf(
                title = "Discover",
                items = listOf(card("Pop Essentials", "The biggest pop hits"), card("Jazz")),
                style = "square",
            ),
        )
        val matches = searchDiscoverMatches(landing, "pop")
        assertTrue(matches != null)
        assertEquals("Discover", matches!!.title)
        assertEquals(listOf("Pop", "Pop Essentials"), matches.items.map { it.title })
        assertNull(searchDiscoverMatches(landing, "zz"))
        assertNull(searchDiscoverMatches(landing, "a"))
        assertNull(searchDiscoverMatches(emptyList(), "pop"))
    }

    @Test
    fun `song rows are deduplicated and browse rows split into ordered shelves`() {
        val rows = listOf(
            SearchResult.Track(song("s1")),
            SearchResult.Track(song("s1")),
            browse("am:playlist:1", BrowseType.PLAYLIST),
            browse("am:artist:1", BrowseType.ARTIST),
            browse("am:artist:1", BrowseType.ARTIST),
            browse("am:album:1", BrowseType.ALBUM),
            browse("am:station:1", BrowseType.OTHER),
        )
        assertEquals(listOf("s1"), searchSongTracks(rows).map { it.song.videoId })
        val sections = searchBrowseSections(rows)
        assertEquals(
            listOf(BrowseType.ARTIST, BrowseType.ALBUM, BrowseType.PLAYLIST, BrowseType.OTHER),
            sections.map { it.type },
        )
        assertEquals(1, sections.first().items.size)
        assertEquals(SearchFilter.ARTISTS, searchFilterFor(BrowseType.ARTIST))
        assertEquals(SearchFilter.ALBUMS, searchFilterFor(BrowseType.ALBUM))
        assertEquals(SearchFilter.PLAYLISTS, searchFilterFor(BrowseType.PLAYLIST))
        assertNull(searchFilterFor(BrowseType.OTHER))
        assertTrue(searchBrowseSections(emptyList()).isEmpty())
    }
}
