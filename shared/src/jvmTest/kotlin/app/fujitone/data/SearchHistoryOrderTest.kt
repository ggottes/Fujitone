package app.fujitone.data

import app.fujitone.data.model.EntityType
import app.fujitone.data.model.SEARCH_HISTORY_LIMIT
import app.fujitone.data.model.SearchHistoryEntity
import app.fujitone.data.model.recentSearchOrder
import org.junit.Assert.assertEquals
import org.junit.Test

/** The recent-search list: newest first, duplicates replaced, capped at twenty. */
class SearchHistoryOrderTest {

    private fun entry(id: String, title: String = id) = SearchHistoryEntity(
        id = id,
        title = title,
        subtitle = "",
        artworkUrl = null,
        entityType = EntityType.TRACK,
    )

    @Test
    fun `a repeated entry moves to the top instead of repeating`() {
        val recent = listOf(entry("a"), entry("b"), entry("c"))
        val ordered = recentSearchOrder(recent, entry("B"))
        assertEquals(listOf("B", "a", "c"), ordered.map { it.id })
    }

    @Test
    fun `the history never grows past twenty entries`() {
        assertEquals(20, SEARCH_HISTORY_LIMIT)
        var recent = emptyList<SearchHistoryEntity>()
        for (i in 1..25) recent = recentSearchOrder(recent, entry("q:term $i", "term $i"))
        assertEquals(SEARCH_HISTORY_LIMIT, recent.size)
        assertEquals("term 25", recent.first().title)
        assertEquals("term 6", recent.last().title)
        // An explicit smaller cap is honoured too.
        assertEquals(listOf("x", "y"), recentSearchOrder(listOf(entry("y")), entry("x"), limit = 2).map { it.id })
    }
}
