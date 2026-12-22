package app.fujitone.data

import app.fujitone.data.model.BrowseType
import java.net.URLDecoder
import java.net.URLEncoder

/**
 * Browse ids for Apple Music items inside the shared models.
 *
 * The screens carry [app.fujitone.data.model.ShelfItem.browseId] and
 * [app.fujitone.data.model.BrowseItem.browseId] around as opaque strings, so
 * the kind of page travels inside the id: `am:<kind>:<apple id>`. A See All
 * target that needs more than its kind and id (a view's resource type and
 * view, an artist view's marker, a chart's path, a continuation cursor)
 * carries those as query parameters after the id. Ids without the prefix
 * (local files, downloads, other app-made pages) are left alone.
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

    /** One Apple page target: what the Go core's `page`/`pageMore` endpoints need. */
    data class PageTarget(
        val kind: String,
        val id: String = "",
        val view: String = "",
        val resourceType: String = "",
        val genreId: String = "",
        val path: String = "",
        val next: String = "",
    )

    fun encode(kind: String, id: String): String = PREFIX + kind + ":" + id

    /**
     * Encodes a page target that may carry extra parts. A target with none is
     * the plain `am:<kind>:<id>`; the charts page is keyed by its genre, where
     * "34" is Apple's All Music umbrella.
     */
    fun encodeTarget(
        kind: String,
        id: String = "",
        view: String = "",
        resourceType: String = "",
        genreId: String = "",
        path: String = "",
        next: String = "",
    ): String {
        if (kind == "charts") return encode(kind, genreId.ifBlank { id }.ifBlank { "34" })
        val params = ArrayList<String>(5)
        if (resourceType.isNotBlank()) params += "resource=" + enc(resourceType)
        if (view.isNotBlank()) params += "view=" + enc(view)
        if (genreId.isNotBlank()) params += "genre=" + enc(genreId)
        if (path.isNotBlank()) params += "path=" + enc(path)
        if (next.isNotBlank()) params += "next=" + enc(next)
        return if (params.isEmpty()) encode(kind, id) else encode(kind, id) + "?" + params.joinToString("&")
    }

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
        val rest = browseId.removePrefix(PREFIX)
        val kind = rest.substringBefore(':', "")
        val after = rest.substringAfter(':', "")
        // Web links keep their own query string; page targets carry theirs after '?'.
        if (kind == URL_KIND || kind == LINK_KIND) return after
        return after.substringBefore('?')
    }

    /** Splits an Apple browse id into the page target it names, extras included. */
    fun targetOf(browseId: String): PageTarget? {
        val kind = kindOf(browseId) ?: return null
        if (kind == URL_KIND || kind == LINK_KIND) return PageTarget(kind = kind, id = idOf(browseId))
        val after = browseId.removePrefix(PREFIX).substringAfter(':', "")
        val params = parseParams(after.substringAfter('?', ""))
        return PageTarget(
            kind = kind,
            id = after.substringBefore('?'),
            view = params["view"].orEmpty(),
            resourceType = params["resource"].orEmpty(),
            genreId = params["genre"].orEmpty(),
            path = params["path"].orEmpty(),
            next = params["next"].orEmpty(),
        )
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
        /** An album, playlist, artist or other detail page. */
        DETAIL,
        /** A station made of songs: starts playing straight away. */
        STATION,
        NONE,
    }

    /**
     * [isLive] marks an Apple live broadcast (`live` shelf cards): those keep
     * their own detail page, while a station card starts playing directly.
     */
    fun shelfDestination(hasSong: Boolean, browseId: String?, isLive: Boolean = false): ShelfDestination = when {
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
        kindOf(browseId) == "station" && !isLive -> ShelfDestination.STATION
        kindOf(browseId) in EDITORIAL_PAGE_KINDS -> ShelfDestination.EDITORIAL_PAGE
        else -> ShelfDestination.DETAIL
    }

    private fun enc(value: String): String = URLEncoder.encode(value, "UTF-8")

    private fun parseParams(query: String): Map<String, String> {
        if (query.isBlank()) return emptyMap()
        val out = LinkedHashMap<String, String>()
        for (part in query.split('&')) {
            val eq = part.indexOf('=')
            if (eq <= 0) continue
            val key = runCatching { URLDecoder.decode(part.substring(0, eq), "UTF-8") }.getOrDefault(part.substring(0, eq))
            val value = runCatching { URLDecoder.decode(part.substring(eq + 1), "UTF-8") }.getOrDefault(part.substring(eq + 1))
            out[key] = value
        }
        return out
    }
}
