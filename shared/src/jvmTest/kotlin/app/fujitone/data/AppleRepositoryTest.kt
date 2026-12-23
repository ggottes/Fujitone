package app.fujitone.data

import app.fujitone.data.model.BrowseType
import app.fujitone.data.model.LikeStatus
import app.fujitone.data.model.SearchFilter
import app.fujitone.data.model.SearchResult
import app.fujitone.data.model.ShelfLayout
import app.fujitone.data.model.Song
import app.fujitone.data.model.UiState
import app.fujitone.data.model.durationMillis
import kotlinx.coroutines.runBlocking
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AppleRepositoryTest {

    private class FakeBridge(
        private val signedIn: Boolean = true,
        private val replies: Map<String, String> = emptyMap(),
        private val responder: ((String, String) -> String)? = null,
    ) : CoreBridge {
        val calls = mutableListOf<Pair<String, String>>()

        override fun signedIn(): Boolean = signedIn

        override suspend fun call(method: String, argsJson: String): String {
            calls += method to argsJson
            return responder?.invoke(method, argsJson) ?: replies[method] ?: error("unexpected call $method")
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
    fun searchLandingMapsSectionsToShelves(): Unit = runBlocking {
        val bridge = FakeBridge(
            replies = mapOf(
                "searchLanding" to """
                    {
                      "title":"Search",
                      "sections":[
                        {"kind":"brick","title":"Categories","items":[
                          {"kind":"link","id":"grouping:123","title":"Pop","subtitle":"Category","targetKind":"grouping","targetId":"123"}
                        ]},
                        {"kind":"square","title":"Activities","items":[
                          {"kind":"playlist","id":"pl.1","title":"Chill Mix","subtitle":"Apple Music"}
                        ]},
                        {"kind":"square","title":"Empty","items":[]}
                      ]
                    }
                """.trimIndent(),
            ),
        )
        CoreBridgeRegistry.install(bridge)
        val shelves = AppleRepository.searchLanding().getOrThrow()
        assertEquals("searchLanding", bridge.calls.last().first)
        assertEquals(listOf("Categories", "Activities"), shelves.map { it.title })
        assertEquals("Pop", shelves[0].items.single().title)
        assertTrue(shelves[0].items.single().browseId != null)
        assertEquals("Chill Mix", shelves[1].items.single().title)
        assertEquals("am:playlist:pl.1", shelves[1].items.single().browseId)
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
                     "sampleRate":44100,"bitDepth":16,"durationMs":200000,"size":12345678,
                     "soundCheckGainDb":-2.5,"loudnessLkfs":-11.5}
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
        assertEquals(12_345_678L, target.size)
        assertEquals(-2.5, target.soundCheckGainDb, 0.0)
        assertEquals(-11.5, target.loudnessLkfs, 0.0)
        assertTrue(bridge.calls.last().second.contains("\"quality\":\"lossless+headphones\""))
        assertTrue(AppleRepository.resolveStream("  ", "high").isFailure)
    }

    @Test
    fun resolveStreamSendsQualityPolicyAndReadsSelectionFacts(): Unit = runBlocking {
        val bridge = FakeBridge(
            replies = mapOf(
                "streamUrl" to """
                    {"id":"1440857781","url":"http://127.0.0.1:4321/song.m4a","codec":"alac",
                     "quality":"lossless","requestedQuality":"hires","noAtmos":true,"policyMode":"strict",
                     "sampleRate":48000,"bitDepth":24}
                """.trimIndent(),
            ),
        )
        CoreBridgeRegistry.install(bridge)
        val policy = AppleQualityPolicy(mode = "strict", maxSampleRate = 48_000, maxBitDepth = 24)
        val target = AppleRepository.resolveStream("1440857781", "hires", policy).getOrThrow()
        val args = bridge.calls.last().second
        assertTrue(args.contains("\"policy\""), "policy must be sent on the streamUrl call: $args")
        assertTrue(args.contains("\"mode\":\"strict\""))
        assertTrue(args.contains("\"maxSampleRate\":48000"))
        assertTrue(args.contains("\"maxBitDepth\":24"))
        assertFalse(args.contains("\"maxBitRate\""), "zero limits are omitted")
        assertTrue(target.noAtmos)
        assertEquals("strict", target.policyMode)
        assertEquals("lossless", target.quality)

        val plainBridge = FakeBridge(
            replies = mapOf(
                "streamUrl" to """{"id":"1440857781","url":"http://127.0.0.1:4321/song.m4a","quality":"high"}""",
            ),
        )
        CoreBridgeRegistry.install(plainBridge)
        val plain = AppleRepository.resolveStream("1440857781", "high").getOrThrow()
        assertEquals("", plain.policyMode)
        assertFalse(plain.noAtmos)
        assertFalse(
            plainBridge.calls.last().second.contains("\"policy\""),
            "no policy object when the caller did not ask for one",
        )
    }

    @Test
    fun libraryMapsLikedSongsShelvesAndLikedCard(): Unit = runBlocking {
        val bridge = FakeBridge(
            replies = mapOf(
                "library" to """
                    {"liked":[{"id":"s1","title":"One","artist":"A","artwork":"https://is1-ssl.mzstatic.com/image/thumb/1/source/{w}x{h}bb.jpg"}],
                     "songs":[{"id":"s2","title":"Two","artist":"B"}],
                     "sections":[{"kind":"square","title":"Albums","items":[
                       {"kind":"album","id":"l.1","catalogId":"111","title":"An Album","subtitle":"Artist"}
                     ]}]}
                """.trimIndent(),
            ),
        )
        CoreBridgeRegistry.install(bridge)
        val page = AppleRepository.library().getOrThrow()
        assertEquals(listOf("One"), page.likedSongs.map { it.title })
        assertEquals(listOf("Two"), page.librarySongs.map { it.title })
        assertEquals(listOf("Liked Songs", "Albums"), page.shelves.map { it.title })
        assertEquals(AppleRepository.LIKED_MUSIC, page.shelves[0].items.single().browseId)
        assertEquals("am:album:111", page.shelves[1].items.single().browseId)

        val liked = AppleRepository.browseSongs(AppleRepository.LIKED_MUSIC).getOrThrow()
        // Liked Music is the library's favorites listing (kind=songs, favorites=true).
        assertEquals(listOf("Two"), liked.songs.map { it.title })
        val lastCall = bridge.calls.last()
        assertEquals("library", lastCall.first)
        assertTrue(lastCall.second.contains("\"favorites\":true"))
    }

    @Test
    fun libraryKindPagesSortsAndContinues(): Unit = runBlocking {
        val bridge = FakeBridge(
            replies = mapOf(
                "library" to """
                    {"kind":"albums","items":[
                       {"kind":"album","id":"111","catalogId":"111","libraryId":"l.1","title":"An Album","subtitle":"Artist","pinned":true}
                     ],"total":3,"hasMore":true,"next":"2"}
                """.trimIndent(),
                "libraryPins" to """
                    {"pins":[{"kind":"playlist","id":"p.9","libraryId":"p.9","title":"Pinned","pinned":true}]}
                """.trimIndent(),
            ),
        )
        CoreBridgeRegistry.install(bridge)
        val page = AppleRepository.libraryKind("albums", sort = "title", limit = 2).getOrThrow()
        assertEquals(listOf("An Album"), page.items.map { it.title })
        assertEquals("l.1", page.items.single().libraryId)
        assertTrue(page.items.single().pinned)
        assertTrue(page.continuation != null)
        val args = bridge.calls.last().second
        assertTrue(args.contains("\"kind\":\"albums\""))
        assertTrue(args.contains("\"sort\":\"title\""))
        assertTrue(args.contains("\"limit\":2"))

        val more = AppleRepository.libraryKindMore(page.continuation!!).getOrThrow()
        assertEquals(listOf("An Album"), more.items.map { it.title })
        assertTrue(bridge.calls.last().second.contains("\"offset\":2"))

        val pins = AppleRepository.libraryPins().getOrThrow()
        assertEquals(listOf("p.9"), pins.map { it.libraryId })
        assertEquals("am:playlist:p.9", pins.single().browseId)
    }

    @Test
    fun libraryMutationsCallBridgeWithExpectedArgs(): Unit = runBlocking {
        val bridge = FakeBridge(
            replies = mapOf(
                "libraryPin" to "{}",
                "librarySave" to """{"id":"l.55"}""",
                "playlist" to """{"id":"p.77"}""",
                "library" to """{"items":[],"songs":[],"next":"","hasMore":false}""",
            ),
        )
        CoreBridgeRegistry.install(bridge)
        assertTrue(AppleRepository.setPin("l.1", true, after = "l.2").isSuccess)
        assertTrue(bridge.calls.last().second.contains("\"id\":\"l.1\""))
        assertTrue(bridge.calls.last().second.contains("\"after\":\"l.2\""))
        assertEquals("l.55", AppleRepository.setLibrarySaved("album", "111", true).getOrThrow())
        assertTrue(bridge.calls.last().second.contains("\"kind\":\"album\""))
        val created = AppleRepository.createPlaylist("Road Trip", app.fujitone.data.model.PlaylistPrivacy.PRIVATE, listOf("s1", "s2")).getOrThrow()
        assertEquals("p.77", created)
        // create then addTracks
        assertTrue(bridge.calls.any { it.second.contains("\"op\":\"addTracks\"") && it.second.contains("\"trackIds\":[\"s1\",\"s2\"]") })
        assertTrue(AppleRepository.renamePlaylist("p.77", "New Name").isSuccess)
        assertTrue(bridge.calls.last().second.contains("\"op\":\"rename\""))
        assertTrue(AppleRepository.removeFromPlaylist("p.77", listOf("x" to "s9")).isSuccess)
        assertTrue(bridge.calls.last().second.contains("\"op\":\"removeTracks\""))
        assertTrue(AppleRepository.deletePlaylist("p.77").isSuccess)
        assertTrue(bridge.calls.last().second.contains("\"op\":\"delete\""))
    }

    @Test
    fun songMenuRatingsLibraryWritesAndPlaylistOwnershipCallTheBridge(): Unit = runBlocking {
        val bridge = FakeBridge(
            responder = { method, _ ->
                when (method) {
                    "songMenu" -> """{"likeStatus":1,"inLibrary":true,"removeFromLibraryToken":"i.5"}"""
                    "rate" -> "{}"
                    "librarySave" -> """{"id":"i.5"}"""
                    "playlist" -> "{}"
                    "playlistOwned" -> """{"owned":true}"""
                    else -> error("unexpected call $method")
                }
            },
        )
        CoreBridgeRegistry.install(bridge)

        val menu = AppleRepository.songMenu("111").getOrThrow()
        assertEquals(LikeStatus.LIKE, menu.likeStatus)
        assertTrue(menu.inLibrary)
        assertEquals("i.5", menu.removeFromLibraryToken)
        assertEquals(null, menu.addToLibraryToken)

        assertTrue(AppleRepository.rate("111", LikeStatus.DISLIKE).isSuccess)
        val rateArgs = bridge.calls.last().second
        assertTrue(rateArgs.contains("\"status\":\"DISLIKE\""))
        assertTrue(rateArgs.contains("\"on\":false"))

        assertTrue(AppleRepository.setLibraryStatus("i.5").isSuccess)
        assertEquals("librarySave", bridge.calls.last().first)
        val saveArgs = bridge.calls.last().second
        assertTrue(saveArgs.contains("\"kind\":\"song\""))
        assertTrue(saveArgs.contains("\"id\":\"i.5\""))
        assertTrue(saveArgs.contains("\"on\":false"))

        assertEquals(true, AppleRepository.playlistOwned("am:playlist:p.9").getOrThrow())
        assertTrue(bridge.calls.last().second.contains("\"id\":\"p.9\""))
        assertEquals(false, AppleRepository.playlistOwned("am:playlist:pl.9").getOrThrow())
        assertEquals(null, AppleRepository.playlistOwned("am:album:9").getOrThrow())

        assertTrue(
            AppleRepository.reorderPlaylist("p.9", listOf("i.1", "i.2", "i.3"), listOf("i.3", "i.1", "i.2")).isSuccess,
        )
        assertEquals("playlist", bridge.calls.last().first)
        val reorderArgs = bridge.calls.last().second
        assertTrue(reorderArgs.contains("\"op\":\"reorder\""))
        assertTrue(reorderArgs.contains("\"current\":[\"i.1\",\"i.2\",\"i.3\"]"))
        assertTrue(reorderArgs.contains("\"target\":[\"i.3\",\"i.1\",\"i.2\"]"))
        val callsBefore = bridge.calls.size
        assertTrue(
            AppleRepository.reorderPlaylist("p.9", listOf("i.1", "i.2"), listOf("i.1", "i.2")).isSuccess,
        )
        assertEquals(callsBefore, bridge.calls.size)
    }

    @Test
    fun detailPageCarriesOwnershipForLibraryPlaylists(): Unit = runBlocking {
        CoreBridgeRegistry.install(
            FakeBridge(
                replies = mapOf(
                    "page" to """
                        {"kind":"playlist","title":"Mine","owned":true,
                         "sections":[{"kind":"tracks","items":[]}]}
                    """.trimIndent(),
                ),
            ),
        )
        assertEquals(true, AppleRepository.detailPage("am:playlist:p.9").getOrThrow().owned)
        assertEquals(true, AppleRepository.browseSongs("am:playlist:p.9").getOrThrow().owned)
    }

    @Test
    fun detailPageCarriesLibraryStateForAlbums(): Unit = runBlocking {
        CoreBridgeRegistry.install(
            FakeBridge(
                replies = mapOf(
                    "page" to """
                        {"kind":"album","title":"Abbey Road","inLibrary":true,"libraryId":"l.42",
                         "sections":[{"kind":"tracks","items":[]}]}
                    """.trimIndent(),
                ),
            ),
        )
        val page = AppleRepository.detailPage("am:album:42").getOrThrow()
        assertEquals("l.42", page.library?.playlistId)
        assertEquals(true, page.library?.saved)
    }

    @Test
    fun releaseLibraryStateReadsAnAlbumsSavedFlag(): Unit = runBlocking {
        CoreBridgeRegistry.install(
            FakeBridge(
                replies = mapOf(
                    "page" to """
                        {"kind":"album","title":"Abbey Road","inLibrary":false,"libraryId":"l.42",
                         "sections":[]}
                    """.trimIndent(),
                ),
            ),
        )
        val state = AppleRepository.releaseLibraryState("am:album:42").getOrThrow()
        assertEquals("l.42", state?.playlistId)
        assertEquals(false, state?.saved)
    }

    @Test
    fun releaseLibraryStateIgnoresNonReleasePages(): Unit = runBlocking {
        val bridge = FakeBridge(replies = mapOf("page" to """{"kind":"artist","title":"A"}"""))
        CoreBridgeRegistry.install(bridge)
        assertEquals(null, AppleRepository.releaseLibraryState("am:artist:42").getOrThrow())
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
            AppleIds.ShelfDestination.STATION,
            AppleIds.shelfDestination(hasSong = false, browseId = "am:station:ra.1"),
        )
        // A live broadcast keeps its own page instead of starting a station queue.
        assertEquals(
            AppleIds.ShelfDestination.DETAIL,
            AppleIds.shelfDestination(hasSong = false, browseId = "am:station:ra.live", isLive = true),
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
    fun stationNextMapsSongsAndTrimsStationId(): Unit = runBlocking {
        val bridge = FakeBridge(
            replies = mapOf(
                "stationNext" to """
                    {"songs":[
                      {"id":"s1","title":"Next One","artist":"Artist","album":"Album","artwork":"https://art/1"},
                      {"id":"s2","title":"Next Two","artist":"Artist"}
                    ]}
                """.trimIndent(),
            ),
        )
        CoreBridgeRegistry.install(bridge)
        val songs = AppleRepository.stationNext("  ra.u-123 ", limit = 25).getOrThrow()
        assertEquals(listOf("Next One", "Next Two"), songs.map { it.title })
        assertEquals("stationNext", bridge.calls.last().first)
        val args = bridge.calls.last().second
        assertTrue(args.contains("\"stationId\":\"ra.u-123\""), args)
        assertTrue(args.contains("\"limit\":25"), args)
        assertTrue(AppleRepository.stationNext("   ").getOrThrow().isEmpty())
    }

    @Test
    fun personalStationsMapsStationsAndDropsBlankIds(): Unit = runBlocking {
        CoreBridgeRegistry.install(
            FakeBridge(
                replies = mapOf(
                    "personalStations" to """
                        {"stations":[
                          {"id":"ra.u-1","name":"Mertcan's Station","subtitle":"Made for You",
                           "artworkUrl":"https://is1-ssl.mzstatic.com/image/thumb/Music/a/source/{w}x{h}bb.jpg",
                           "wideUrl":"https://is1-ssl.mzstatic.com/image/thumb/Music/w/source/{w}x{h}bb.jpg"},
                          {"id":"  ","name":"No Id"},
                          {"id":"ra.2","wideUrl":"https://is1-ssl.mzstatic.com/image/thumb/Music/b/source/{w}x{h}bb.jpg","live":true}
                        ]}
                    """.trimIndent(),
                ),
            ),
        )
        val stations = AppleRepository.personalStations().getOrThrow()
        assertEquals(listOf("ra.u-1", "ra.2"), stations.map { it.id })
        val first = stations[0]
        assertEquals("Mertcan's Station", first.name)
        assertEquals("Made for You", first.subtitle)
        assertTrue(first.artworkUrl!!.contains("600x600bb"), first.artworkUrl)
        assertEquals(false, first.live)
        assertTrue(stations[1].live)
        assertTrue(stations[1].wideUrl!!.contains("720x405bb"), stations[1].wideUrl)
    }

    @Test
    fun liveStationCardsCarryTheLiveFlag(): Unit = runBlocking {
        CoreBridgeRegistry.install(
            FakeBridge(
                replies = mapOf(
                    "home" to """
                        {"sections":[
                          {"kind":"live","title":"On Air","items":[
                            {"kind":"station","id":"ra.live","title":"Apple Music 1","subtitle":"Live","isLive":true},
                            {"kind":"station","id":"ra.u-1","title":"Your Station","subtitle":"Made for You"}
                          ]}
                        ]}
                    """.trimIndent(),
                ),
            ),
        )
        val items = AppleRepository.home().getOrThrow().shelves.single().items
        assertTrue(items[0].isLive)
        assertEquals("am:station:ra.live", items[0].browseId)
        assertFalse(items[1].isLive)
        assertEquals("am:station:ra.u-1", items[1].browseId)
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

    @Test
    fun appleIdsEncodeAndParsePageTargetsWithExtras(): Unit {
        assertEquals("am:album:1", AppleIds.encodeTarget("album", id = "1"))
        assertEquals("am:charts:20", AppleIds.encodeTarget("charts", genreId = "20"))
        assertEquals("am:charts:34", AppleIds.encodeTarget("charts"))

        val viewId = AppleIds.encodeTarget(
            "view",
            id = "99",
            view = "top-releases",
            resourceType = "record-labels",
        )
        val view = AppleIds.targetOf(viewId) ?: error("view target")
        assertEquals("view", view.kind)
        assertEquals("99", view.id)
        assertEquals("top-releases", view.view)
        assertEquals("record-labels", view.resourceType)
        assertEquals("99", AppleIds.idOf(viewId))

        val chartId = AppleIds.encodeTarget("chart", path = "/v1/catalog/us/charts?chart=songs&l=en")
        val chart = AppleIds.targetOf(chartId) ?: error("chart target")
        assertEquals("chart", chart.kind)
        assertEquals("", chart.id)
        assertEquals("/v1/catalog/us/charts?chart=songs&l=en", chart.path)
        assertEquals("", AppleIds.idOf(chartId))

        val artistView = AppleIds.targetOf(
            AppleIds.encodeTarget("artist-view", id = "9", view = "full-albums", next = "/next?offset=20&l=en"),
        ) ?: error("artist-view target")
        assertEquals("artist-view", artistView.kind)
        assertEquals("9", artistView.id)
        assertEquals("full-albums", artistView.view)
        assertEquals("/next?offset=20&l=en", artistView.next)

        assertNull(AppleIds.targetOf("local:page"))
        val web = AppleIds.encode(AppleIds.URL_KIND, "https://example.test/x?y=1")
        assertEquals("https://example.test/x?y=1", AppleIds.idOf(web))
        assertEquals(AppleIds.ShelfDestination.EXTERNAL_URL, AppleIds.shelfDestination(hasSong = false, browseId = web))
        assertEquals(
            AppleIds.ShelfDestination.EDITORIAL_PAGE,
            AppleIds.shelfDestination(hasSong = false, browseId = artistView.let { AppleIds.encodeTarget("artist-view", id = "9", view = "full-albums") }),
        )
        assertEquals(
            AppleIds.ShelfDestination.EDITORIAL_PAGE,
            AppleIds.shelfDestination(hasSong = false, browseId = chartId),
        )
        assertEquals(
            AppleIds.ShelfDestination.DETAIL,
            AppleIds.shelfDestination(hasSong = false, browseId = "am:song:1"),
        )
        assertEquals(
            AppleIds.ShelfDestination.NONE,
            AppleIds.shelfDestination(hasSong = false, browseId = "am:link:l1"),
        )
    }

    @Test
    fun appleIdsMapEveryBrowseKindToAType(): Unit {
        val expected = mapOf(
            "album" to BrowseType.ALBUM,
            "artist" to BrowseType.ARTIST,
            "playlist" to BrowseType.PLAYLIST,
            "artist-view" to BrowseType.OTHER,
            "station" to BrowseType.OTHER,
            "curator" to BrowseType.OTHER,
            "folder" to BrowseType.OTHER,
            "link" to BrowseType.OTHER,
            "video" to BrowseType.OTHER,
            "song" to BrowseType.OTHER,
            "room" to BrowseType.OTHER,
            "multiroom" to BrowseType.OTHER,
            "grouping" to BrowseType.OTHER,
            "recommendation" to BrowseType.OTHER,
            "charts" to BrowseType.OTHER,
            "chart" to BrowseType.OTHER,
            "label" to BrowseType.OTHER,
            "view" to BrowseType.OTHER,
            "library-artist" to BrowseType.OTHER,
            "library-folder" to BrowseType.OTHER,
            AppleIds.URL_KIND to BrowseType.OTHER,
        )
        for ((kind, type) in expected) {
            val browseId = if (kind == AppleIds.URL_KIND) "am:url:https://example.test/" else "am:$kind:1"
            assertEquals(type, AppleIds.browseType(browseId), "browseType($browseId)")
        }
        assertNull(AppleIds.browseType("VLLM"))
        assertNull(AppleIds.browseType("am:mystery:1"))
    }

    @Test
    fun detailPageOpensLabelChartsChartViewAndArtistView(): Unit = runBlocking {
        val bridge = FakeBridge(responder = { method, args ->
            check(method == "page") { "unexpected call $method" }
            when {
                args.contains("\"kind\":\"label\"") -> """
                    {"title":"Blue Note Records","description":"The label",
                     "sections":[{"kind":"square","title":"Top Releases","items":[
                       {"kind":"album","id":"7","title":"Blue Train"}
                     ],"moreKind":"view","moreId":"99","moreResourceType":"record-labels","moreView":"top-releases"}]}
                """.trimIndent()
                args.contains("\"kind\":\"charts\"") -> """
                    {"title":"Charts","sections":[
                      {"kind":"tracks","title":"Top Songs","items":[
                        {"kind":"song","id":"s1","title":"One"}
                      ],"moreKind":"chart","morePath":"/v1/catalog/us/charts?chart=songs"},
                      {"kind":"grid","title":"Top Albums","items":[
                        {"kind":"album","id":"77","title":"Abbey Road"}
                      ],"moreKind":"chart","morePath":"/v1/catalog/us/charts?chart=albums"}
                    ]}
                """.trimIndent()
                args.contains("\"kind\":\"chart\"") -> """
                    {"title":"Top Songs","next":"/next/chart","sections":[{"kind":"grid","title":"Top Songs","items":[
                      {"kind":"song","id":"s2","title":"Two"}
                    ]}]}
                """.trimIndent()
                args.contains("\"kind\":\"view\"") -> """
                    {"title":"Top Releases","next":"/next/view","sections":[{"kind":"square","title":"Top Releases","items":[
                      {"kind":"album","id":"8","title":"Moanin'"}
                    ]}]}
                """.trimIndent()
                args.contains("\"kind\":\"artist-view\"") -> """
                    {"title":"Full Albums","sections":[{"kind":"square","title":"Full Albums","items":[
                      {"kind":"album","id":"9","title":"Help!"}
                    ]}]}
                """.trimIndent()
                else -> error("unexpected args $args")
            }
        })
        CoreBridgeRegistry.install(bridge)

        val label = AppleRepository.detailPage("am:label:99").getOrThrow()
        assertEquals("label", label.kind)
        assertEquals("Blue Note Records", label.title)
        assertEquals(1, label.sections.size)
        assertEquals(
            "am:view:99?resource=record-labels&view=top-releases",
            label.sections.single().moreBrowseId,
        )
        assertTrue(bridge.calls.last().second.contains("\"kind\":\"label\""))
        assertTrue(bridge.calls.last().second.contains("\"id\":\"99\""))

        val charts = AppleRepository.detailPage("am:charts:20").getOrThrow()
        assertEquals("charts", charts.kind)
        assertEquals("Charts", charts.title)
        assertEquals(
            listOf("One"),
            assertIs<UiState.Success<List<app.fujitone.data.model.Song>>>(charts.songs).data.map { it.title },
        )
        assertEquals("am:chart:?path=%2Fv1%2Fcatalog%2Fus%2Fcharts%3Fchart%3Dalbums", charts.sections.single().moreBrowseId)
        val chartsArgs = bridge.calls.last().second
        assertTrue(chartsArgs.contains("\"kind\":\"charts\""))
        assertTrue(chartsArgs.contains("\"id\":\"20\""))

        val chart = AppleRepository.detailPage(charts.sections.single().moreBrowseId!!).getOrThrow()
        assertEquals("chart", chart.kind)
        assertEquals("Top Songs", chart.title)
        val chartArgs = bridge.calls.last().second
        assertTrue(chartArgs.contains("\"kind\":\"chart\""))
        assertTrue(chartArgs.contains("\"path\":\"/v1/catalog/us/charts?chart=albums\""))
        assertTrue(chart.continuation != null)

        val view = AppleRepository.detailPage(label.sections.single().moreBrowseId!!).getOrThrow()
        assertEquals("view", view.kind)
        val viewArgs = bridge.calls.last().second
        assertTrue(viewArgs.contains("\"resourceType\":\"record-labels\""))
        assertTrue(viewArgs.contains("\"view\":\"top-releases\""))
        assertTrue(view.continuation != null)

        val artistView = AppleRepository.detailPage(
            AppleIds.encodeTarget("artist-view", id = "9", view = "full-albums"),
        ).getOrThrow()
        assertEquals("artist-view", artistView.kind)
        assertEquals(listOf("Help!"), artistView.sections.single().items.map { it.title })
        assertTrue(bridge.calls.last().second.contains("\"view\":\"full-albums\""))
    }

    @Test
    fun moreSongsFollowsContinuationSlicesToTheEnd(): Unit = runBlocking {
        val bridge = FakeBridge(responder = { method, args ->
            when (method) {
                "page" -> """
                    {"title":"Long Mix","sections":[{"kind":"tracks","items":[
                      {"kind":"song","id":"s1","title":"One"}
                    ]}],"next":"/next/1"}
                """.trimIndent()
                "pageMore" -> when {
                    args.contains("\"/next/1\"") -> """
                        {"sections":[{"kind":"tracks","items":[
                          {"kind":"song","id":"s2","title":"Two"}
                        ]}],"next":"/next/2"}
                    """.trimIndent()
                    else -> """
                        {"sections":[{"kind":"tracks","items":[
                          {"kind":"song","id":"s3","title":"Three"}
                        ]}]}
                    """.trimIndent()
                }
                else -> error("unexpected call $method")
            }
        })
        CoreBridgeRegistry.install(bridge)

        val first = AppleRepository.browseSongs("am:playlist:pl.long").getOrThrow()
        assertEquals(listOf("One"), first.songs.map { it.title })
        val token = first.continuation ?: error("first slice lost its continuation")

        val second = AppleRepository.moreSongs(token).getOrThrow()
        assertEquals(listOf("Two"), second.songs.map { it.title })
        assertEquals("pageMore", bridge.calls.last().first)
        val secondArgs = bridge.calls.last().second
        assertTrue(secondArgs.contains("\"kind\":\"playlist\""))
        assertTrue(secondArgs.contains("\"id\":\"pl.long\""))
        assertTrue(secondArgs.contains("\"next\":\"/next/1\""))

        val third = AppleRepository.moreSongs(second.continuation!!).getOrThrow()
        assertEquals(listOf("Three"), third.songs.map { it.title })
        assertNull(third.continuation)

        val callsBefore = bridge.calls.size
        val garbage = AppleRepository.moreSongs("not-a-token").getOrThrow()
        assertTrue(garbage.songs.isEmpty())
        assertNull(garbage.continuation)
        assertEquals(callsBefore, bridge.calls.size)
    }

    @Test
    fun shelfPagesCarryContinuationAndMergeSlicesWithoutRepeats(): Unit = runBlocking {
        val bridge = FakeBridge(responder = { method, args ->
            when (method) {
                "page" -> """
                    {"title":"Top Songs","sections":[{"kind":"tracks","title":"Top Songs","items":[
                      {"kind":"song","id":"s1","title":"One"}
                    ]}],"next":"/next/chart"}
                """.trimIndent()
                "pageMore" -> """
                    {"sections":[{"kind":"tracks","items":[
                      {"kind":"song","id":"s2","title":"Two"},
                      {"kind":"song","id":"s1","title":"One"}
                    ]}]}
                """.trimIndent()
                else -> error("unexpected call $method")
            }
        })
        CoreBridgeRegistry.install(bridge)

        val chartTarget = AppleIds.encodeTarget("chart", path = "/v1/catalog/us/charts?chart=songs")
        val first = AppleRepository.shelfPageState(chartTarget).getOrThrow()
        assertEquals(listOf("Top Songs"), first.shelves.map { it.title })
        val token = first.continuation ?: error("shelf page lost its continuation")

        val more = AppleRepository.shelfMore(token).getOrThrow()
        val merged = AppleRepository.mergeShelfPages(first.shelves, more.shelves)
        assertEquals(listOf("s1", "s2"), merged.single().items.map { it.videoId })
        assertNull(more.continuation)
        val moreCall = bridge.calls.last()
        assertEquals("pageMore", moreCall.first)
        assertTrue(moreCall.second.contains("\"kind\":\"chart\""))
        assertTrue(moreCall.second.contains("\"next\":\"/next/chart\""))

        assertEquals(first.shelves, AppleRepository.mergeShelfPages(first.shelves, emptyList()))
    }

    @Test
    fun findArtistPageIdMatchesExactNameFirstThenIgnoringCase(): Unit = runBlocking {
        val bridge = FakeBridge(responder = { method, args ->
            check(method == "search") { "unexpected call $method" }
            when {
                args.contains("\"term\":\"The Beatles\"") -> """
                    {"term":"The Beatles","groups":[{"key":"artists","items":[
                      {"kind":"artist","id":"111","catalogId":"111","title":"Beatles Tribute"},
                      {"kind":"artist","id":"136975","catalogId":"136975","title":"The Beatles"}
                    ]}]}
                """.trimIndent()
                args.contains("\"term\":\"the beatles\"") -> """
                    {"term":"the beatles","groups":[{"key":"artists","items":[
                      {"kind":"artist","id":"136975","title":"The Beatles"}
                    ]}]}
                """.trimIndent()
                else -> """{"term":"nobody","groups":[{"key":"artists","items":[{"kind":"artist","id":"5","title":"Somebody Else"}]}]}"""
            }
        })
        CoreBridgeRegistry.install(bridge)

        assertEquals("am:artist:136975", AppleRepository.findArtistPageId("The Beatles").getOrThrow())
        val args = bridge.calls.last().second
        assertTrue(args.contains("\"types\":[\"artists\"]"))
        assertEquals("am:artist:136975", AppleRepository.findArtistPageId("the beatles").getOrThrow())
        assertNull(AppleRepository.findArtistPageId("Nobody At All").getOrThrow())
        val before = bridge.calls.size
        assertNull(AppleRepository.findArtistPageId("   ").getOrThrow())
        assertEquals(before, bridge.calls.size)
    }

    @Test
    fun artistPageAndLandingShareTheFullAppleArtistPage(): Unit = runBlocking {
        val bridge = FakeBridge(
            replies = mapOf(
                "page" to """
                    {"kind":"artist","title":"The Beatles","subtitle":"Rock band","description":"Liverpool quartet.",
                     "sections":[
                       {"kind":"tracks","title":"Top Songs","items":[{"kind":"song","id":"s1","title":"Hey Jude","artist":"The Beatles"}]},
                       {"kind":"square","title":"Albums","items":[{"kind":"album","id":"2","title":"Let It Be"}],
                        "moreKind":"artist-view","moreId":"136975","moreView":"full-albums"},
                       {"kind":"square","title":"Similar Artists","items":[{"kind":"artist","id":"3","title":"The Rolling Stones"}],
                        "moreKind":"artist-view","moreId":"136975","moreView":"similar-artists"}
                     ]}
                """.trimIndent(),
            ),
        )
        CoreBridgeRegistry.install(bridge)

        val page = AppleRepository.artistPage("am:artist:136975").getOrThrow()
        assertEquals("The Beatles", page.name)
        assertEquals("Liverpool quartet.", page.description)
        assertEquals(listOf("Hey Jude"), page.songs.map { it.title })
        assertEquals(listOf("Albums", "Similar Artists"), page.sections.map { it.title })
        assertEquals(
            "am:artist-view:136975?view=full-albums",
            page.sections[0].moreBrowseId,
        )
        assertEquals(
            "am:artist-view:136975?view=similar-artists",
            page.sections[1].moreBrowseId,
        )

        val landing = AppleRepository.artistLanding("am:artist:136975").getOrThrow()
        assertEquals(page.name, landing.name)
        assertEquals(page.sections.map { it.title }, landing.sections.map { it.title })

        assertTrue(AppleRepository.artistPage("am:album:1").isFailure)
        assertTrue(AppleRepository.artistPage("am:artist:").isFailure)
    }

    @Test
    fun appleLyricsOnlyAsksTheCoreForCatalogSongIds(): Unit = runBlocking {
        val ttml = """<tt><body><div><p begin="1.0" end="2.0"><span begin="1.0" end="2.0">hi</span></p></div></body></tt>"""
        val bridge = FakeBridge(
            replies = mapOf("lyrics" to """{"ttml":"${ttml.replace("\"", "\\\"")}"}"""),
        )
        CoreBridgeRegistry.install(bridge)

        assertEquals(ttml, AppleRepository.appleLyrics(" 700001 "))
        val call = bridge.calls.last()
        assertEquals("lyrics", call.first)
        assertTrue(call.second.contains("\"trackId\":\"700001\""))

        // Uploads, local files and playlist rows have no catalog id and never
        // reach the core; neither does a signed-out session.
        val before = bridge.calls.size
        assertNull(AppleRepository.appleLyrics("am:playlist:1"))
        assertNull(AppleRepository.appleLyrics(""))
        assertNull(AppleRepository.appleLyrics("local-123"))
        assertEquals(before, bridge.calls.size)

        CoreBridgeRegistry.install(FakeBridge(signedIn = false, replies = mapOf("lyrics" to """{"ttml":"x"}""")))
        assertNull(AppleRepository.appleLyrics("700001"))

        // A song Apple has no lyrics for comes back as empty TTML, which the
        // picker treats as "no answer" so the third-party mirrors can try.
        CoreBridgeRegistry.install(FakeBridge(replies = mapOf("lyrics" to """{"ttml":""}""")))
        assertNull(AppleRepository.appleLyrics("700001"))
    }

    @Test
    fun historyIsRecentsAndRemovesByFeedbackToken(): Unit = runBlocking {
        val bridge = FakeBridge(
            replies = mapOf(
                "recent" to """{"songs":[{"id":"700002","title":"Recent","artist":"Someone","feedbackToken":"tok-700002"}]}""",
                "historyRemove" to """{"ok":true}""",
            ),
        )
        CoreBridgeRegistry.install(bridge)

        val songs = AppleRepository.history().getOrThrow()
        assertEquals(listOf("700002"), songs.map { it.videoId })
        assertEquals("tok-700002", songs.single().feedbackToken)

        assertTrue(AppleRepository.removeFromHistory("tok-700002").isSuccess)
        val removeCall = bridge.calls.last()
        assertEquals("historyRemove", removeCall.first)
        assertTrue(removeCall.second.contains("\"trackId\":\"tok-700002\""))

        val before = bridge.calls.size
        assertTrue(AppleRepository.removeFromHistory("  ").isFailure)
        assertEquals(before, bridge.calls.size)
    }

    @Test
    fun motionArtworkMapsCatalogIdsAndDropsEmptyItems(): Unit = runBlocking {
        val bridge = FakeBridge(
            replies = mapOf(
                "motion" to """
                    {"items":{
                      "700003":{"square":"https://example.test/sq.m3u8","tall":"https://example.test/tall.m3u8",
                        "squareColors":{"bgColor":"#111111","textColor1":"#ffffff"}},
                      "700004":{}
                    }}
                """.trimIndent(),
            ),
        )
        CoreBridgeRegistry.install(bridge)

        val art = AppleRepository.motionArtwork("songs", listOf(" 700003 ", "700004", "700003"))
        assertEquals(setOf("700003"), art.keys)
        assertEquals("https://example.test/sq.m3u8", art.getValue("700003").square)
        assertEquals("https://example.test/tall.m3u8", art.getValue("700003").tall)
        val call = bridge.calls.last()
        assertEquals("motion", call.first)
        assertTrue(call.second.contains("\"kind\":\"songs\""))
        assertTrue(call.second.contains("\"ids\":[\"700003\",\"700004\"]"))

        val before = bridge.calls.size
        assertTrue(AppleRepository.motionArtwork("songs", listOf("  ", "")).isEmpty())
        assertEquals(before, bridge.calls.size)

        CoreBridgeRegistry.install(FakeBridge(signedIn = false, replies = mapOf("motion" to """{"items":{}}""")))
        assertTrue(AppleRepository.motionArtwork("songs", listOf("700003")).isEmpty())
    }

    @Test
    fun reportActivitySerializesTheEventAndSwallowsFailures(): Unit = runBlocking {
        val bridge = FakeBridge(
            responder = { method, _ ->
                check(method == "activity") { "unexpected call $method" }
                error("network is down")
            },
        )
        CoreBridgeRegistry.install(bridge)

        AppleRepository.reportActivity(
            PlayActivityEvent(
                action = "start",
                trackId = "700005",
                durationMs = 200_000,
                positionMs = 1_000,
                container = PlayActivityContainer(
                    kind = "album",
                    id = "lib-1",
                    catalogId = "700006",
                    version = "1",
                ),
            ),
        )
        val call = bridge.calls.single()
        assertEquals("activity", call.first)
        assertTrue(call.second.contains("\"action\":\"start\""))
        assertTrue(call.second.contains("\"trackId\":\"700005\""))
        assertTrue(call.second.contains("\"container\":{\"kind\":\"album\",\"id\":\"lib-1\",\"catalogId\":\"700006\",\"version\":\"1\"}"))
    }

    @Test
    fun resolveVideoFindsTheMusicVideoThenCachesIt(): Unit = runBlocking {
        val bridge = FakeBridge(responder = { method, args ->
            when (method) {
                "search" -> """
                    {"term":"song","groups":[{"key":"music-videos","items":[
                      {"kind":"video","id":"700010","title":"Another Song","artist":"Somebody Else"},
                      {"kind":"video","id":"700011","title":"Song","artist":"The Artist"}
                    ]}]}
                """.trimIndent()
                "musicVideo" -> {
                    check(args.contains("\"trackId\":\"700011\"")) { "wrong video id in $args" }
                    """{"url":"http://127.0.0.1:9/secret/video/tok700011.mp4","title":"Song (Official Video)","bytes":123}"""
                }
                else -> error("unexpected call $method")
            }
        })
        CoreBridgeRegistry.install(bridge)

        val video = AppleRepository.resolveVideo(
            Song(videoId = "700012", title = "Song", artist = "The Artist", thumbnailUrl = null),
        )
        requireNotNull(video)
        assertEquals("700011", video.videoId)
        assertTrue(video.isVideo)
        assertTrue(video.isVideoOrigin)
        assertEquals("http://127.0.0.1:9/secret/video/tok700011.mp4", video.localUri)
        assertEquals("Song", video.title)

        val callsAfterFirst = bridge.calls.size
        val cached = AppleRepository.resolveVideo(
            Song(videoId = "700012", title = "Song", artist = "The Artist", thumbnailUrl = null),
        )
        requireNotNull(cached)
        assertEquals("700011", cached.videoId)
        assertEquals(callsAfterFirst, bridge.calls.size, "a second ask reuses the cached version")
    }

    @Test
    fun resolveVideoKeepsAPrefixedIdWhenTheRowIsTheMusicVideoItself(): Unit = runBlocking {
        val bridge = FakeBridge(responder = { method, args ->
            when (method) {
                "musicVideo" -> {
                    check(args.contains("\"trackId\":\"700021\"")) { "wrong video id in $args" }
                    """{"url":"http://127.0.0.1:9/secret/video/tok700021.mp4","title":"Clip"}"""
                }
                else -> error("unexpected call $method")
            }
        })
        CoreBridgeRegistry.install(bridge)

        val video = AppleRepository.resolveVideo(
            Song(videoId = "700021", title = "", artist = "", thumbnailUrl = null, isVideo = true),
        )
        requireNotNull(video)
        assertEquals("mv:700021", video.videoId)
        assertEquals("http://127.0.0.1:9/secret/video/tok700021.mp4", video.localUri)
        assertTrue(bridge.calls.none { it.first == "search" })
    }
}
