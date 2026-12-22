package app.fujitone.ui.screens

import app.fujitone.data.model.BrowseType
import app.fujitone.data.model.HomeShelf
import app.fujitone.data.model.SearchFilter
import app.fujitone.data.model.SearchResult
import app.fujitone.data.model.ShelfItem

/**
 * The type chips the iOS 27 search page offers above its results.
 *
 * Library is its own search source (the device's music) and Videos is not a
 * chip Apple Music's search leads with, so both stay out of the row even
 * though [SearchFilter] still carries them for the catalogue and Android Auto.
 */
val searchTypeFilters: List<SearchFilter> = listOf(
    SearchFilter.ALL,
    SearchFilter.SONGS,
    SearchFilter.ALBUMS,
    SearchFilter.ARTISTS,
    SearchFilter.PLAYLISTS,
)

/** One horizontal row of non-track hits: artists, albums, playlists or everything else. */
data class SearchBrowseSection(
    val type: BrowseType,
    val items: List<SearchResult.Browse>,
)

/**
 * True while the empty field is showing the landing shelves and recent
 * searches rather than a result set, a suggestion list or a device source.
 */
fun searchShowsLanding(query: String, hasResults: Boolean, suggesting: Boolean): Boolean =
    query.isBlank() && !hasResults && !suggesting

/**
 * The promoted card at the head of an "All" result page: Apple's own top hit
 * when the core sent one, otherwise simply the first row of the answer.
 */
fun searchTopResult(rows: List<SearchResult>): SearchResult? =
    rows.firstOrNull { it is SearchResult.TopTrack } ?: rows.firstOrNull()

/** The song rows of a result page, one per track, in the order they arrived. */
fun searchSongTracks(rows: List<SearchResult>): List<SearchResult.Track> =
    rows.filterIsInstance<SearchResult.Track>().distinctBy { it.song.videoId }

/**
 * Splits a result page's albums, artists, playlists and other pages into the
 * shelves the Apple Music search page draws, in that order, dropping a section
 * that has no hits and any duplicate card.
 */
fun searchBrowseSections(rows: List<SearchResult>): List<SearchBrowseSection> {
    val browses = rows.filterIsInstance<SearchResult.Browse>()
    return listOf(BrowseType.ARTIST, BrowseType.ALBUM, BrowseType.PLAYLIST, BrowseType.OTHER)
        .mapNotNull { type ->
            val items = browses.filter { it.item.type == type }.distinctBy { it.item.browseId }
            items.takeIf { it.isNotEmpty() }?.let { SearchBrowseSection(type, it) }
        }
}

/** The type chip that shows all of a browse section's hits; null for "more" pages. */
/**
 * Landing cards that relate to [query]: a category or editorial card whose
 * title, subtitle or badge shares a word of three or more letters with the
 * term. Returned as one shelf headed [SEARCH_DISCOVER_TITLE] to sit below the
 * results, or null when nothing on the landing page speaks to the term.
 */
fun searchDiscoverMatches(
    landing: List<HomeShelf>,
    query: String,
    limit: Int = 6,
): HomeShelf? {
    val terms = query.lowercase()
        .split(Regex("[^\\p{L}\\p{N}]+"))
        .filter { it.length >= 3 }
    if (terms.isEmpty()) return null
    val seen = HashSet<String>()
    val items = ArrayList<ShelfItem>()
    outer@ for (shelf in landing) {
        for (item in shelf.items) {
            if (items.size >= limit) break@outer
            val haystack = listOf(item.title, item.subtitle, item.badge).joinToString(" ").lowercase()
            val key = item.browseId ?: item.videoId ?: item.title
            if (terms.any { it in haystack } && seen.add(key)) items += item
        }
    }
    return if (items.isEmpty()) null else HomeShelf(title = SEARCH_DISCOVER_TITLE, items = items, style = "square")
}

fun searchFilterFor(type: BrowseType): SearchFilter? = when (type) {
    BrowseType.ARTIST -> SearchFilter.ARTISTS
    BrowseType.ALBUM -> SearchFilter.ALBUMS
    BrowseType.PLAYLIST -> SearchFilter.PLAYLISTS
    BrowseType.OTHER -> null
}
