package app.fujitone.data

import app.fujitone.data.model.BrowseType
import app.fujitone.data.model.SearchFilter
import app.fujitone.data.model.SearchResult
import app.fujitone.data.model.ShelfLayout
import app.fujitone.data.model.durationMillis
import kotlinx.coroutines.runBlocking
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AppleRepositoryTest {

    private class FakeBridge(
        private val signedIn: Boolean = true,
        private val replies: Map<String, String> = emptyMap(),
    ) : CoreBridge {
        val calls = mutableListOf<Pair<String, String>>()

        override fun signedIn(): Boolean = signedIn

        override suspend fun call(method: String, argsJson: String): String {
            calls += method to argsJson
            return replies[method] ?: error("unexpected call $method")
        }
    }

    @AfterTest
    fun clearBridge() {
        CoreBridgeRegistry.install(null)
    }

    @Test
    fun homeMapsSectionsToShelvesWithAppleBrowseIds(): Unit = runBlocking {
        CoreBridgeRegistry.install(
            FakeBridge(
                replies = mapOf(
                    "home" to """
                        {
                          "sections": [
                            {"kind":"square","title":"Made For You","items":[
                              {"kind":"playlist","id":"pl.abc","title":"Chill Mix","subtitle":"Apple Music",
                               "artwork":"https://is1-ssl.mzstatic.com/image/thumb/Music/x/source/{w}x{h}bb.jpg"},
                              {"kind":"album","id":"1","title":"An Album","subtitle":"An Artist","artwork":"https://is1-ssl.mzstatic.com/image/thumb/a/source/{w}x{h}bb.jpg"}
                            ]},
                            {"kind":"tracks","title":"Top Songs","items":[
                              {"kind":"song","id":"s1","catalogId":"s1","title":"Track","subtitle":"Singer","artwork":"https://is1-ssl.mzstatic.com/image/thumb/b/source/{w}x{h}bb.jpg"}
                            ]},
                            {"kind":"square","title":"","items":[]},
                            {"kind":"square","title":"Videos","items":[
                              {"kind":"video","id":"v1","title":"Clip","subtitle":"Band","wideArtwork":"https://is1-ssl.mzstatic.com/image/thumb/v/source/{w}x{h}bb.jpg"}
                            ]}
                          ]
                        }
                    """.trimIndent(),
                ),
            ),
        )
        val feed = AppleRepository.home().getOrThrow()
        assertEquals(listOf("Made For You", "Top Songs", "Videos"), feed.shelves.map { it.title })
        assertNull(feed.continuation)
        assertTrue(feed.chips.isEmpty())

        val made = feed.shelves[0]
        assertEquals(ShelfLayout.CARDS, made.layout)
        assertEquals("am:playlist:pl.abc", made.items[0].browseId)
        assertNull(made.items[0].videoId)
        assertEquals(
            "https://is1-ssl.mzstatic.com/image/thumb/Music/x/source/600x600bb.jpg",
            made.items[0].thumbnailUrl,
        )
        assertEquals("am:album:1", made.items[1].browseId)

        val top = feed.shelves[1]
        assertEquals(ShelfLayout.LIST, top.layout)
        assertEquals("s1", top.items[0].videoId)
        assertNull(top.items[0].browseId)

        val videos = feed.shelves[2]
        assertEquals(ShelfLayout.VIDEO, videos.layout)
        assertEquals("v1", videos.items[0].videoId)
        assertTrue(videos.items[0].isVideo)
        assertEquals(
            "https://is1-ssl.mzstatic.com/image/thumb/v/source/720x405bb.jpg",
            videos.items[0].thumbnailUrl,
        )
    }

    @Test
    fun homeWithoutBridgeFailsHonestly(): Unit = runBlocking {
        CoreBridgeRegistry.install(null)
        val result = AppleRepository.home()
        assertTrue(result.isFailure)
    }

    @Test
    fun recentSongsBecomeRecentsShelf(): Unit = runBlocking {
        CoreBridgeRegistry.install(
            FakeBridge(
                replies = mapOf(
                    "recent" to """
                        {"songs":[
                          {"id":"s1","title":"One","artist":"A","album":"Al","artwork":"https://is1-ssl.mzstatic.com/image/thumb/1/source/{w}x{h}bb.jpg","durationMs":185000},
                          {"libraryId":"l.2","title":"Two","artist":"B"}
                        ]}
                    """.trimIndent(),
                ),
            ),
        )
        val shelf = AppleRepository.homeRecentlyPlayed().getOrThrow()
        assertEquals(AppleRepository.RECENT_TITLE, shelf?.title)
        assertEquals(ShelfLayout.LIST, shelf?.layout)
        assertEquals(listOf("s1", "l.2"), shelf?.items?.map { it.videoId })
        assertEquals("A", shelf?.items?.first()?.subtitle)

        val recent = AppleRepository.recents().getOrThrow()
        assertEquals(listOf("One", "Two"), recent.map { it.title })
        assertEquals("3:05", recent.first().durationText)
    }

    @Test
    fun searchMapsAllGroupsAndPromotesTopSong(): Unit = runBlocking {
        val bridge = FakeBridge(
            replies = mapOf(
                "search" to """
                    {
                      "term":"beatles",
                      "groups":[
                        {"key":"artists","items":[
                          {"kind":"artist","id":"136975","title":"The Beatles","subtitle":"Rock","artwork":"https://is1-ssl.mzstatic.com/image/thumb/a/source/{w}x{h}bb.jpg"}
                        ],"nextOffset":25},
                        {"key":"songs","items":[
                          {"kind":"song","id":"s1","title":"Hey Jude","subtitle":"The Beatles","artist":"The Beatles","album":"Past Masters","durationMs":431000,"explicit":false},
                          {"kind":"song","id":"s2","title":"Help!","subtitle":"The Beatles","artist":"The Beatles"}
                        ],"nextOffset":25},
                        {"key":"albums","items":[
                          {"kind":"album","id":"1441164376","title":"1","subtitle":"The Beatles"}
                        ]}
                      ]
                    }
                """.trimIndent(),
            ),
        )
        CoreBridgeRegistry.install(bridge)

        val page = AppleRepository.searchPage("beatles", SearchFilter.ALL).getOrThrow()
        assertTrue(bridge.calls.isNotEmpty())
        val top = page.rows.filterIsInstance<SearchResult.TopTrack>()
        assertEquals(listOf("Hey Jude"), top.map { it.song.title })
        assertEquals(431000L, top.first().song.durationMillis())
        val tracks = page.rows.filterIsInstance<SearchResult.Track>()
        assertEquals(listOf("Help!"), tracks.map { it.song.title })
        val browses = page.rows.filterIsInstance<SearchResult.Browse>().map { it.item }
        assertEquals(setOf("am:artist:136975", "am:album:1441164376"), browses.map { it.browseId }.toSet())
        assertEquals(BrowseType.ARTIST, browses.first { it.browseId.startsWith("am:artist:") }.type)
        assertEquals(BrowseType.ALBUM, browses.first { it.browseId.startsWith("am:album:") }.type)
        assertTrue(page.continuation != null)

        val cont = AppleRepository.searchContinuation(page.continuation!!, SearchFilter.ALL).getOrThrow()
        assertTrue(cont.rows.isNotEmpty())
        assertTrue(bridge.calls.last().second.contains("\"offset\":25"))
    }

    @Test
    fun searchFiltersChooseAppleTypes(): Unit = runBlocking {
        val bridge = FakeBridge(replies = mapOf("search" to """{"term":"x","groups":[]}"""))
        CoreBridgeRegistry.install(bridge)
        AppleRepository.searchPage("x", SearchFilter.SONGS).getOrThrow()
        assertTrue(bridge.calls.last().second.contains("\"types\":[\"songs\"]"))
        AppleRepository.searchPage("x", SearchFilter.VIDEOS).getOrThrow()
        assertTrue(bridge.calls.last().second.contains("\"types\":[\"music-videos\"]"))
        val before = bridge.calls.size
        val local = AppleRepository.searchPage("x", SearchFilter.LIBRARY).getOrThrow()
        assertTrue(local.rows.isEmpty())
        assertEquals(before, bridge.calls.size)
    }

    @Test
    fun suggestionsAndAccountReadCoreReplies(): Unit = runBlocking {
        CoreBridgeRegistry.install(
            FakeBridge(
                replies = mapOf(
                    "searchSuggestions" to """{"suggestions":["beatles","beat it"]}""",
                    "account" to """{"id":"acc","name":"Listener","region":"tr","default":true}""",
                ),
            ),
        )
        assertEquals(listOf("beatles", "beat it"), AppleRepository.searchSuggestions("bea").getOrThrow())
        val account = AppleRepository.account().getOrThrow()
        assertEquals("Listener", account.name)
        assertEquals("", account.email)
    }

    @Test
    fun resolveStreamReadsUrlHeadersAndFormat(): Unit = runBlocking {
        val bridge = FakeBridge(
            replies = mapOf(
                "streamUrl" to """
                    {"id":"1440857781","url":"http://127.0.0.1:4321/song/1440857781.m4a?kind=aac",
                     "headers":{"X-Test":"1"},"type":"m4a","codec":"alac","quality":"lossless",
                     "sampleRate":44100,"bitDepth":16,"durationMs":200000}
                """.trimIndent(),
            ),
        )
        CoreBridgeRegistry.install(bridge)
        val target = AppleRepository.resolveStream("1440857781", "lossless+headphones").getOrThrow()
        assertEquals("http://127.0.0.1:4321/song/1440857781.m4a?kind=aac", target.url)
        assertEquals(mapOf("X-Test" to "1"), target.headers)
        assertEquals("alac", target.codec)
        assertEquals("lossless", target.quality)
        assertEquals(44100, target.sampleRate)
        assertTrue(bridge.calls.last().second.contains("\"quality\":\"lossless+headphones\""))
        assertTrue(AppleRepository.resolveStream("  ", "high").isFailure)
    }

    @Test
    fun coreFailuresSurfaceAsFailedResults(): Unit = runBlocking {
        CoreBridgeRegistry.install(object : CoreBridge {
            override fun signedIn(): Boolean = true
            override suspend fun call(method: String, argsJson: String): String =
                throw CoreBridgeException("no_account", "Sign in to Apple Music first.", "no account")
        })
        val failure = assertFailsWith<CoreBridgeException> {
            AppleRepository.home().getOrThrow()
        }
        assertEquals("no_account", failure.code)
        assertEquals("Sign in to Apple Music first.", failure.message)
        assertIs<Exception>(failure)
    }
}
