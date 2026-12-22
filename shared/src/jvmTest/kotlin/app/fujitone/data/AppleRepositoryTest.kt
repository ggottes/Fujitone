package app.fujitone.data

import app.fujitone.data.model.BrowseType
import app.fujitone.data.model.LikeStatus
import app.fujitone.data.model.SearchFilter
import app.fujitone.data.model.SearchResult
import app.fujitone.data.model.ShelfLayout
import app.fujitone.data.model.UiState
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
        assertEquals("TR", account.storefront)
        assertEquals(null, account.subscriptionActive)
    }

    @Test
    fun accountPrefersAppleMusicProfileNameAndCarriesProfileFields(): Unit = runBlocking {
        CoreBridgeRegistry.install(
            FakeBridge(
                replies = mapOf(
                    "account" to """
                        {"id":"acc","name":"listener@example.com","displayName":"Ada Lovelace",
                         "avatarUrl":"https://is1-ssl.mzstatic.com/avatar/300x300.jpg","region":"tr",
                         "subscriptionActive":true,"subscriptionState":"active"}
                    """.trimIndent(),
                ),
            ),
        )
        val account = AppleRepository.account().getOrThrow()
        assertEquals("Ada Lovelace", account.name)
        assertEquals("https://is1-ssl.mzstatic.com/avatar/300x300.jpg", account.thumbnailUrl)
        assertEquals("TR", account.storefront)
        assertEquals(true, account.subscriptionActive)
        assertEquals("active", account.subscriptionState)
    }

    @Test
    fun accountFallsBackToAppleIdWithoutProfileName(): Unit {
        assertEquals("listener@example.com", app.fujitone.data.model.accountDisplayName("", "listener@example.com"))
        assertEquals("listener@example.com", app.fujitone.data.model.accountDisplayName("   ", " listener@example.com "))
        assertEquals("Ada", app.fujitone.data.model.accountDisplayName(" Ada ", "listener@example.com"))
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
    fun libraryMapsLikedSongsShelvesAndLikedCard(): Unit = runBlocking {
        CoreBridgeRegistry.install(
            FakeBridge(
                replies = mapOf(
                    "library" to """
                        {"liked":[{"id":"s1","title":"One","artist":"A","artwork":"https://is1-ssl.mzstatic.com/image/thumb/1/source/{w}x{h}bb.jpg"}],
                         "songs":[{"id":"s2","title":"Two","artist":"B"}],
                         "sections":[{"kind":"square","title":"Albums","items":[
                           {"kind":"album","id":"l.1","catalogId":"111","title":"An Album","subtitle":"Artist"}
                         ]}]}
                    """.trimIndent(),
                ),
            ),
        )
        val page = AppleRepository.library().getOrThrow()
        assertEquals(listOf("One"), page.likedSongs.map { it.title })
        assertEquals(listOf("Two"), page.librarySongs.map { it.title })
        assertEquals(listOf("Liked Songs", "Albums"), page.shelves.map { it.title })
        assertEquals(AppleRepository.LIKED_MUSIC, page.shelves[0].items.single().browseId)
        assertEquals("am:album:111", page.shelves[1].items.single().browseId)

        val liked = AppleRepository.browseSongs(AppleRepository.LIKED_MUSIC).getOrThrow()
        assertEquals(listOf("One"), liked.songs.map { it.title })
    }

    @Test
    fun detailPagesMapSongsHeaderAndDescription(): Unit = runBlocking {
        val bridge = FakeBridge(
            replies = mapOf(
                "page" to """
                    {"title":"Abbey Road","subtitle":"The Beatles · 1969","description":"Notes",
                     "imageUrl":"https://is1-ssl.mzstatic.com/image/thumb/a/source/{w}x{h}bb.jpg",
                     "sections":[
                       {"kind":"tracks","items":[
                         {"kind":"song","id":"s1","catalogId":"s1","title":"Come Together","artist":"The Beatles",
                          "album":"Abbey Road","artistId":"a1","albumId":"al1","durationMs":259000}
                       ]},
                       {"kind":"square","title":"More by The Beatles","items":[{"kind":"album","id":"2","title":"Let It Be"}]}
                     ]}
                """.trimIndent(),
            ),
        )
        CoreBridgeRegistry.install(bridge)
        val page = AppleRepository.browseSongs("am:album:123").getOrThrow()
        assertEquals(listOf("Come Together"), page.songs.map { it.title })
        assertEquals("Abbey Road", page.header?.title)
        assertEquals("The Beatles · 1969", page.header?.subtitle)
        assertTrue(page.header?.thumbnailUrl?.endsWith("/600x600bb.jpg") == true)
        assertEquals("Notes", page.description)
        assertEquals("am:artist:a1", page.songs.single().artistId)
        assertEquals("am:album:al1", page.songs.single().albumId)
        assertTrue(bridge.calls.last().second.contains("\"kind\":\"album\""))
        assertTrue(bridge.calls.last().second.contains("\"id\":\"123\""))

        assertTrue(AppleRepository.browseSongs("local:page").getOrThrow().songs.isEmpty())
    }

    @Test
    fun artistPageKeepsTopSongsAndAlbumShelves(): Unit = runBlocking {
        CoreBridgeRegistry.install(
            FakeBridge(
                replies = mapOf(
                    "page" to """
                        {"title":"The Beatles","description":"Bio",
                         "imageUrl":"https://is1-ssl.mzstatic.com/image/thumb/ar/source/{w}x{h}bb.jpg",
                         "sections":[
                           {"kind":"tracks","items":[{"kind":"song","id":"s1","title":"Hey Jude","artist":"The Beatles"}]},
                           {"kind":"square","title":"Albums","items":[{"kind":"album","id":"2","title":"Let It Be"}]}
                         ]}
                    """.trimIndent(),
                ),
            ),
        )
        val artist = AppleRepository.artistPage("am:artist:136975").getOrThrow()
        assertEquals(listOf("Hey Jude"), artist.songs.map { it.title })
        assertEquals(listOf("Albums"), artist.sections.map { it.title })
        assertEquals("Albums", artist.sections.single().title)
        assertEquals("The Beatles", artist.name)
        assertEquals("Bio", artist.description)
        assertTrue(artist.thumbnailUrl?.endsWith("/600x600bb.jpg") == true)
    }

    @Test
    fun exploreAndRadioTabsReadAppleGroupings(): Unit = runBlocking {
        CoreBridgeRegistry.install(
            FakeBridge(
                replies = mapOf(
                    "grouping" to """
                        {"title":"New","sections":[
                          {"kind":"hero","title":"Featured","items":[
                            {"kind":"playlist","id":"pl.1","title":"New Music","subtitle":"Apple Music"}
                          ]},
                          {"kind":"square","title":"Latest Songs","items":[
                            {"kind":"song","id":"s1","title":"Fresh","subtitle":"Artist"}
                          ]}
                        ]}
                    """.trimIndent(),
                ),
            ),
        )
        val sections = AppleRepository.moodAndGenres().getOrThrow()
        assertEquals(listOf("New"), sections.map { it.title })
        assertEquals(listOf("Featured", "Latest Songs"), sections.single().items.map { it.title })
        assertEquals(listOf("am:new:0", "am:new:1"), sections.single().items.map { it.browseId })

        val shelves = AppleRepository.moodGenreShelves("am:new:1", null).getOrThrow()
        assertEquals(listOf("Latest Songs"), shelves.map { it.title })
        assertEquals("s1", shelves.single().items.single().videoId)

        val mixes = AppleRepository.mixedForYouKeyed().getOrThrow()
        assertEquals(
            listOf("am:playlist:pl.1", "s1"),
            mixes.map { it.item.browseId ?: it.item.videoId },
        )
        assertEquals("Fresh", mixes.last().englishTitle)
    }

    @Test
    fun radioSeedAndFavoriteHeartCallCore(): Unit = runBlocking {
        val bridge = FakeBridge(
            replies = mapOf(
                "radio" to """
                    {"songs":[{"id":"seed","title":"Seed","artist":"A"},{"id":"r1","title":"Next","artist":"B"}]}
                """.trimIndent(),
                "rate" to "{}",
            ),
        )
        CoreBridgeRegistry.install(bridge)
        assertEquals(listOf("Next"), AppleRepository.radio("seed").getOrThrow().map { it.title })
        assertTrue(bridge.calls.last().second.contains("\"seedId\":\"seed\""))

        AppleRepository.rate("s1", LikeStatus.LIKE).getOrThrow()
        assertTrue(bridge.calls.last().second.contains("\"on\":true"))
        AppleRepository.rate("s1", LikeStatus.INDIFFERENT).getOrThrow()
        assertTrue(bridge.calls.last().second.contains("\"on\":false"))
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

    @Test
    fun detailPageMapsEditorialSectionsKindLinksAndTracks(): Unit = runBlocking {
        val bridge = FakeBridge(
            replies = mapOf(
                "page" to """
                    {"kind":"curator","title":"Apple Music Pop","subtitle":"Curator","description":"The best pop.",
                     "imageUrl":"https://is1-ssl.mzstatic.com/image/thumb/c/source/{w}x{h}bb.jpg",
                     "sections":[
                       {"kind":"hero","title":"Featured","items":[
                         {"kind":"playlist","id":"pl.1","title":"Pop Hits","subtitle":"Apple Music"},
                         {"kind":"link","id":"l1","title":"Charts","url":"https://music.apple.com/us/charts",
                          "targetKind":"charts","targetId":"","targetGenreId":"20","targetPath":"/charts"},
                         {"kind":"link","id":"l2","title":"External","url":"https://example.test/page"}
                       ]},
                       {"kind":"tracks","items":[
                         {"kind":"song","id":"s1","catalogId":"s1","title":"One","artist":"A"}
                       ]},
                       {"kind":"text","title":"","subtitle":"Words about pop."}
                     ]}
                """.trimIndent(),
            ),
        )
        CoreBridgeRegistry.install(bridge)
        val page = AppleRepository.detailPage("am:curator:123").getOrThrow()
        assertEquals("am:curator:123", page.browseId)
        assertEquals("curator", page.kind)
        assertEquals("Apple Music Pop", page.title)
        assertEquals("Curator", page.subtitle)
        assertEquals("The best pop.", page.description)
        assertEquals(BrowseType.OTHER, page.type)
        assertTrue(page.thumbnailUrl?.endsWith("/600x600bb.jpg") == true)
        assertTrue(bridge.calls.last().second.contains("\"kind\":\"curator\""))
        assertTrue(bridge.calls.last().second.contains("\"id\":\"123\""))

        val songs = assertIs<UiState.Success<List<app.fujitone.data.model.Song>>>(page.songs).data
        assertEquals(listOf("One"), songs.map { it.title })
        assertEquals(2, page.sections.size)
        val hero = page.sections[0]
        assertEquals("hero", hero.style)
        assertEquals(listOf("am:playlist:pl.1", "am:charts:20", "am:url:https://example.test/page"), hero.items.map { it.browseId })
        assertEquals("text", page.sections[1].style)
        assertEquals("Words about pop.", page.sections[1].subtitle)
    }

    @Test
    fun detailPageWorksForTracksOnlySectionsOnlyAndEmptyPages(): Unit = runBlocking {
        fun reply(json: String) = CoreBridgeRegistry.install(
            FakeBridge(replies = mapOf("page" to json)),
        )
        reply("""{"kind":"station","title":"Apple Music 1","sections":[{"kind":"tracks","items":[{"kind":"song","id":"s1","title":"One","artist":"A"}]}]}""")
        val station = AppleRepository.detailPage("am:station:ra.1").getOrThrow()
        assertEquals("station", station.kind)
        assertEquals(listOf("One"), assertIs<UiState.Success<List<app.fujitone.data.model.Song>>>(station.songs).data.map { it.title })
        assertTrue(station.sections.isEmpty())

        reply("""{"kind":"room","title":"Room","sections":[{"kind":"hero","title":"","items":[{"kind":"playlist","id":"pl.1","title":"Mix"}]}]}""")
        val room = AppleRepository.detailPage("am:room:r.1").getOrThrow()
        assertEquals("room", room.kind)
        assertTrue(assertIs<UiState.Success<List<app.fujitone.data.model.Song>>>(room.songs).data.isEmpty())
        assertEquals(1, room.sections.size)

        reply("""{"kind":"grouping","title":"Empty"}""")
        val empty = AppleRepository.detailPage("am:grouping:music").getOrThrow()
        assertEquals("grouping", empty.kind)
        assertTrue(assertIs<UiState.Success<List<app.fujitone.data.model.Song>>>(empty.songs).data.isEmpty())
        assertTrue(empty.sections.isEmpty())
    }

    @Test
    fun detailPageSurfacesCoreFailures(): Unit = runBlocking {
        CoreBridgeRegistry.install(object : CoreBridge {
            override fun signedIn(): Boolean = true
            override suspend fun call(method: String, argsJson: String): String =
                throw CoreBridgeException("no_account", "Sign in to Apple Music first.", "no account")
        })
        val failure = assertFailsWith<CoreBridgeException> {
            AppleRepository.detailPage("am:album:1").getOrThrow()
        }
        assertEquals("no_account", failure.code)
    }

    @Test
    fun appleIdsRouteKindsToTheirDestinations(): Unit = runBlocking {
        assertEquals(BrowseType.ALBUM, AppleIds.browseType("am:album:1"))
        assertEquals(BrowseType.ARTIST, AppleIds.browseType("am:artist:1"))
        assertEquals(BrowseType.PLAYLIST, AppleIds.browseType("am:playlist:pl.1"))
        assertEquals(BrowseType.OTHER, AppleIds.browseType("am:station:ra.1"))
        assertEquals(BrowseType.OTHER, AppleIds.browseType("am:room:r.1"))
        assertEquals(BrowseType.OTHER, AppleIds.browseType("am:charts:20"))
        assertEquals(BrowseType.OTHER, AppleIds.browseType("am:label:1"))
        assertEquals(BrowseType.OTHER, AppleIds.browseType("am:artist-view:1"))
        assertNull(AppleIds.browseType("VLLM"))

        assertEquals(
            AppleIds.ShelfDestination.SONG,
            AppleIds.shelfDestination(hasSong = true, browseId = "am:album:1"),
        )
        assertEquals(
            AppleIds.ShelfDestination.EDITORIAL_PAGE,
            AppleIds.shelfDestination(hasSong = false, browseId = "am:room:r.1"),
        )
        assertEquals(
            AppleIds.ShelfDestination.EDITORIAL_PAGE,
            AppleIds.shelfDestination(hasSong = false, browseId = "am:charts:20"),
        )
        assertEquals(
            AppleIds.ShelfDestination.EDITORIAL_PAGE,
            AppleIds.shelfDestination(hasSong = false, browseId = "am:label:1"),
        )
        assertEquals(
            AppleIds.ShelfDestination.EXTERNAL_URL,
            AppleIds.shelfDestination(hasSong = false, browseId = "am:url:https://example.test/x"),
        )
        assertEquals(
            AppleIds.ShelfDestination.DETAIL,
            AppleIds.shelfDestination(hasSong = false, browseId = "am:album:1"),
        )
        assertEquals(
            AppleIds.ShelfDestination.DETAIL,
            AppleIds.shelfDestination(hasSong = false, browseId = "am:station:ra.1"),
        )
        assertEquals(
            AppleIds.ShelfDestination.NONE,
            AppleIds.shelfDestination(hasSong = false, browseId = "am:link:nothing"),
        )
        assertEquals(
            AppleIds.ShelfDestination.NONE,
            AppleIds.shelfDestination(hasSong = false, browseId = null),
        )
    }

    @Test
    fun artistDetailPageKeepsTopSongsAndAlbumShelves(): Unit = runBlocking {
        CoreBridgeRegistry.install(
            FakeBridge(
                replies = mapOf(
                    "page" to """
                        {"kind":"artist","title":"The Beatles","description":"Bio",
                         "sections":[
                           {"kind":"tracks","items":[{"kind":"song","id":"s1","title":"Hey Jude","artist":"The Beatles"}]},
                           {"kind":"square","title":"Albums","items":[{"kind":"album","id":"2","title":"Let It Be"}]}
                         ]}
                    """.trimIndent(),
                ),
            ),
        )
        val page = AppleRepository.detailPage("am:artist:136975").getOrThrow()
        assertEquals(BrowseType.ARTIST, page.type)
        assertEquals("artist", page.kind)
        assertEquals(listOf("Hey Jude"), assertIs<UiState.Success<List<app.fujitone.data.model.Song>>>(page.songs).data.map { it.title })
        assertEquals(listOf("Albums"), page.sections.map { it.title })
    }
}
