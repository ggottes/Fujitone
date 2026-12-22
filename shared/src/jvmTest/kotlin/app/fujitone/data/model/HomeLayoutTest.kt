package app.fujitone.data.model

import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class HomeLayoutTest {

    private fun section(key: String, title: String, visible: Boolean = true) =
        HomeSectionPref(key = key, title = title, visible = visible)

    private val natural = listOf(
        section(HomeLayout.shelfKey("Top Picks for You"), "Top Picks for You"),
        section(HomeLayout.shelfKey("Quick picks"), "Quick picks"),
        section(HomeLayout.RECENTS, "Recents"),
        section(HomeLayout.shelfKey("Stations for You"), "Stations for You"),
    )

    @Test
    fun defaultKeepsTheFeedsOrderAndEverythingVisible() {
        val arranged = HomeLayout.Default.arrange(natural)
        assertEquals(natural, arranged)
        assertTrue(HomeLayout.Default.isDefault)
    }

    @Test
    fun savedOrderIsFollowed() {
        val layout = HomeLayout(
            listOf(
                section(HomeLayout.RECENTS, "Recents"),
                section(HomeLayout.shelfKey("Top Picks for You"), "Top Picks for You"),
            ),
        )
        val arranged = layout.arrange(natural)
        assertEquals(HomeLayout.RECENTS, arranged.first().key)
        // Rows the layout hasn't mentioned follow in feed order rather than vanishing.
        assertEquals(
            listOf(
                HomeLayout.RECENTS,
                HomeLayout.shelfKey("Top Picks for You"),
                HomeLayout.shelfKey("Quick picks"),
                HomeLayout.shelfKey("Stations for You"),
            ),
            arranged.map { it.key },
        )
    }

    @Test
    fun hiddenRowsAreDroppedAndStayDropped() {
        val layout = HomeLayout(
            listOf(
                section(HomeLayout.shelfKey("Top Picks for You"), "Top Picks for You", visible = false),
                section(HomeLayout.shelfKey("Quick picks"), "Quick picks", visible = false),
            ),
        )
        val arranged = layout.arrange(natural)
        assertFalse(arranged.any { it.key == HomeLayout.shelfKey("Top Picks for You") })
        assertFalse(arranged.any { it.key == HomeLayout.shelfKey("Quick picks") })
        assertEquals(2, arranged.size)
    }

    @Test
    fun aShelfThatAppearedAfterTheLayoutWasSavedStillShows() {
        val layout = HomeLayout(
            listOf(section(HomeLayout.shelfKey("Quick picks"), "Quick picks", visible = false)),
        )
        val withNewShelf = natural + section(HomeLayout.shelfKey("New shelf"), "New shelf")
        val arranged = layout.arrange(withNewShelf)
        assertEquals(HomeLayout.shelfKey("New shelf"), arranged.last().key)
    }

    @Test
    fun editorSeesSavedRowsFirstThenEverythingNew() {
        val layout = HomeLayout(
            listOf(
                section(HomeLayout.RECENTS, "Recents"),
                section(HomeLayout.shelfKey("Quick picks"), "Quick picks", visible = false),
                // A shelf this feed no longer serves stays editable, so it can
                // be turned back on if Apple brings it back.
                section(HomeLayout.shelfKey("Gone"), "Gone"),
            ),
        )
        val editable = layout.editableSections(natural)
        assertEquals(
            listOf(
                HomeLayout.RECENTS,
                HomeLayout.shelfKey("Quick picks"),
                HomeLayout.shelfKey("Gone"),
                HomeLayout.shelfKey("Top Picks for You"),
                HomeLayout.shelfKey("Stations for You"),
            ),
            editable.map { it.key },
        )
        assertFalse(editable.first { it.key == HomeLayout.shelfKey("Quick picks") }.visible)
    }

    @Test
    fun retiredBuiltInRowsAreDroppedFromSavedAndEditedLayouts() {
        val layout = HomeLayout(
            listOf(
                section("top_picks", "Top Picks"),
                section(HomeLayout.RECENTS, "Recents"),
                section("find_your_mood", "Find Your Mood", visible = false),
            ),
        )
        val cleaned = layout.withoutLegacySections()
        assertEquals(listOf(HomeLayout.RECENTS), cleaned.sections.map { it.key })
        assertFalse(layout.arrange(natural).any { HomeLayout.isLegacyKey(it.key) })
        assertFalse(layout.editableSections(natural).any { HomeLayout.isLegacyKey(it.key) })
    }

    @Test
    fun shelfKeyIgnoresCaseAndSurroundingSpace() {
        assertEquals(HomeLayout.shelfKey("quick picks"), HomeLayout.shelfKey("  Quick Picks  "))
        assertEquals(HomeLayout.RECENTS, HomeLayout.keyForShelf("Recents"))
        assertTrue(HomeLayout.isShelfKey(HomeLayout.shelfKey("Quick picks")))
    }

    @Test
    fun duplicateRowsNeverReachTheFeedOrTheEditor() {
        val doubled = natural + natural
        assertEquals(
            natural.map { it.key },
            HomeLayout.Default.arrange(doubled).map { it.key },
        )
        // A corrupted or hand-edited list must not put two items with one key
        // into the lazy list, which would crash on scroll.
        assertEquals(
            natural.map { it.key },
            HomeLayout(natural + natural).editableSections(doubled).map { it.key },
        )
    }

    @Test
    fun aSavedLayoutSurvivesTheRoundTripToDisk() {
        val layout = HomeLayout(
            listOf(
                section(HomeLayout.RECENTS, "Recents"),
                section(HomeLayout.shelfKey("Top Picks for You"), "Top Picks for You", visible = false),
            ),
        )
        val json = Json.encodeToString(HomeLayout.serializer(), layout)
        assertEquals(layout, Json.decodeFromString(HomeLayout.serializer(), json))
    }

    @Test
    fun visibilityFollowsTheSavedLayoutAndDefaultsToShown() {
        val layout = HomeLayout(
            listOf(section(HomeLayout.shelfKey("Top Picks for You"), "Top Picks for You", visible = false)),
        )
        assertFalse(layout.isVisible(HomeLayout.shelfKey("Top Picks for You")))
        // A row the listener has never arranged stays on.
        assertTrue(layout.isVisible(HomeLayout.shelfKey("New shelf")))
        assertTrue(HomeLayout.Default.isVisible(HomeLayout.RECENTS))
    }
}
