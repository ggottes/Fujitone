package app.fujitone

import app.fujitone.data.AppleIds
import app.fujitone.data.model.HomeShelf
import app.fujitone.data.model.RadioStation
import app.fujitone.data.model.ShelfItem
import app.fujitone.ui.screens.RadioSectionLayout
import app.fujitone.ui.screens.radioSectionLayout
import app.fujitone.ui.screens.radioSections
import app.fujitone.ui.screens.toRadioShelfItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The pure rules behind the iOS 27 Radio tab: style mapping, filtering, headings and the personal station. */
class RadioBrowserTest {

    private fun item(title: String, browseId: String? = null, live: Boolean = false) = ShelfItem(
        title = title,
        subtitle = "",
        thumbnailUrl = null,
        videoId = null,
        browseId = browseId,
        isLive = live,
    )

    private fun shelf(
        title: String,
        style: String,
        items: List<ShelfItem> = listOf(item("$title card", "am:station:$style")),
        subtitle: String = "",
    ) = HomeShelf(title = title, items = items, style = style, subtitle = subtitle)

    @Test
    fun `apple shelf styles map to their radio layouts`() {
        assertEquals(RadioSectionLayout.ON_AIR, radioSectionLayout("live"))
        assertEquals(RadioSectionLayout.ON_AIR, radioSectionLayout(" LIVE "))
        assertEquals(RadioSectionLayout.HERO, radioSectionLayout("hero"))
        assertEquals(RadioSectionLayout.HERO, radioSectionLayout("featured"))
        assertEquals(RadioSectionLayout.PORTRAIT_SHELF, radioSectionLayout("portrait"))
        assertEquals(RadioSectionLayout.TRACKS, radioSectionLayout("tracks"))
        assertEquals(RadioSectionLayout.TRACKS, radioSectionLayout("list"))
        assertEquals(RadioSectionLayout.LINKS, radioSectionLayout("links"))
        assertEquals(RadioSectionLayout.TEXT, radioSectionLayout("text"))
        assertEquals(RadioSectionLayout.YOUR_STATION, radioSectionLayout("personal_station"))
    }

    @Test
    fun `unknown and square-like styles fall back to the square shelf`() {
        listOf("square", "grid", "circle", "brick", "", "some-future-style").forEach { style ->
            assertEquals("style=$style", RadioSectionLayout.SQUARE_SHELF, radioSectionLayout(style))
        }
    }

    @Test
    fun `empty shelves are hidden while a paragraph with words stays`() {
        val sections = radioSections(
            shelves = listOf(
                shelf("Empty Show", "square", items = emptyList()),
                shelf("About Radio", "text", items = emptyList(), subtitle = "Words about radio."),
                shelf("Empty Paragraph", "text", items = emptyList(), subtitle = "  "),
                shelf("Stations", "square"),
            ),
        )
        assertEquals(listOf("About Radio", "Stations"), sections.map { it.heading })
        assertEquals(RadioSectionLayout.TEXT, sections[0].layout)
    }

    @Test
    fun `a shelf repeating an earlier shelf's cards is dropped`() {
        val cards = listOf(item("One", "am:station:ra.1"), item("Two", "am:station:ra.2"))
        val sections = radioSections(
            shelves = listOf(
                shelf("Stations", "square", items = cards),
                shelf("Stations Again", "square", items = cards),
                shelf("Stations Reordered", "square", items = cards.reversed()),
            ),
        )
        assertEquals(1, sections.size)
        assertEquals("Stations", sections[0].heading)
    }

    @Test
    fun `a live shelf without a heading gets the On Air title`() {
        val sections = radioSections(
            shelves = listOf(
                shelf("", "live", items = listOf(item("Apple Music 1", "am:station:ra.live", live = true))),
                shelf("Apple Music Hits", "live", items = listOf(item("Hits", "am:station:ra.hits", live = true))),
            ),
            onAirTitle = "On Air",
        )
        assertEquals(listOf("On Air", "Apple Music Hits"), sections.map { it.heading })
        assertTrue(sections.all { it.layout == RadioSectionLayout.ON_AIR })
    }

    @Test
    fun `a heading echoing the page title is cleared`() {
        val sections = radioSections(
            shelves = listOf(
                shelf("Radio", "square"),
                shelf("radio", "portrait"),
                shelf("Hero Row", "hero"),
            ),
            pageTitle = "Radio",
        )
        assertEquals(listOf("", "", "Hero Row"), sections.map { it.heading })
    }

    @Test
    fun `personal stations become a section after the leading On Air shelves`() {
        val station = RadioStation(
            id = "ra.u-1",
            name = "Mertcan's Station",
            subtitle = "Made for You",
            artworkUrl = "https://art/sq",
            wideUrl = "https://art/wide",
        )
        val sections = radioSections(
            shelves = listOf(
                shelf("On Air", "live", items = listOf(item("Apple Music 1", "am:station:ra.live", live = true))),
                shelf("Stations", "square"),
                shelf("Shows", "portrait"),
            ),
            personalStations = listOf(station),
            personalTitle = "Your Station",
            onAirTitle = "On Air",
            pageTitle = "Radio",
        )
        assertEquals(
            listOf(RadioSectionLayout.ON_AIR, RadioSectionLayout.YOUR_STATION, RadioSectionLayout.SQUARE_SHELF, RadioSectionLayout.PORTRAIT_SHELF),
            sections.map { it.layout },
        )
        val personal = sections[1]
        assertEquals("Your Station", personal.heading)
        val card = personal.shelf.items.single()
        assertEquals("Mertcan's Station", card.title)
        assertEquals("Made for You", card.subtitle)
        assertEquals("https://art/sq", card.thumbnailUrl)
        assertEquals("https://art/wide", card.wideThumbnailUrl)
        assertEquals("am:station:ra.u-1", card.browseId)
    }

    @Test
    fun `personal stations lead the page when there is no On Air shelf`() {
        val sections = radioSections(
            shelves = listOf(shelf("Stations", "square")),
            personalStations = listOf(RadioStation(id = "ra.u-1", name = "Mertcan's Station")),
            personalTitle = "Your Station",
        )
        assertEquals(
            listOf(RadioSectionLayout.YOUR_STATION, RadioSectionLayout.SQUARE_SHELF),
            sections.map { it.layout },
        )
        assertEquals("am:station:ra.u-1", sections[0].shelf.items.single().browseId)
    }

    @Test
    fun `no personal section is added without stations`() {
        val sections = radioSections(
            shelves = listOf(shelf("Stations", "square")),
            personalStations = emptyList(),
            personalTitle = "Your Station",
        )
        assertEquals(listOf(RadioSectionLayout.SQUARE_SHELF), sections.map { it.layout })
    }

    @Test
    fun `station cards skip blank ids and names and carry the live flag`() {
        assertEquals(null, RadioStation(id = "  ", name = "No Id").toRadioShelfItem())
        assertEquals(null, RadioStation(id = "ra.1", name = "  ").toRadioShelfItem())
        val live = RadioStation(
            id = "ra.live",
            name = "Apple Music 1",
            format = "Live",
            live = true,
        ).toRadioShelfItem()
        assertNotNull(live)
        live!!
        assertEquals(AppleIds.encode("station", "ra.live"), live.browseId)
        assertEquals(true, live.isLive)
        assertEquals("Live", live.subtitle)
        assertEquals(live.thumbnailUrl, live.wideThumbnailUrl)
    }
}
