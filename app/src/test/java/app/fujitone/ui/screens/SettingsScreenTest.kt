package app.fujitone.ui.screens

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * The shape of the split settings screen: eleven categories in the order the
 * plan fixes, and a search that reaches the page a keyword belongs to.
 */
class SettingsScreenTest {

    @Test
    fun mainPageHasElevenCategoriesInOrder() {
        assertEquals(
            listOf(
                "ACCOUNT",
                "AUDIO",
                "DOWNLOADS",
                "LIBRARY",
                "APPEARANCE",
                "PERFORMANCE",
                "NETWORK",
                "DATA",
                "DEVICES",
                "ADVANCED",
                "LANGUAGE",
            ),
            SettingsCategory.entries.map { it.name },
        )
        assertEquals("exactly eleven categories", 11, SettingsCategory.entries.size)
    }

    @Test
    fun everyCategoryHasItsOwnTitleSubtitleAndIcon() {
        assertEquals(
            "category titles are distinct",
            SettingsCategory.entries.size,
            SettingsCategory.entries.map { it.title }.distinct().size,
        )
        assertEquals(
            "category subtitles are distinct",
            SettingsCategory.entries.size,
            SettingsCategory.entries.map { it.subtitle }.distinct().size,
        )
        assertEquals(
            "category icons are distinct",
            SettingsCategory.entries.size,
            SettingsCategory.entries.map { it.icon }.distinct().size,
        )
    }

    @Test
    fun searchMatchesSubstringsCaseInsensitivelyAndTrimmed() {
        val search = SettingsSearch("  ATMOS ")
        assertTrue(search.matches("Atmos mode"))
        assertTrue(search.matches("Dolby Atmos (E-AC-3)"))
        assertTrue("a hit flips anyMatch", search.anyMatch)
    }

    @Test
    fun searchDoesNotMatchOtherRows() {
        val search = SettingsSearch("atmos")
        assertFalse(search.matches("Theme", "icon"))
        assertFalse(search.anyMatch)
    }

    @Test
    fun blankSearchMatchesEverything() {
        val search = SettingsSearch("   ")
        assertTrue(search.matches("anything"))
        assertTrue(search.matches(null))
        assertTrue(search.anyMatch)
    }

    @Test
    fun inPageIsCarriedForPageComposition() {
        assertTrue(SettingsSearch("", inPage = true).inPage)
        assertFalse(SettingsSearch("").inPage)
    }

    /**
     * The example queries the plan names must be keywords on the page they
     * belong to. Reads the same section sources the app compiles, so a row
     * renamed or moved without its keyword is caught here.
     */
    @Test
    fun exampleSearchesReachTheirSections() {
        val root = findResLikeRoot()
        val screens = File(root, "src/main/java/app/fujitone/ui/screens")
        val expected = mapOf(
            "SettingsAudioSection.kt" to listOf("atmos", "lossless", "hi-res", "usb", "bit-perfect"),
            "SettingsDownloadsSection.kt" to listOf("atmos", "lossless", "hi-res", "cache"),
            "SettingsDataSection.kt" to listOf("cache"),
        )
        expected.forEach { (name, keywords) ->
            val source = File(screens, name)
            assertTrue("$name exists", source.isFile)
            val text = source.readText()
            keywords.forEach { keyword ->
                assertTrue("$name should answer the '$keyword' search", text.contains(keyword, ignoreCase = true))
            }
        }
    }

    private fun findResLikeRoot(): File {
        val projectRoot = File(".").canonicalFile
        return if (File(projectRoot, "app/src/main").exists()) {
            File(projectRoot, "app")
        } else {
            projectRoot
        }
    }
}
