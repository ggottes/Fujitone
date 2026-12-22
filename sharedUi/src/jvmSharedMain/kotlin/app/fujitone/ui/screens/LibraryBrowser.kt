package app.fujitone.ui.screens

import app.fujitone.data.model.ShelfItem
import app.fujitone.data.settings.LibrarySort

/**
 * The filter chips across the head of the Library (iOS 27).
 *
 * Each chip corresponds to one listing on the Apple Music library API; the
 * [kind] is what the Go core's `library` endpoint expects. [DOWNLOADS] is the
 * one chip that never asks the server: downloads and local files live on the
 * device, and the screen filters [LibraryScreen]'s `links`/`deviceItems` for it.
 */
enum class LibraryFilter(val kind: String) {
    ALL(""),
    PLAYLISTS("playlists"),
    ALBUMS("albums"),
    ARTISTS("artists"),
    SONGS("songs"),
    DOWNLOADS("downloads"),
}

/** True for the chips whose listing is a paged remote library kind. */
val LibraryFilter.isPaged: Boolean
    get() = this == LibraryFilter.PLAYLISTS ||
        this == LibraryFilter.ALBUMS ||
        this == LibraryFilter.ARTISTS ||
        this == LibraryFilter.SONGS

/**
 * The sort key the Go core parses for [sort]. Its `librarySortOf` understands
 * `name`/`-name`, `dateAdded`/`-dateAdded` and the local `artist`/`-artist`
 * orderings; anything else falls back to Recently Added.
 */
fun librarySortParam(sort: LibrarySort): String = when (sort) {
    LibrarySort.DEFAULT -> "-dateAdded"
    LibrarySort.TITLE_ASC -> "name"
    LibrarySort.TITLE_DESC -> "-name"
    LibrarySort.ARTIST_ASC -> "artist"
    LibrarySort.ARTIST_DESC -> "-artist"
}

/** One stable key for a library entry: its Apple library id when it has one. */
fun libraryItemKey(item: ShelfItem): String =
    item.libraryId.ifBlank { item.browseId ?: item.videoId ?: item.title }

/**
 * The next page's [incoming] items appended to [existing], dropping anything
 * whose key is already there. Apple's offset paging can hand back an item a
 * previous page already carried when the library changes mid-walk, and a lazy
 * list throws on a duplicate key rather than drawing a second copy.
 */
fun mergeLibraryItems(existing: List<ShelfItem>, incoming: List<ShelfItem>): List<ShelfItem> {
    if (incoming.isEmpty()) return existing
    val seen = existing.mapTo(HashSet()) { libraryItemKey(it) }
    val out = ArrayList<ShelfItem>(existing.size + incoming.size)
    out += existing
    for (item in incoming) {
        if (seen.add(libraryItemKey(item))) out += item
    }
    return out
}

/** Whether [item] reads as pinned, preferring the live [pins] list over the row's flag. */
fun isItemPinned(item: ShelfItem, pins: List<ShelfItem>): Boolean {
    if (item.libraryId.isNotBlank()) return pins.any { it.libraryId == item.libraryId }
    return item.pinned
}

/**
 * Pins or unpins [item] in the presented [pins] list, returning the new list.
 *
 * A newly pinned item goes to the front — Apple places a fresh pin first when
 * no "after" anchor is named. Unpinning removes it. A no-op for an item that
 * carries no library id, since Apple only pins what is in the library.
 */
fun applyPin(pins: List<ShelfItem>, item: ShelfItem, pinned: Boolean): List<ShelfItem> {
    val id = item.libraryId.ifBlank { item.browseId.orEmpty() }
    if (id.isBlank()) return pins
    val without = pins.filterNot { existing ->
        existing.libraryId == id || (existing.libraryId.isBlank() && item.browseId != null && existing.browseId == item.browseId)
    }
    if (!pinned) return without
    return listOf(item.copy(pinned = true, libraryId = id)) + without
}

/** Flips one item's pinned flag in a paged listing, leaving the rest untouched. */
fun markPinned(items: List<ShelfItem>, libraryId: String, pinned: Boolean): List<ShelfItem> {
    if (libraryId.isBlank()) return items
    return items.map { item -> if (item.libraryId == libraryId) item.copy(pinned = pinned) else item }
}

/**
 * Case-insensitive local search over the on-device items behind the Downloads
 * chip, matching the server's term filter on the remote kinds.
 */
fun filterLibraryItems(items: List<ShelfItem>, term: String): List<ShelfItem> {
    val t = term.trim().lowercase()
    if (t.isEmpty()) return items
    return items.filter { item ->
        item.title.lowercase().contains(t) || item.subtitle.lowercase().contains(t)
    }
}

/**
 * Sorts a locally held shelf: [LibrarySort.DEFAULT] keeps the sender's order,
 * title sorts read the title, and artist sorts read the subtitle (the artist
 * line on an album card) falling back to the title.
 */
fun sortLibraryItems(items: List<ShelfItem>, sort: LibrarySort): List<ShelfItem> = when (sort) {
    LibrarySort.DEFAULT -> items
    LibrarySort.TITLE_ASC -> items.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.title })
    LibrarySort.TITLE_DESC -> items.sortedWith(compareByDescending(String.CASE_INSENSITIVE_ORDER) { it.title })
    LibrarySort.ARTIST_ASC -> items.sortedWith(
        compareBy(String.CASE_INSENSITIVE_ORDER) { it.subtitle.ifBlank { it.title } },
    )
    LibrarySort.ARTIST_DESC -> items.sortedWith(
        compareByDescending(String.CASE_INSENSITIVE_ORDER) { it.subtitle.ifBlank { it.title } },
    )
}
