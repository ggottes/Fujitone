package app.fujitone.data

import app.fujitone.data.model.BrowseType

/**
 * Browse ids for Apple Music items inside the shared models.
 *
 * The screens carry [app.fujitone.data.model.ShelfItem.browseId] and
 * [app.fujitone.data.model.BrowseItem.browseId] around as opaque strings, so
 * the kind of page travels inside the id: `am:<kind>:<apple id>`. Ids without
 * the prefix (local files, downloads, other app-made pages) are left alone.
 */
object AppleIds {
    const val PREFIX = "am:"

    /** A link item with an external URL rather than an Apple page target. */
    const val URL_KIND = "url"
    const val LINK_KIND = "link"

    /** Apple page kinds that open as a page of shelves (`ShelfShowAll`). */
    val EDITORIAL_PAGE_KINDS = setOf(
        "room",
        "multiroom",
        "curator",
        "grouping",
        "recommendation",
        "charts",
        "chart",
        "label",
        "view",
        "artist-view",
    )

    fun encode(kind: String, id: String): String = PREFIX + kind + ":" + id

    fun isApple(browseId: String): Boolean = browseId.startsWith(PREFIX)

    /** The kind segment of an Apple browse id, or null for any other id. */
    fun kindOf(browseId: String): String? {
        if (!browseId.startsWith(PREFIX)) return null
        val kind = browseId.removePrefix(PREFIX).substringBefore(':', "")
        return kind.ifBlank { null }
    }

    /** The Apple id inside an Apple browse id; the input itself for any other id. */
    fun idOf(browseId: String): String {
        if (!browseId.startsWith(PREFIX)) return browseId
        return browseId.removePrefix(PREFIX).substringAfter(':', "")
    }

    fun browseType(browseId: String): BrowseType? = when (kindOf(browseId)) {
        "album" -> BrowseType.ALBUM
        "artist" -> BrowseType.ARTIST
        "playlist" -> BrowseType.PLAYLIST
        "artist-view",
        "station",
        "curator",
        "folder",
        "link",
        "video",
        "song",
        "room",
        "multiroom",
        "grouping",
        "recommendation",
        "charts",
        "chart",
        "label",
        "view",
        "library-artist",
        "library-folder",
        URL_KIND,
        -> BrowseType.OTHER
        else -> null
    }

    /** Where a shelf or section card goes when tapped. */
    enum class ShelfDestination {
        /** A playable track: starts its radio. */
        SONG,
        /** An external web link: opens outside the app. */
        EXTERNAL_URL,
        /** An editorial page: opens as a page of shelves. */
        EDITORIAL_PAGE,
        /** An album, playlist, artist, station or other detail page. */
        DETAIL,
        NONE,
    }

    fun shelfDestination(hasSong: Boolean, browseId: String?): ShelfDestination = when {
        hasSong -> ShelfDestination.SONG
        browseId == null -> ShelfDestination.NONE
        !isApple(browseId) -> ShelfDestination.DETAIL
        kindOf(browseId) == URL_KIND -> ShelfDestination.EXTERNAL_URL
        kindOf(browseId) == LINK_KIND -> {
            val target = idOf(browseId)
            if (target.startsWith("http://") || target.startsWith("https://")) {
                ShelfDestination.EXTERNAL_URL
            } else {
                ShelfDestination.NONE
            }
        }
        kindOf(browseId) in EDITORIAL_PAGE_KINDS -> ShelfDestination.EDITORIAL_PAGE
        else -> ShelfDestination.DETAIL
    }
}
