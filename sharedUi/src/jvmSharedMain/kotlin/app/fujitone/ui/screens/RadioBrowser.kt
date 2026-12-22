package app.fujitone.ui.screens

import app.fujitone.data.AppleIds
import app.fujitone.data.model.HomeShelf
import app.fujitone.data.model.RadioStation
import app.fujitone.data.model.ShelfItem

/** The synthetic shelf style the account's own station(s) ride under. */
internal const val PERSONAL_STATION_STYLE = "personal_station"

/** How a Radio tab section lays its cards out. */
enum class RadioSectionLayout {
    /** The account's own station(s) ("Mertcan's Station"): big cards that play straight away. */
    YOUR_STATION,

    /** Live "On Air" broadcasts as 16:9 hero cards with a LIVE badge. */
    ON_AIR,

    /** Apple's editorial heroes. */
    HERO,

    /** Square station / show cards. */
    SQUARE_SHELF,

    /** Portrait (2:3) cover cards. */
    PORTRAIT_SHELF,

    /** Track shelves as compact two-column rows. */
    TRACKS,

    /** A grid of link tiles. */
    LINKS,

    /** A paragraph block. */
    TEXT,
}

/**
 * One Radio tab section as the screen draws it: the shelf itself, the layout
 * its Apple style maps to, and the heading it shows (possibly localised, or
 * blank when the cards need no separate heading).
 */
data class RadioSection(
    val shelf: HomeShelf,
    val layout: RadioSectionLayout,
    val heading: String,
)

/**
 * The layout for one Apple shelf style. Unknown and future styles fall back to
 * a square shelf rather than disappearing, as Apple adds styles over time.
 */
fun radioSectionLayout(style: String): RadioSectionLayout = when (style.trim().lowercase()) {
    PERSONAL_STATION_STYLE -> RadioSectionLayout.YOUR_STATION
    "live" -> RadioSectionLayout.ON_AIR
    "hero", "featured" -> RadioSectionLayout.HERO
    "portrait" -> RadioSectionLayout.PORTRAIT_SHELF
    "tracks", "list" -> RadioSectionLayout.TRACKS
    "links" -> RadioSectionLayout.LINKS
    "text" -> RadioSectionLayout.TEXT
    else -> RadioSectionLayout.SQUARE_SHELF
}

/**
 * The Radio tab's sections in display order:
 *
 *  - empty shelves are hidden (a paragraph with words is kept),
 *  - a shelf whose cards repeat an earlier shelf's cards is dropped,
 *  - a heading that just repeats the page title is cleared so the page does
 *    not say "Radio" twice,
 *  - a live shelf without Apple's own heading is called [onAirTitle],
 *  - the account's personal station(s) become a [RadioSectionLayout.YOUR_STATION]
 *    section right after the leading On Air shelves (or at the top).
 */
fun radioSections(
    shelves: List<HomeShelf>,
    personalStations: List<RadioStation> = emptyList(),
    personalTitle: String = "",
    onAirTitle: String = "",
    pageTitle: String = "",
): List<RadioSection> {
    val sections = ArrayList<RadioSection>(shelves.size + 1)
    val seenCards = HashSet<String>()
    for (shelf in shelves) {
        val layout = radioSectionLayout(shelf.style)
        val hasText = layout == RadioSectionLayout.TEXT && shelf.subtitle.isNotBlank()
        if (shelf.items.isEmpty() && !hasText) continue
        if (!hasText) {
            val cardKey = shelf.style.trim().lowercase() + "|" + shelf.items
                .map { it.browseId ?: it.videoId ?: it.title }
                .sorted()
                .joinToString("|")
            if (!seenCards.add(cardKey)) continue
        }
        val heading = when (layout) {
            RadioSectionLayout.ON_AIR -> shelf.title.ifBlank { onAirTitle }
            RadioSectionLayout.HERO -> shelf.title
            else -> shelf.title.takeUnless {
                it.isBlank() || it.trim().equals(pageTitle.trim(), ignoreCase = true)
            }.orEmpty()
        }
        sections += RadioSection(shelf = shelf, layout = layout, heading = heading)
    }
    val stationItems = personalStations.mapNotNull { it.toRadioShelfItem() }
    if (stationItems.isNotEmpty()) {
        val section = RadioSection(
            shelf = HomeShelf(
                title = personalTitle,
                items = stationItems,
                style = PERSONAL_STATION_STYLE,
            ),
            layout = RadioSectionLayout.YOUR_STATION,
            heading = personalTitle,
        )
        var at = 0
        while (at < sections.size && sections[at].layout == RadioSectionLayout.ON_AIR) at++
        sections.add(at, section)
    }
    return sections
}

/**
 * A station card for the personal-station section. Tapping it goes through the
 * same [ShelfItem] -> destination path every other shelf card uses, so it
 * starts playing straight away (see `AppleIds.ShelfDestination.STATION`).
 */
fun RadioStation.toRadioShelfItem(): ShelfItem? {
    val stationId = id.trim()
    val stationName = name.trim()
    if (stationId.isEmpty() || stationName.isEmpty()) return null
    return ShelfItem(
        title = stationName,
        subtitle = subtitle.trim().ifEmpty { description.trim() }.ifEmpty { format.trim() },
        thumbnailUrl = artworkUrl,
        videoId = null,
        browseId = AppleIds.encode("station", stationId),
        wideThumbnailUrl = wideUrl ?: artworkUrl,
        isLive = live,
    )
}
