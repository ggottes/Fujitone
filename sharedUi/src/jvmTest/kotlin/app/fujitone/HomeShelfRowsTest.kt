package app.fujitone

import app.fujitone.data.model.HomeLayout
import app.fujitone.data.model.HomeSectionPref
import app.fujitone.data.model.HomeShelf
import app.fujitone.data.model.ShelfItem
import app.fujitone.ui.screens.homeShelfRows
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

/** Home draws only the shelves Apple serves, under Apple's own titles. */
class HomeShelfRowsTest {

    private fun shelf(title: String, vararg itemTitles: String) = HomeShelf(
        title = title,
        items = itemTitles.map {
            ShelfItem(title = it, subtitle = "", thumbnailUrl = null, videoId = null, browseId = "id:$it")
        },
    )

    private val feed = listOf(
        shelf("Listen Now", "One"),
        shelf("Made for You", "Two"),
        shelf("Recents", "Three"),
    )

    @Test
    fun `default layout keeps Apple's shelves and titles in feed order`() {
        val rows = homeShelfRows(feed, HomeLayout.Default)
        assertEquals(listOf("Listen Now", "Made for You", "Recents"), rows.map { it.title })
        assertFalse(rows.any { it.title == "Top Picks for You" })
        assertFalse(rows.any { it.title == "Find Your Mood" })
    }

    @Test
    fun `saved layout reorders and hides Apple's shelves`() {
        val layout = HomeLayout(
            listOf(
                HomeSectionPref(HomeLayout.RECENTS, "Recents"),
                HomeSectionPref(HomeLayout.shelfKey("Made for You"), "Made for You", visible = false),
            ),
        )
        val rows = homeShelfRows(feed, layout)
        assertEquals(listOf("Recents", "Listen Now"), rows.map { it.title })
    }

    @Test
    fun `legacy built-in rows in a saved layout are ignored`() {
        val layout = HomeLayout(
            listOf(
                HomeSectionPref("top_picks", "Top Picks"),
                HomeSectionPref(HomeLayout.shelfKey("Made for You"), "Made for You"),
                HomeSectionPref("find_your_mood", "Find Your Mood"),
            ),
        )
        val rows = homeShelfRows(feed, layout)
        assertEquals(listOf("Made for You", "Listen Now", "Recents"), rows.map { it.title })
    }

    @Test
    fun `duplicate shelf titles are drawn once`() {
        val doubled = feed + shelf("Listen Now", "Again")
        assertEquals(
            listOf("Listen Now", "Made for You", "Recents"),
            homeShelfRows(doubled, HomeLayout.Default).map { it.title },
        )
    }
}
