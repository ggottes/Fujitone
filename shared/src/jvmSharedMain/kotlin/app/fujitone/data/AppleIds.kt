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
        "station", "curator", "folder", "link", "video", "song" -> BrowseType.OTHER
        else -> null
    }
}
