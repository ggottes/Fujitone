package app.fujitone.data

import app.fujitone.data.model.Account
import app.fujitone.data.model.AccountChannel
import app.fujitone.data.model.ArtistPage
import app.fujitone.data.model.BrowseItem
import app.fujitone.data.model.BrowseType
import app.fujitone.data.model.DetailPage
import app.fujitone.data.model.HomeFeed
import app.fujitone.data.model.HomeShelf
import app.fujitone.data.model.KeyedMix
import app.fujitone.data.model.LibraryPage
import app.fujitone.data.model.LibraryState
import app.fujitone.data.model.LikeStatus
import app.fujitone.data.model.MoodGenre
import app.fujitone.data.model.MoodGenreSection
import app.fujitone.data.model.PlaylistPrivacy
import app.fujitone.data.model.RadioStation
import app.fujitone.data.model.SearchFilter
import app.fujitone.data.model.SearchResult
import app.fujitone.data.model.ShelfItem
import app.fujitone.data.model.ShelfLayout
import app.fujitone.data.model.Song
import app.fujitone.data.model.SongMenu
import app.fujitone.data.model.UiState
import app.fujitone.data.model.UserPlaylist
import app.fujitone.data.model.VersionTimeMap
import app.fujitone.data.model.WatchTarget
import app.fujitone.data.model.accountDisplayName
import app.fujitone.data.model.artworkAt
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.KSerializer

/**
 * Suspend API over the Apple Music catalogue.
 *
 * Fujitone's single catalogue source is Apple Music (through the Go core). The
 * shape of this repository is kept from BitChord's catalogue repository so
 * every existing screen keeps its call sites; the bodies are wired to
 * [app.fujitone.core.FujitoneCore] phase by phase (catalogue in Faz 3, stream
 * resolution in Faz 4). Until then they answer honestly with empty results.
 */
object AppleRepository {

    private const val TAG = "Fujitone"

    private val audioVersionCache = java.util.concurrent.ConcurrentHashMap<String, Song>()
    private val videoVersionCache = java.util.concurrent.ConcurrentHashMap<String, Song?>()
    private val versionTimeMaps = java.util.concurrent.ConcurrentHashMap<Pair<String, String>, VersionTimeMap>()

    private val unsupported: Result<Nothing>
        get() = Result.failure(IllegalStateException("Apple Music catalogue is not wired yet"))

    fun cachedAudioVersion(videoId: String): Song? = audioVersionCache[videoId]

    fun cachedVideoVersion(videoId: String): Song? = videoVersionCache[videoId]

    fun rememberAudioVersion(videoId: String, audio: Song) {
        audioVersionCache[videoId] = audio
    }

    fun rememberVideoVersion(audioId: String, video: Song) {
        videoVersionCache[audioId] = video
    }

    fun versionTimeMap(fromId: String, toId: String): VersionTimeMap? = versionTimeMaps[fromId to toId]

    suspend fun home(chipParams: String? = null): Result<HomeFeed> {
        // Apple Music's Listen Now has no mood chips; an old chip request
        // answers honestly with nothing rather than a different feed.
        if (chipParams != null) return Result.success(HomeFeed(shelves = emptyList(), continuation = null))
        // Listen Now is personalized and needs a signed-in account; signed out,
        // Apple's own Home is the New page, as the Music app shows it.
        if (CoreBridgeRegistry.bridge?.signedIn() == false) {
            return newFeed().map { shelves -> HomeFeed(shelves = shelves, continuation = null, chips = emptyList()) }
        }
        return callResult("home", "{}") { raw ->
            val page = AppleJson.decodeFromString(ApplePageDto.serializer(), raw)
            HomeFeed(
                shelves = page.sections.mapNotNull { it.toHomeShelf() },
                continuation = null,
                chips = emptyList(),
            )
        }
    }

    /** The New tab: Apple's editorial "music" grouping, section by section. */
    suspend fun newFeed(): Result<List<HomeShelf>> = appleGrouping(GROUPING_NEW).map { page ->
        page.sections.mapNotNull { it.toHomeShelf() }
    }

    /** The Radio tab: Apple's editorial "radio" grouping, section by section. */
    suspend fun radioHub(): Result<List<HomeShelf>> = appleGrouping(GROUPING_RADIO).map { page ->
        page.sections.mapNotNull { it.toHomeShelf() }
    }

    /** One "See All" page: its shelves and the cursor of the next slice, if any. */
    data class ShelfPage(
        val shelves: List<HomeShelf>,
        val continuation: String?,
    )

    /** A shelf's "See All": one of Apple's editorial rooms, recommendations or groupings. */
    suspend fun shelfPage(browseId: String): Result<List<HomeShelf>> =
        shelfPageState(browseId).map { it.shelves }

    /** A shelf's "See All" page together with the cursor of its next slice. */
    suspend fun shelfPageState(browseId: String): Result<ShelfPage> {
        val target = AppleIds.targetOf(browseId) ?: return Result.success(ShelfPage(emptyList(), null))
        if (target.blankPage()) return Result.success(ShelfPage(emptyList(), null))
        return applePage(target).map { page -> page.toShelfPage(target) }
    }

    /** The next slice of a "See All" page, from its [ShelfPage.continuation] token. */
    suspend fun shelfMore(token: String): Result<ShelfPage> {
        val cont = decodePageContinuation(token) ?: return Result.success(ShelfPage(emptyList(), null))
        return pageMore(cont).map { dto -> dto.toShelfPage(cont.toTarget()) }
    }

    private fun AppleIds.PageTarget.blankPage(): Boolean =
        id.isBlank() && path.isBlank() && next.isBlank() && kind != "charts"

    suspend fun homeRecentlyPlayed(): Result<HomeShelf?> {
        if (CoreBridgeRegistry.bridge?.signedIn() == false) return Result.success(null)
        return callResult("recent", encodeArgs(AppleLimitArgs.serializer(), AppleLimitArgs(RECENT_LIMIT))) { raw ->
            val dto = AppleJson.decodeFromString(AppleSongsDto.serializer(), raw)
            val items = dto.songs.mapNotNull { it.toShelfItem() }
            if (items.isEmpty()) {
                null
            } else {
                HomeShelf(title = RECENT_TITLE, items = items, layout = ShelfLayout.LIST)
            }
        }
    }

    suspend fun homeSupplement(browseId: String): Result<List<HomeShelf>> = Result.success(emptyList())

    val HOME_SUPPLEMENT_BROWSE_IDS = emptyList<String>()

    suspend fun moreHome(token: String): Result<HomeFeed> =
        Result.success(HomeFeed(shelves = emptyList(), continuation = null))

    suspend fun history(): Result<List<Song>> = recents()

    suspend fun recents(): Result<List<Song>> {
        if (CoreBridgeRegistry.bridge?.signedIn() == false) return Result.success(emptyList())
        return callResult("recent", encodeArgs(AppleLimitArgs.serializer(), AppleLimitArgs(HISTORY_LIMIT))) { raw ->
            AppleJson.decodeFromString(AppleSongsDto.serializer(), raw).songs.mapNotNull { it.toSong() }
        }
    }

    suspend fun removeFromHistory(token: String): Result<Unit> {
        val id = token.trim()
        if (id.isBlank()) return Result.failure(IllegalArgumentException("This song cannot be played."))
        if (CoreBridgeRegistry.bridge?.signedIn() == false) return unsupported
        return callResult("historyRemove", encodeArgs(AppleTrackArgs.serializer(), AppleTrackArgs(id))) { Unit }
    }

    fun invalidateHistoryCache() = Unit

    /**
     * Apple's own syllable-synced TTML for a catalog song. Returns null when
     * the track has no catalog id (uploads, local files, playlists) or when
     * Apple has no lyrics for it, so the lyric picker falls through to the
     * third-party mirrors.
     */
    suspend fun appleLyrics(trackId: String): String? {
        val id = trackId.trim()
        if (id.isEmpty() || !id.all(Char::isDigit)) return null
        val bridge = CoreBridgeRegistry.bridge ?: return null
        if (!bridge.signedIn()) return null
        return callResult("lyrics", encodeArgs(AppleLyricsArgs.serializer(), AppleLyricsArgs(trackId = id))) { raw ->
            AppleJson.decodeFromString(AppleLyricsDto.serializer(), raw).ttml.ifBlank { null }
        }.getOrNull()
    }

    /** Apple's motion artwork (editorialVideo) for songs, albums or playlists. */
    suspend fun motionArtwork(kind: String, ids: List<String>): Map<String, AppleMotionArtwork> {
        val clean = ids.map(String::trim).filter(String::isNotEmpty).distinct()
        if (clean.isEmpty()) return emptyMap()
        if (CoreBridgeRegistry.bridge?.signedIn() == false) return emptyMap()
        val args = AppleMotionArgs(kind = kind, ids = clean)
        return callResult("motion", encodeArgs(AppleMotionArgs.serializer(), args)) { raw ->
            val dto = AppleJson.decodeFromString(AppleMotionDto.serializer(), raw)
            dto.items.mapValues { (_, item) ->
                AppleMotionArtwork(square = item.square, tall = item.tall)
            }.filterValues { !it.isEmpty }
        }.getOrDefault(emptyMap())
    }

    /** Sends one play-activity event to the core's opt-in reporter; failures are swallowed. */
    suspend fun reportActivity(event: PlayActivityEvent) {
        val args = AppleActivityArgs(
            action = event.action,
            trackId = event.trackId,
            durationMs = event.durationMs,
            positionMs = event.positionMs,
            fromMs = event.fromMs,
            waitMs = event.waitMs,
            reason = event.reason,
            resumed = event.resumed,
            autoplay = event.autoplay,
            shuffle = event.shuffle,
            repeat = event.repeat,
            container = event.container?.let {
                AppleActivityContainer(
                    kind = it.kind,
                    id = it.id,
                    catalogId = it.catalogId,
                    version = it.version,
                )
            },
        )
        runCatching { callBridge("activity", encodeArgs(AppleActivityArgs.serializer(), args)) }
    }

    /** Starts (or refreshes) the reporter for the signed-in account. */
    suspend fun enableActivity(): Boolean {
        val bridge = CoreBridgeRegistry.bridge ?: return false
        if (!bridge.signedIn()) return false
        return runCatching {
            bridge.call("activity", encodeArgs(AppleActivityArgs.serializer(), AppleActivityArgs(action = "on")))
            true
        }.getOrDefault(false)
    }

    suspend fun disableActivity() {
        runCatching {
            callBridge("activity", encodeArgs(AppleActivityArgs.serializer(), AppleActivityArgs(action = "off")))
        }
    }

    internal fun quickPicksFromHome(shelves: List<HomeShelf>, excludeSongIds: Set<String>): List<Song> =
        emptyList()

    suspend fun quickPicks(
        excludeSongIds: Set<String> = emptySet(),
        shelves: List<HomeShelf>? = null,
    ): Result<List<Song>> = Result.success(emptyList())

    const val RECENT_TITLE = "Recents"

    /**
     * The Explore tab: Apple Music's New page ("music" grouping), shown as
     * one section whose cards are that page's own shelves. Opening a card
     * lists the shelf's items (see [moodGenreShelves]).
     */
    suspend fun moodAndGenres(): Result<List<MoodGenreSection>> = appleGrouping(GROUPING_NEW).map { page ->
        val shelves = page.sections.mapNotNull { it.toHomeShelf() }
        if (shelves.isEmpty()) {
            emptyList()
        } else {
            listOf(
                MoodGenreSection(
                    title = page.title.ifBlank { "New" },
                    items = shelves.mapIndexed { index, shelf ->
                        MoodGenre(
                            title = shelf.title,
                            browseId = AppleIds.encode(KIND_NEW_SHELF, index.toString()),
                            params = null,
                            thumbnailUrl = shelf.items.firstNotNullOfOrNull { it.thumbnailUrl },
                        )
                    },
                ),
            )
        }
    }

    suspend fun moodGenreShelves(browseId: String, params: String?): Result<List<HomeShelf>> {
        val target = AppleIds.targetOf(browseId) ?: return Result.success(emptyList())
        if (target.kind == KIND_NEW_SHELF) {
            return appleGrouping(GROUPING_NEW).map { page ->
                val shelves = page.sections.mapNotNull { it.toHomeShelf() }
                listOfNotNull(shelves.getOrNull(target.id.toIntOrNull() ?: -1))
            }
        }
        // Any other Apple page (playlist, curator, room, grouping) opens as
        // its shelves.
        return applePage(target).map { page -> page.sections.mapNotNull { it.toHomeShelf() } }
    }

    suspend fun moodGenreArtwork(browseId: String, params: String?): Result<String?> =
        Result.success(null)

    data class SearchPage(
        val rows: List<SearchResult>,
        val continuation: String?,
    )

    suspend fun searchPage(query: String, filter: SearchFilter, anonymous: Boolean = true): Result<SearchPage> {
        // The Library tab of the search page is the device's own music, which
        // the app answers from the Local Music folder; the catalogue has no
        // part in it.
        val types = appleTypes(filter) ?: return Result.success(SearchPage(emptyList(), null))
        val term = query.trim()
        if (term.isEmpty()) return Result.success(SearchPage(emptyList(), null))
        return searchApple(term, filter, types, offset = 0, limit = SEARCH_LIMIT)
    }

    suspend fun searchContinuation(token: String, filter: SearchFilter): Result<SearchPage> {
        val types = appleTypes(filter) ?: return Result.success(SearchPage(emptyList(), null))
        val cont = runCatching {
            AppleJson.decodeFromString(AppleSearchContinuation.serializer(), token)
        }.getOrNull() ?: return Result.success(SearchPage(emptyList(), null))
        return searchApple(cont.term, filter, types, offset = cont.offset, limit = SEARCH_LIMIT)
    }

    suspend fun search(query: String, filter: SearchFilter): Result<List<SearchResult>> =
        searchPage(query, filter).map { it.rows }

    suspend fun searchSuggestions(input: String): Result<List<String>> {
        val term = input.trim()
        if (term.isEmpty()) return Result.success(emptyList())
        return callResult("searchSuggestions", encodeArgs(AppleTermArgs.serializer(), AppleTermArgs(term))) { raw ->
            AppleJson.decodeFromString(AppleSuggestionsDto.serializer(), raw).suggestions
        }
    }

    suspend fun searchTypeahead(input: String): Result<SearchPage> {
        val term = input.trim()
        if (term.isEmpty()) return Result.success(SearchPage(emptyList(), null))
        return searchApple(term, SearchFilter.SONGS, listOf("songs"), offset = 0, limit = TYPEAHEAD_LIMIT)
            .map { page -> SearchPage(page.rows.filterNot { it is SearchResult.Browse }, continuation = null) }
    }

    /**
     * Apple's search landing page: the categories and editorial shelves the
     * Search tab shows before a term is typed. The sections come back in the
     * same shape as a Home feed so the same shelf cards draw them.
     */
    suspend fun searchLanding(): Result<List<HomeShelf>> = callResult("searchLanding", "{}") { raw ->
        val dto = AppleJson.decodeFromString(ApplePageDto.serializer(), raw)
        dto.sections.mapNotNull { it.toHomeShelf() }
    }

    suspend fun resolveAudio(song: Song): Song = song

    /**
     * The music-video version of [song]: finds the matching Apple music-video
     * catalog id, has the core download (or reuse) a Faststart MP4 and serves
     * it over the loopback bridge, and returns a distinct video [Song] whose
     * [Song.localUri] is that URL.
     */
    suspend fun resolveVideo(song: Song): Song? {
        if (CoreBridgeRegistry.bridge?.signedIn() == false) return null
        cachedVideoVersion(song.videoId)?.takeIf {
            it.localUri != null && it.videoId != song.videoId
        }?.let { return it }
        val mvId = resolveMusicVideoId(song) ?: return null
        val args = AppleMusicVideoArgs(trackId = mvId, quality = "best")
        val dto = callResult("musicVideo", encodeArgs(AppleMusicVideoArgs.serializer(), args)) { raw ->
            AppleJson.decodeFromString(AppleMusicVideoDto.serializer(), raw)
        }.getOrNull() ?: return null
        if (dto.url.isBlank()) return null
        val targetId = if (mvId == song.videoId) "mv:$mvId" else mvId
        val video = song.copy(
            videoId = targetId,
            title = song.title.ifBlank { dto.title },
            isVideo = true,
            isVideoOrigin = true,
            localUri = dto.url,
        )
        rememberVideoVersion(song.videoId, video)
        return video
    }

    private suspend fun resolveMusicVideoId(song: Song): String? {
        val ownId = song.videoId.removePrefix("mv:").trim()
        if (song.isVideo && ownId.isNotEmpty() && ownId.all(Char::isDigit)) return ownId
        val term = listOf(song.title, song.artist).filter { it.isNotBlank() }.joinToString(" ").trim()
        if (term.isEmpty()) return null
        val page = searchApple(term, SearchFilter.VIDEOS, listOf("music-videos"), offset = 0, limit = 10)
            .getOrNull() ?: return null
        val candidates = page.rows.mapNotNull { (it as? SearchResult.Track)?.song }
            .map { it.copy(videoId = it.videoId.removePrefix("mv:")) }
            .filter { it.videoId.isNotEmpty() && it.videoId.all(Char::isDigit) }
        if (candidates.isEmpty()) return null
        fun norm(value: String) = value.lowercase().replace(Regex("""[^a-z0-9]+"""), " ").trim()
        val wantedTitle = norm(song.title)
        val wantedArtist = norm(song.artist)
        fun artistMatches(candidate: Song): Boolean {
            val candArtist = norm(candidate.artist)
            return wantedArtist.isNotEmpty() && candArtist.isNotEmpty() &&
                (candArtist.contains(wantedArtist) || wantedArtist.contains(candArtist))
        }
        val chosen = candidates.firstOrNull { norm(it.title) == wantedTitle && artistMatches(it) }
            ?: candidates.firstOrNull { norm(it.title) == wantedTitle }
            ?: candidates.firstOrNull { artistMatches(it) }
            ?: return null
        return chosen.videoId
    }

    /**
     * Resolves the stream a track plays through at [quality] (one of Apple's
     * level names, optionally with an Atmos suffix such as
     * `lossless+headphones`). The URL is the core's loopback stream endpoint.
     */
    suspend fun resolveStream(
        trackId: String,
        quality: String,
        policy: AppleQualityPolicy? = null,
    ): Result<StreamTarget> {
        if (trackId.isBlank()) return Result.failure(IllegalArgumentException("This song cannot be played."))
        val args = AppleStreamArgs(trackId = trackId, quality = quality, policy = policy)
        return callResult("streamUrl", encodeArgs(AppleStreamArgs.serializer(), args)) { raw ->
            val dto = AppleJson.decodeFromString(AppleStreamUrlDto.serializer(), raw)
            StreamTarget(
                url = dto.url,
                headers = dto.headers,
                type = dto.type,
                codec = dto.codec,
                quality = dto.quality.ifBlank { dto.requestedQuality },
                sampleRate = dto.sampleRate,
                bitDepth = dto.bitDepth,
                bitRate = dto.bitRate,
                atmos = dto.atmos,
                durationMs = dto.durationMs,
                size = dto.size,
                noAtmos = dto.noAtmos,
                policyMode = dto.policyMode,
                soundCheckGainDb = dto.soundCheckGainDb,
                loudnessLkfs = dto.loudnessLkfs,
                renderedAs = dto.renderedAs,
            )
        }
    }

    suspend fun account(): Result<Account> = callResult("account", "{}") { raw ->
        val dto = AppleJson.decodeFromString(AppleAccountDto.serializer(), raw)
        Account(
            // The Apple Music profile name is what the account goes by; the
            // Apple ID it signed in with is only the fallback until Apple's
            // profile answers.
            name = accountDisplayName(dto.displayName, dto.name),
            email = "",
            thumbnailUrl = dto.avatarUrl.trim().takeIf { it.isNotBlank() },
            storefront = dto.region.uppercase().takeIf { it.isNotBlank() },
            subscriptionActive = dto.subscriptionActive,
            subscriptionState = dto.subscriptionState?.trim()?.takeIf { it.isNotBlank() },
        )
    }

    suspend fun accountChannels(): Result<List<AccountChannel>> = Result.success(emptyList())

    /** The signed-in account's Apple Music library: liked songs, songs, shelves and pins. */
    suspend fun library(): Result<LibraryPage> {
        val args = AppleLibraryArgs(kind = "all")
        return callResult("library", encodeArgs(AppleLibraryArgs.serializer(), args)) { raw ->
            val dto = AppleJson.decodeFromString(AppleLibraryDto.serializer(), raw)
            val liked = dto.liked.mapNotNull { it.toSong() }
            val songs = dto.songs.mapNotNull { it.toSong() }
            val shelves = ArrayList<HomeShelf>()
            if (liked.isNotEmpty()) {
                shelves += HomeShelf(
                    title = LIKED_SHELF,
                    items = listOf(
                        ShelfItem(
                            title = LIKED_TITLE,
                            subtitle = "",
                            thumbnailUrl = liked.firstNotNullOfOrNull { it.thumbnailUrl },
                            videoId = null,
                            browseId = LIKED_MUSIC,
                        ),
                    ),
                    layout = ShelfLayout.CARDS,
                )
            }
            shelves += dto.sections.mapNotNull { it.toHomeShelf() }
            LibraryPage(
                likedSongs = liked,
                librarySongs = songs,
                shelves = shelves,
                likedContinuation = if (liked.size >= LIBRARY_PAGE_SIZE) likedToken(liked.size) else null,
                pins = dto.pins.mapNotNull { it.toShelfItem() },
            )
        }
    }

    /** One page of a library listing (kind-filtered, sorted and paged by the Go core). */
    data class LibraryKindPage(
        val items: List<ShelfItem>,
        val continuation: String? = null,
        val total: Int = 0,
        val title: String = "",
        val subtitle: String = "",
        val artwork: String? = null,
    )

    /**
     * One page of the account's library: [kind] is all, playlists, albums,
     * artists, songs, recently-added, pins, genres, compositions or artist
     * (with [id] a library artist r.* — its albums). [sort] is the app's sort
     * name or Apple's own key; [favorites] asks for albums/songs Apple marks as
     * favorites; [term] filters by title/artist/album.
     */
    suspend fun libraryKind(
        kind: String,
        id: String = "",
        sort: String = "",
        term: String = "",
        favorites: Boolean = false,
        offset: Int = 0,
        limit: Int = 0,
    ): Result<LibraryKindPage> {
        val tokenKind = kind.lowercase()
        val effective = if (tokenKind == LIKED_KIND_TOKEN) "songs" else tokenKind
        val fav = favorites || tokenKind == LIKED_KIND_TOKEN
        return fetchLibraryPage(
            AppleLibraryArgs(kind = effective, id = id, sort = sort, favorites = fav, term = term, offset = offset, limit = limit),
            tokenKind = tokenKind,
            tokenFavorites = fav,
        )
    }

    /** The next page of a [LibraryKindPage], from its continuation token. */
    suspend fun libraryKindMore(token: String): Result<LibraryKindPage> {
        val cont = decodeLibraryContinuation(token)
            ?: return Result.success(LibraryKindPage(emptyList()))
        val effective = if (cont.kind == LIKED_KIND_TOKEN) "songs" else cont.kind
        val fav = cont.favorites || cont.kind == LIKED_KIND_TOKEN
        return fetchLibraryPage(
            AppleLibraryArgs(
                kind = effective,
                sort = cont.sort,
                favorites = fav,
                term = cont.term,
                offset = cont.offset,
                limit = cont.limit,
            ),
            tokenKind = cont.kind,
            tokenFavorites = fav,
        )
    }

    private suspend fun fetchLibraryPage(
        args: AppleLibraryArgs,
        tokenKind: String,
        tokenFavorites: Boolean,
    ): Result<LibraryKindPage> =
        callResult("library", encodeArgs(AppleLibraryArgs.serializer(), args)) { raw ->
            val dto = AppleJson.decodeFromString(AppleLibraryDto.serializer(), raw)
            val next = dto.next.toIntOrNull()
            val continuation = if (dto.hasMore && next != null) {
                encodeArgs(
                    AppleLibraryContinuation.serializer(),
                    AppleLibraryContinuation(
                        kind = tokenKind,
                        sort = args.sort,
                        term = args.term,
                        favorites = tokenFavorites,
                        offset = next,
                        limit = args.limit,
                    ),
                )
            } else {
                null
            }
            LibraryKindPage(
                items = dto.items.mapNotNull { it.toShelfItem() },
                continuation = continuation,
                total = dto.total,
                title = dto.title,
                subtitle = dto.subtitle,
                artwork = squareArtwork(dto.artwork),
            )
        }

    private fun likedToken(offset: Int): String = encodeArgs(
        AppleLibraryContinuation.serializer(),
        AppleLibraryContinuation(kind = LIKED_KIND_TOKEN, offset = offset, limit = LIBRARY_PAGE_SIZE),
    )

    private fun decodeLibraryContinuation(token: String): AppleLibraryContinuation? =
        runCatching { AppleJson.decodeFromString(AppleLibraryContinuation.serializer(), token) }.getOrNull()

    /** The account's pinned library items, in pin order. */
    suspend fun libraryPins(): Result<List<ShelfItem>> =
        callResult("libraryPins", "{}") { raw ->
            val dto = AppleJson.decodeFromString(AppleLibraryDto.serializer(), raw)
            dto.pins.mapNotNull { it.toShelfItem() }
        }

    /** Pins (on) or unpins a library item; [after] places a new pin after that pinned id. */
    suspend fun setPin(libraryId: String, on: Boolean, after: String = ""): Result<Unit> {
        if (libraryId.isBlank()) return unsupported
        val args = AppleLibraryPinArgs(id = libraryId, on = on, after = after)
        return callResult("libraryPin", encodeArgs(AppleLibraryPinArgs.serializer(), args)) { Unit }
    }

    /** Saves (on) or removes an album or playlist from the account's library. */
    suspend fun setLibrarySaved(kind: String, id: String, on: Boolean): Result<String> {
        if (id.isBlank()) return unsupported
        val args = AppleLibrarySaveArgs(kind = kind, id = id, on = on)
        return callResult("librarySave", encodeArgs(AppleLibrarySaveArgs.serializer(), args)) { raw ->
            AppleJson.decodeFromString(AppleLibrarySaveId.serializer(), raw).id
        }
    }

    private suspend fun likedSongsPage(offset: Int = 0): Result<SongPage> {
        val args = AppleLibraryArgs(kind = "songs", favorites = true, offset = offset, limit = LIBRARY_PAGE_SIZE)
        return callResult("library", encodeArgs(AppleLibraryArgs.serializer(), args)) { raw ->
            val dto = AppleJson.decodeFromString(AppleLibraryDto.serializer(), raw)
            val songs = dto.songs.mapNotNull { it.toSong() }
            val next = dto.next.toIntOrNull()
            SongPage(
                songs = songs,
                continuation = if (dto.hasMore && next != null) likedToken(next) else null,
                header = BrowseHeader(
                    title = LIKED_TITLE,
                    subtitle = "",
                    thumbnailUrl = songs.firstNotNullOfOrNull { it.thumbnailUrl },
                ),
            )
        }
    }

    /**
     * Follows Liked Music's continuation chain to exhaustion, seeding every
     * liked track into [LikeState] so its heart reads filled everywhere.
     */
    suspend fun syncLikedMusic(
        firstToken: String?,
        loadNext: suspend (String) -> SongPage? = { moreSongs(it).getOrNull() },
    ) {
        var token: String? = firstToken ?: return
        var pages = 0
        while (token != null && pages < MAX_PAGES) {
            val page = loadNext(token) ?: break
            likeIds(page.songs.map { it.videoId }.toSet())
            token = page.continuation
            pages++
        }
    }

    private fun likeIds(ids: Set<String>) {
        if (ids.isEmpty()) return
        val liked = app.fujitone.data.model.LikeStatus.LIKE
        ids.forEach { LikeState.set(it, liked) }
    }

    /** Tracks Apple's continuous station seeded by [videoId], without the seed itself. */
    suspend fun radio(videoId: String, preferVideo: Boolean = false): Result<List<Song>> {
        if (videoId.isBlank()) return Result.success(emptyList())
        val args = AppleRadioArgs(seedId = videoId)
        return callResult("radio", encodeArgs(AppleRadioArgs.serializer(), args)) { raw ->
            val songs = AppleJson.decodeFromString(AppleSongsDto.serializer(), raw).songs.mapNotNull { it.toSong() }
            songs.filterNot { it.videoId == videoId }.ifEmpty { songs }
        }
    }

    /**
     * The next tracks of a station. A station card starts its queue from one
     * of these batches and asks again as the queue runs low, so the station
     * plays on without end.
     */
    suspend fun stationNext(stationId: String, limit: Int = 0): Result<List<Song>> {
        val id = stationId.trim()
        if (id.isEmpty()) return Result.success(emptyList())
        val args = AppleStationNextArgs(stationId = id, limit = limit)
        return callResult("stationNext", encodeArgs(AppleStationNextArgs.serializer(), args)) { raw ->
            AppleJson.decodeFromString(AppleSongsDto.serializer(), raw).songs.mapNotNull { it.toSong() }
        }
    }

    /**
     * The signed-in account's own stations ("Your Station" / "Mertcan's
     * Station"). An empty list is a normal answer for accounts Apple lists none
     * for.
     */
    suspend fun personalStations(): Result<List<RadioStation>> =
        callResult("personalStations", "{}") { raw ->
            AppleJson.decodeFromString(AppleStationsDto.serializer(), raw).stations.mapNotNull { it.toRadioStation() }
        }

    private fun AppleStationDto.toRadioStation(): RadioStation? {
        val stationId = id.trim()
        if (stationId.isEmpty()) return null
        return RadioStation(
            id = stationId,
            name = name.trim().ifEmpty { subtitle.trim() },
            subtitle = subtitle.trim().ifEmpty { format.trim() },
            description = description.trim(),
            artworkUrl = squareArtwork(artworkUrl.ifBlank { wideUrl }),
            wideUrl = wideArtworkUrl(wideUrl.ifBlank { artworkUrl }),
            format = format.trim(),
            live = live,
        )
    }

    /**
     * The artist page for a credit with no id of its own: Apple's own search
     * for that name, accepting only an answer that is that name (exactly
     * first, then ignoring case). A near miss answers null rather than a
     * stranger's page.
     */
    suspend fun findArtistPageId(name: String): Result<String?> {
        val term = name.trim()
        if (term.isEmpty()) return Result.success(null)
        val args = AppleSearchArgs(term = term, types = listOf("artists"), limit = ARTIST_LOOKUP_LIMIT, offset = 0)
        return callResult("search", encodeArgs(AppleSearchArgs.serializer(), args)) { raw ->
            val dto = AppleJson.decodeFromString(AppleSearchDto.serializer(), raw)
            val artists = dto.groups.flatMap { it.items }.filter { it.kind == "artist" }
            val match = artists.firstOrNull { it.title == term }
                ?: artists.firstOrNull { it.title.equals(term, ignoreCase = true) }
            match?.let { item ->
                item.catalogId.ifBlank { item.id }
                    .takeIf { it.isNotBlank() }
                    ?.let { AppleIds.encode("artist", it) }
            }
        }
    }

    suspend fun trackLinks(videoId: String): Result<Song> = unsupported

    data class BrowseHeader(
        val title: String,
        val subtitle: String,
        val thumbnailUrl: String?,
    )

    data class SongPage(
        val songs: List<Song>,
        val continuation: String?,
        val suggested: List<Song> = emptyList(),
        val library: LibraryState? = null,
        val owned: Boolean? = null,
        val header: BrowseHeader? = null,
        val description: String? = null,
        /** Apple's shelves for the page besides its track list (albums, similar artists…). */
        val sections: List<HomeShelf> = emptyList(),
    )

    /**
     * One Apple page as the app's unified detail model: header, playable
     * tracks, and every remaining shelf. Works for any Apple page kind,
     * including editorial rooms and stations whose tracks may be empty while
     * their shelves still carry the page's content.
     */
    suspend fun detailPage(browseId: String): Result<DetailPage> {
        if (browseId == LIKED_MUSIC) {
            return likedSongsPage().map { page ->
                DetailPage(
                    browseId = browseId,
                    title = LIKED_TITLE,
                    subtitle = "",
                    thumbnailUrl = page.header?.thumbnailUrl,
                    songs = UiState.Success(page.songs),
                    type = BrowseType.PLAYLIST,
                    continuation = page.continuation,
                    kind = "liked",
                )
            }
        }
        val target = AppleIds.targetOf(browseId)
            ?: return Result.success(emptyDetailPage(browseId, ""))
        if (target.blankPage()) return Result.success(emptyDetailPage(browseId, target.kind))
        val type = AppleIds.browseType(browseId) ?: BrowseType.OTHER
        return applePage(target).map { page -> page.toDetailPage(browseId, target.kind, type, target) }
    }

    private fun emptyDetailPage(browseId: String, kind: String) = DetailPage(
        browseId = browseId,
        title = "",
        subtitle = "",
        thumbnailUrl = null,
        songs = UiState.Success(emptyList()),
        type = BrowseType.OTHER,
        kind = kind,
    )

    suspend fun browseSongs(browseId: String): Result<SongPage> {
        if (browseId == LIKED_MUSIC) return likedSongsPage()
        val target = AppleIds.targetOf(browseId)
            ?: return Result.success(SongPage(songs = emptyList(), continuation = null))
        if (target.blankPage()) return Result.success(SongPage(songs = emptyList(), continuation = null))
        return applePage(target).map { it.toSongPage(target) }
    }

    /** The next slice of a page's track list, from a [SongPage.continuation] token. */
    suspend fun moreSongs(token: String): Result<SongPage> {
        val cont = decodePageContinuation(token)
        if (cont != null) return pageMore(cont).map { dto -> dto.toSongPage(cont.toTarget()) }
        // A Liked Music continuation pages through the library's favorites.
        val liked = decodeLibraryContinuation(token) ?: return Result.success(SongPage(songs = emptyList(), continuation = null))
        val effective = if (liked.kind == LIKED_KIND_TOKEN) "songs" else liked.kind
        val args = AppleLibraryArgs(
            kind = effective,
            sort = liked.sort,
            favorites = liked.favorites || liked.kind == LIKED_KIND_TOKEN,
            term = liked.term,
            offset = liked.offset,
            limit = liked.limit,
        )
        return callResult("library", encodeArgs(AppleLibraryArgs.serializer(), args)) { raw ->
            val dto = AppleJson.decodeFromString(AppleLibraryDto.serializer(), raw)
            val next = dto.next.toIntOrNull()
            SongPage(
                songs = dto.songs.mapNotNull { it.toSong() },
                continuation = if (dto.hasMore && next != null) {
                    encodeArgs(
                        AppleLibraryContinuation.serializer(),
                        liked.copy(offset = next),
                    )
                } else {
                    null
                },
            )
        }
    }

    suspend fun playlistOwned(browseId: String): Result<Boolean?> {
        val target = AppleIds.targetOf(browseId) ?: return Result.success(null)
        if (target.kind != "playlist") return Result.success(null)
        // Only a library playlist (p.*) can belong to the account; catalog
        // playlists are never editable.
        if (!target.id.startsWith("p.")) return Result.success(false)
        val args = ApplePlaylistOwnedArgs(id = target.id)
        return callResult("playlistOwned", encodeArgs(ApplePlaylistOwnedArgs.serializer(), args)) { raw ->
            AppleJson.decodeFromString(ApplePlaylistOwnedDto.serializer(), raw).owned
        }
    }

    suspend fun allSongs(browseId: String): Result<List<Song>> = browseSongs(browseId).map { it.songs }

    const val MAX_PAGES = 10
    const val LIKED_MUSIC = "VLLM"
    const val PLAYLISTS_SHELF = "Playlists"

    suspend fun songMenu(videoId: String): Result<SongMenu> {
        if (videoId.isBlank()) return unsupported
        val args = AppleSongMenuArgs(trackId = videoId)
        return callResult("songMenu", encodeArgs(AppleSongMenuArgs.serializer(), args)) { raw ->
            val dto = AppleJson.decodeFromString(AppleSongMenuDto.serializer(), raw)
            SongMenu(
                likeStatus = when (dto.likeStatus) {
                    1 -> LikeStatus.LIKE
                    -1 -> LikeStatus.DISLIKE
                    else -> LikeStatus.INDIFFERENT
                },
                inLibrary = dto.inLibrary,
                addToLibraryToken = dto.addToLibraryToken.takeIf { it.isNotBlank() },
                removeFromLibraryToken = dto.removeFromLibraryToken.takeIf { it.isNotBlank() },
            )
        }
    }

    /** Apple's library favorite is the heart: like adds the song, anything else removes it. */
    suspend fun rate(videoId: String, status: LikeStatus): Result<Unit> {
        if (videoId.isBlank()) return unsupported
        val args = AppleRateArgs(
            trackId = videoId,
            on = status == LikeStatus.LIKE,
            status = status.name,
        )
        return callResult("rate", encodeArgs(AppleRateArgs.serializer(), args)) { Unit }
    }

    /** Removes a saved song from the library; [token] is its library id (i.*). */
    suspend fun setLibraryStatus(token: String): Result<Unit> =
        setLibrarySaved("song", token, false).map { }

    /**
     * Whether an album or playlist is saved in the library, read from the
     * release's own page. A card with no page of its own (a home shelf row)
     * asks this instead of carrying the state on the page.
     */
    suspend fun releaseLibraryState(browseId: String): Result<LibraryState?> {
        val target = AppleIds.targetOf(browseId) ?: return Result.success(null)
        if (target.kind != "album" && target.kind != "playlist") return Result.success(null)
        if (target.blankPage()) return Result.success(null)
        return applePage(target).map { page -> page.libraryState(target.kind, target) }
    }

    suspend fun setSaved(playlistId: String, saved: Boolean): Result<Unit> {
        val kind = if (playlistId.startsWith("p.")) "playlist" else "album"
        return setLibrarySaved(kind, playlistId, saved).map { }
    }

    /** Saves or removes an album or playlist, keyed by the page's kind and id. */
    suspend fun setReleaseSaved(kind: String, id: String, saved: Boolean): Result<Unit> =
        setLibrarySaved(kind, id, saved).map { }

    suspend fun setSubscribed(channelId: String, subscribed: Boolean): Result<Unit> = unsupported

    suspend fun userPlaylists(): Result<List<UserPlaylist>> = libraryPlaylists().map { list ->
        list.map { item ->
            val playlistId = item.libraryId.ifBlank { AppleIds.idOf(item.browseId.orEmpty()) }
            UserPlaylist(
                playlistId = playlistId,
                title = item.title,
                subtitle = item.subtitle,
                thumbnailUrl = item.thumbnailUrl,
                browseIdOverride = item.browseId,
            )
        }
    }

    suspend fun libraryPlaylists(): Result<List<ShelfItem>> =
        libraryKind("playlists", limit = LIBRARY_PAGE_SIZE).map { it.items }

    suspend fun createPlaylist(
        title: String,
        privacy: PlaylistPrivacy,
        videoIds: List<String> = emptyList(),
    ): Result<String> {
        val name = title.trim()
        if (name.isEmpty()) return unsupported
        val args = ApplePlaylistArgs(op = "create", title = name)
        val created = callResult("playlist", encodeArgs(ApplePlaylistArgs.serializer(), args)) { raw ->
            AppleJson.decodeFromString(AppleLibrarySaveId.serializer(), raw).id
        }
        val id = created.getOrNull()?.takeIf { it.isNotBlank() } ?: return created.map { "" }
        if (videoIds.isNotEmpty()) {
            val added = addToPlaylist(id, videoIds)
            if (added.isFailure) return Result.failure(added.exceptionOrNull() ?: IllegalStateException("Could not add tracks."))
        }
        return Result.success(id)
    }

    suspend fun addToPlaylist(
        playlistId: String,
        videoIds: List<String>,
    ): Result<Map<String, String>> {
        if (playlistId.isBlank()) return unsupported
        if (videoIds.isEmpty()) return Result.success(emptyMap())
        val args = ApplePlaylistArgs(op = "addTracks", id = playlistId, trackIds = videoIds)
        return callResult("playlist", encodeArgs(ApplePlaylistArgs.serializer(), args)) { _ ->
            videoIds.associateWith { "" }
        }
    }

    suspend fun removeFromPlaylist(
        playlistId: String,
        entries: List<Pair<String, String>>,
    ): Result<Unit> {
        if (playlistId.isBlank()) return unsupported
        val tracks = entries.mapNotNull { it.second.takeIf(String::isNotBlank) }
        if (tracks.isEmpty()) return Result.success(Unit)
        val args = ApplePlaylistArgs(op = "removeTracks", id = playlistId, trackIds = tracks)
        return callResult("playlist", encodeArgs(ApplePlaylistArgs.serializer(), args)) { Unit }
    }

    suspend fun playlistEntries(browseId: String): Result<List<Song>> = browseSongs(browseId).map { it.songs }

    suspend fun reorderPlaylist(
        playlistId: String,
        current: List<String>,
        target: List<String>,
    ): Result<Unit> {
        if (playlistId.isBlank()) return unsupported
        if (current == target) return Result.success(Unit)
        val args = ApplePlaylistArgs(op = "reorder", id = playlistId, current = current, target = target)
        return callResult("playlist", encodeArgs(ApplePlaylistArgs.serializer(), args)) { Unit }
    }

    suspend fun renamePlaylist(playlistId: String, title: String): Result<Unit> {
        if (playlistId.isBlank() || title.isBlank()) return unsupported
        val args = ApplePlaylistArgs(op = "rename", id = playlistId, title = title)
        return callResult("playlist", encodeArgs(ApplePlaylistArgs.serializer(), args)) { Unit }
    }

    suspend fun deletePlaylist(playlistId: String): Result<Unit> {
        if (playlistId.isBlank()) return unsupported
        val args = ApplePlaylistArgs(op = "delete", id = playlistId)
        return callResult("playlist", encodeArgs(ApplePlaylistArgs.serializer(), args)) { Unit }
    }

    suspend fun artistPage(browseId: String): Result<ArtistPage> {
        val target = AppleIds.targetOf(browseId) ?: return unsupported
        if (target.kind != "artist" || target.id.isBlank()) return unsupported
        return applePage(target).map { page ->
            val tracks = page.sections.firstOrNull { it.kind == "tracks" || it.kind == "list" }
            val songs = tracks?.items.orEmpty()
                .filter { it.kind == "song" || it.kind == "video" }
                .mapNotNull { it.toSong() }
            val sections = page.sections
                .filter { it !== tracks }
                .mapNotNull { it.toHomeShelf() }
            ArtistPage(
                songs = songs,
                moreSongsBrowseId = null,
                sections = sections,
                thumbnailUrl = page.imageUrl.ifBlank { page.wideUrl }.let(::squareArtwork),
                name = page.title.takeIf { it.isNotBlank() },
                description = page.description.takeIf { it.isNotBlank() },
            )
        }
    }

    suspend fun artistLanding(browseId: String): Result<ArtistPage> = artistPage(browseId)

    suspend fun watchQueue(target: WatchTarget): Result<List<Song>> = Result.success(emptyList())

    suspend fun playlistAsAudio(playlistId: String): Result<List<Song>> = Result.success(emptyList())

    suspend fun mixedForYou(): Result<List<ShelfItem>> = mixedForYouKeyed().map { list -> list.map { it.item } }

    /** The stations and shows on Apple Music's "radio" grouping, as one flat list. */
    suspend fun mixedForYouKeyed(): Result<List<KeyedMix>> = appleGrouping(GROUPING_RADIO).map { page ->
        page.sections
            .flatMap { section -> section.items.mapNotNull { it.toShelfItem() } }
            .filter { it.title.isNotBlank() }
            .distinctBy { it.browseId ?: it.videoId ?: it.title }
            .map { KeyedMix(item = it, englishTitle = it.title) }
    }

    suspend fun recentHistory(): Result<List<Song>> = Result.success(emptyList())

    // ---- Apple Music wiring -------------------------------------------------

    private const val RECENT_LIMIT = 20
    private const val HISTORY_LIMIT = 60
    private const val SEARCH_LIMIT = 25
    private const val TYPEAHEAD_LIMIT = 8
    private const val SQUARE_ART_PX = 600
    private const val WIDE_ART_W = 720
    private const val WIDE_ART_H = 405

    private val APPLE_RENDITION = Regex("""\d+x\d+bb(-\d+)?\.jpg""")

    private fun <T> encodeArgs(serializer: KSerializer<T>, value: T): String =
        AppleJson.encodeToString(serializer, value)

    private suspend fun callBridge(method: String, argsJson: String): String {
        val bridge = CoreBridgeRegistry.bridge
            ?: throw IllegalStateException("Apple Music is not available.")
        return bridge.call(method, argsJson)
    }

    private suspend fun <T> callResult(method: String, argsJson: String, decode: (String) -> T): Result<T> =
        try {
            Result.success(decode(callBridge(method, argsJson)))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            Result.failure(e)
        }

    private const val GROUPING_NEW = "music"
    private const val GROUPING_RADIO = "radio"
    private const val KIND_NEW_SHELF = "new"
    private const val LIKED_TITLE = "Liked Music"
    private const val LIKED_SHELF = "Liked Songs"
    private const val LIKED_KIND_TOKEN = "liked-songs"
    private const val LIBRARY_PAGE_SIZE = 50

    private const val ARTIST_LOOKUP_LIMIT = 10

    private fun AppleIds.PageTarget.toArgs(): ApplePageArgs = ApplePageArgs(
        kind = kind,
        id = id,
        view = view,
        resourceType = resourceType,
        genreId = genreId,
        path = path,
        next = next,
    )

    /** The cursor token kept in `SongPage`/`DetailPage`/`ShelfPage`, or null when the page ended. */
    private fun AppleIds.PageTarget.toToken(next: String): String? {
        if (next.isBlank()) return null
        return encodeArgs(
            ApplePageContinuation.serializer(),
            ApplePageContinuation(
                kind = kind,
                id = id,
                view = view,
                resourceType = resourceType,
                genreId = genreId,
                path = path,
                next = next,
            ),
        )
    }

    private fun ApplePageContinuation.toTarget(): AppleIds.PageTarget = AppleIds.PageTarget(
        kind = kind,
        id = id,
        view = view,
        resourceType = resourceType,
        genreId = genreId,
        path = path,
        next = next,
    )

    private fun decodePageContinuation(token: String): ApplePageContinuation? =
        runCatching { AppleJson.decodeFromString(ApplePageContinuation.serializer(), token) }.getOrNull()

    private suspend fun applePage(target: AppleIds.PageTarget): Result<ApplePageDto> =
        callPage("page", target.toArgs())

    private suspend fun pageMore(cont: ApplePageContinuation): Result<ApplePageDto> =
        callPage("pageMore", cont.toTarget().toArgs())

    private suspend fun callPage(method: String, args: ApplePageArgs): Result<ApplePageDto> =
        callResult(method, encodeArgs(ApplePageArgs.serializer(), args)) { raw ->
            AppleJson.decodeFromString(ApplePageDto.serializer(), raw)
        }

    /**
     * Appends the next slice of a "See All" page to the shelves already on
     * screen. A continuation carries later items of the same shelf, so they
     * join its last shelf, skipping anything already listed.
     */
    fun mergeShelfPages(current: List<HomeShelf>, more: List<HomeShelf>): List<HomeShelf> {
        val added = more.flatMap { it.items }
        if (added.isEmpty()) return current
        if (current.isEmpty()) return more
        val known = current.flatMap { it.items }.mapTo(HashSet()) { shelfItemKey(it) }
        val fresh = added.filter { known.add(shelfItemKey(it)) }
        if (fresh.isEmpty()) return current
        val last = current.last()
        return current.dropLast(1) + last.copy(items = last.items + fresh)
    }

    private fun shelfItemKey(item: ShelfItem): String =
        item.videoId?.let { "v:$it" }
            ?: item.browseId?.let { "b:$it" }
            ?: "t:${item.title}|${item.subtitle}"

    private suspend fun appleGrouping(name: String): Result<ApplePageDto> {
        val args = AppleGroupingArgs(name = name)
        return callResult("grouping", encodeArgs(AppleGroupingArgs.serializer(), args)) { raw ->
            AppleJson.decodeFromString(ApplePageDto.serializer(), raw)
        }
    }

    private fun ApplePageDto.toSongPage(target: AppleIds.PageTarget? = null): SongPage = SongPage(
        songs = trackSongs(),
        continuation = target?.toToken(next),
        header = BrowseHeader(
            title = title,
            subtitle = subtitle,
            thumbnailUrl = squareArtwork(imageUrl.ifBlank { wideUrl }),
        ),
        description = description.takeIf { it.isNotBlank() },
        sections = contentSections(),
        owned = owned,
    )

    private fun ApplePageDto.toShelfPage(target: AppleIds.PageTarget): ShelfPage = ShelfPage(
        // Continuation slices come back without their section title; the
        // target's view (or kind) stands in so the slice is not dropped as an
        // unnamed shelf before it can be appended.
        shelves = sections.mapNotNull { it.toHomeShelf(fallbackTitle = target.view.ifBlank { target.kind }) },
        continuation = target.toToken(next),
    )

    private fun ApplePageDto.toDetailPage(
        browseId: String,
        kind: String,
        type: BrowseType,
        target: AppleIds.PageTarget? = null,
    ): DetailPage = DetailPage(
        browseId = browseId,
        title = title,
        subtitle = subtitle,
        thumbnailUrl = squareArtwork(imageUrl.ifBlank { wideUrl }),
        songs = UiState.Success(trackSongs()),
        type = type,
        continuation = target?.toToken(next),
        sections = contentSections(),
        description = description.takeIf { it.isNotBlank() },
        kind = this.kind.ifBlank { kind },
        library = libraryState(kind, target),
        owned = owned,
    )

    /**
     * Whether an album or playlist page is saved and what id changes that.
     * Only album and playlist pages offer the save control; library pages
     * carry their own library id, catalog pages their catalog id.
     */
    private fun ApplePageDto.libraryState(kind: String, target: AppleIds.PageTarget?): LibraryState? {
        if (kind != "album" && kind != "playlist") return null
        if (this.kind == "liked") return null
        val id = libraryId.ifBlank { target?.id.orEmpty() }
        if (id.isBlank()) return null
        return LibraryState(playlistId = id, saved = inLibrary)
    }

    /**
     * Apple's shelves besides the track list that became [trackSongs]. A
     * tracks or list shelf is the page's song list already, so keeping it here
     * would draw those rows twice.
     */
    private fun ApplePageDto.contentSections(): List<HomeShelf> = sections
        .filter { it.kind != "tracks" && it.kind != "list" }
        .mapNotNull { it.toHomeShelf() }

    /** The playable tracks of a detail page: its tracks shelf, or every song it carries. */
    private fun ApplePageDto.trackSongs(): List<Song> {
        val tracks = sections
            .filter { it.kind == "tracks" || it.kind == "list" }
            .flatMap { it.items }
            .filter { it.kind == "song" || it.kind == "video" }
            .mapNotNull { it.toSong() }
        return tracks.ifEmpty {
            sections.flatMap { it.items }
                .filter { it.kind == "song" || it.kind == "video" }
                .mapNotNull { it.toSong() }
        }
    }

    private fun appleTypes(filter: SearchFilter): List<String>? = when (filter) {
        SearchFilter.ALL -> emptyList()
        SearchFilter.SONGS -> listOf("songs")
        SearchFilter.VIDEOS -> listOf("music-videos")
        SearchFilter.ALBUMS -> listOf("albums")
        SearchFilter.ARTISTS -> listOf("artists")
        SearchFilter.PLAYLISTS -> listOf("playlists")
        SearchFilter.LIBRARY -> null
    }

    private suspend fun searchApple(
        term: String,
        filter: SearchFilter,
        types: List<String>,
        offset: Int,
        limit: Int,
    ): Result<SearchPage> {
        val args = AppleSearchArgs(term = term, types = types, limit = limit, offset = offset)
        return callResult("search", encodeArgs(AppleSearchArgs.serializer(), args)) { raw ->
            val dto = AppleJson.decodeFromString(AppleSearchDto.serializer(), raw)
            val next = dto.groups.mapNotNull { g -> g.nextOffset.takeIf { it > 0 } }.maxOrNull()
            val continuation = next?.let {
                encodeArgs(AppleSearchContinuation.serializer(), AppleSearchContinuation(term = term, offset = it))
            }
            SearchPage(rows = searchRows(dto.groups, filter), continuation = continuation)
        }
    }

    private fun searchRows(groups: List<AppleGroupDto>, filter: SearchFilter): List<SearchResult> {
        val songs = LinkedHashMap<String, Song>()
        val browses = LinkedHashMap<String, SearchResult>()
        for (group in groups) {
            for (item in group.items) {
                when (item.kind) {
                    "song", "video" -> item.toSong()?.let { songs.putIfAbsent(it.videoId, it) }
                    "album" -> addBrowseRow(browses, item, BrowseType.ALBUM)
                    "artist" -> addBrowseRow(browses, item, BrowseType.ARTIST)
                    "playlist" -> addBrowseRow(browses, item, BrowseType.PLAYLIST)
                    "station", "curator", "folder" -> addBrowseRow(browses, item, BrowseType.OTHER)
                    else -> Unit
                }
            }
        }
        val rows = ArrayList<SearchResult>(songs.size + browses.size)
        if (filter == SearchFilter.ALL && songs.isNotEmpty()) {
            val iterator = songs.values.iterator()
            rows += SearchResult.TopTrack(iterator.next())
            while (iterator.hasNext()) rows += SearchResult.Track(iterator.next())
        } else {
            songs.values.forEach { rows += SearchResult.Track(it) }
        }
        rows += browses.values
        return rows
    }

    private fun addBrowseRow(
        out: MutableMap<String, SearchResult>,
        item: AppleItemDto,
        type: BrowseType,
    ) {
        val id = item.catalogId.ifBlank { item.id }
        if (id.isBlank() || item.title.isBlank()) return
        val browseId = AppleIds.encode(item.kind, id)
        out.putIfAbsent(
            browseId,
            SearchResult.Browse(
                BrowseItem(
                    browseId = browseId,
                    title = item.title,
                    subtitle = item.subtitle,
                    thumbnailUrl = squareArtwork(
                        item.artwork.ifBlank { item.wideArtwork.ifBlank { item.tallArtwork } },
                    ),
                    type = type,
                ),
            ),
        )
    }

    private fun AppleSectionDto.toHomeShelf(fallbackTitle: String = ""): HomeShelf? {
        val style = kind.lowercase()
        val items = items.mapNotNull { it.toShelfItem() }
        val heading = title.ifBlank { kicker }.ifBlank { fallbackTitle }
        if (items.isEmpty()) {
            // Apple's paragraph blocks carry their words in the subtitle and no cards.
            if (style == "text" && subtitle.isNotBlank()) {
                return HomeShelf(
                    title = heading,
                    items = emptyList(),
                    subtitle = subtitle,
                    style = style,
                    kicker = kicker,
                )
            }
            return null
        }
        // Hero and live shelves are headed by their cards, not by Apple's section name.
        if (heading.isBlank() && style != "hero" && style != "live" && style != "featured") return null
        val layout = when (style) {
            "tracks", "list" -> ShelfLayout.LIST
            "live" -> ShelfLayout.VIDEO
            else -> if (items.all { it.isVideo }) ShelfLayout.VIDEO else ShelfLayout.CARDS
        }
        val more = when {
            moreKind.isNotBlank() && (
                moreId.isNotBlank() || moreGenreId.isNotBlank() ||
                    morePath.isNotBlank() || moreView.isNotBlank() || moreKind == "charts"
                ) -> AppleIds.encodeTarget(
                kind = moreKind,
                id = moreId,
                view = moreView,
                resourceType = moreResourceType,
                genreId = moreGenreId,
                path = morePath,
            )
            moreId.isNotBlank() -> AppleIds.encode("link", moreId)
            moreUrl.isNotBlank() && (moreUrl.startsWith("http://") || moreUrl.startsWith("https://")) ->
                AppleIds.encode(AppleIds.URL_KIND, moreUrl)
            else -> null
        }
        return HomeShelf(
            title = heading,
            items = items,
            subtitle = subtitle,
            moreBrowseId = more,
            layout = layout,
            style = style,
            kicker = kicker,
            seed = seed?.toShelfItem(),
        )
    }

    private fun AppleItemDto.toShelfItem(): ShelfItem? = when (kind) {
        "song" -> {
            val songId = catalogId.ifBlank { id }
            if (songId.isBlank()) {
                null
            } else {
                ShelfItem(
                    title = title,
                    subtitle = subtitle,
                    thumbnailUrl = squareArtwork(artwork.ifBlank { wideArtwork }),
                    videoId = songId,
                    browseId = null,
                    isVideo = false,
                    badge = badge,
                    note = note,
                    isExplicit = explicit,
                    libraryId = libraryId,
                    pinned = pinned,
                )
            }
        }
        "video" -> {
            val videoId = catalogId.ifBlank { id }
            if (videoId.isBlank()) {
                null
            } else {
                ShelfItem(
                    title = title,
                    subtitle = subtitle,
                    thumbnailUrl = wideArtworkUrl(wideArtwork.ifBlank { artwork }),
                    videoId = videoId,
                    browseId = null,
                    isVideo = true,
                    badge = badge,
                    note = note,
                    wideThumbnailUrl = wideArtworkUrl(wideArtwork.ifBlank { artwork }),
                    isExplicit = explicit,
                    libraryId = libraryId,
                    pinned = pinned,
                )
            }
        }
        "album", "artist", "playlist", "station", "curator", "folder" -> {
            val itemId = catalogId.ifBlank { id }
            if (itemId.isBlank()) {
                null
            } else {
                ShelfItem(
                    title = title,
                    subtitle = subtitle,
                    thumbnailUrl = squareArtwork(artwork.ifBlank { tallArtwork.ifBlank { wideArtwork } }),
                    videoId = null,
                    browseId = AppleIds.encode(kind, itemId),
                    isVideo = false,
                    badge = badge,
                    note = note,
                    wideThumbnailUrl = wideArtworkUrl(wideArtwork.ifBlank { tallArtwork.ifBlank { artwork } }),
                    isExplicit = explicit,
                    libraryId = libraryId,
                    pinned = pinned,
                    isLive = isLive,
                )
            }
        }
        "link" -> {
            val web = url.trim()
            val link = when {
                targetKind.isNotBlank() && (
                    targetId.isNotBlank() || targetGenreId.isNotBlank() ||
                        targetPath.isNotBlank() || targetView.isNotBlank() || targetKind == "charts"
                    ) -> AppleIds.encodeTarget(
                    kind = targetKind,
                    id = targetId,
                    view = targetView,
                    resourceType = targetResourceType,
                    genreId = targetGenreId,
                    path = targetPath,
                )
                targetKind.isNotBlank() && id.isNotBlank() -> AppleIds.encode(targetKind, id)
                web.startsWith("http://") || web.startsWith("https://") -> AppleIds.encode(AppleIds.URL_KIND, web)
                id.isNotBlank() -> AppleIds.encode(AppleIds.LINK_KIND, id)
                else -> null
            }
            if (title.isBlank() || link == null) {
                null
            } else {
                ShelfItem(
                    title = title,
                    subtitle = subtitle,
                    thumbnailUrl = squareArtwork(artwork.ifBlank { wideArtwork }),
                    videoId = null,
                    browseId = link,
                    isVideo = false,
                    badge = badge,
                    note = note,
                    wideThumbnailUrl = wideArtworkUrl(wideArtwork.ifBlank { artwork }),
                    libraryId = libraryId,
                    pinned = pinned,
                )
            }
        }
        else -> null
    }

    private fun AppleSongDto.toShelfItem(): ShelfItem? {
        val songId = id.ifBlank { libraryId }
        if (songId.isBlank()) return null
        return ShelfItem(
            title = title,
            subtitle = artist,
            thumbnailUrl = squareArtwork(artwork),
            videoId = songId,
            browseId = null,
        )
    }

    private fun AppleSongDto.toSong(): Song? {
        val songId = id.ifBlank { libraryId }
        if (songId.isBlank()) return null
        return Song(
            videoId = songId,
            title = title,
            artist = artist,
            thumbnailUrl = squareArtwork(artwork),
            durationText = formatDuration(durationMs),
            albumName = album.ifBlank { null },
            setVideoId = libraryId.takeIf { it.isNotBlank() },
            feedbackToken = feedbackToken.ifBlank { null },
        )
    }

    private fun AppleItemDto.toSong(): Song? {
        val songId = catalogId.ifBlank { id }
        if (songId.isBlank() || title.isBlank()) return null
        val video = kind == "video"
        return Song(
            videoId = songId,
            title = title,
            artist = artist.ifBlank { subtitle },
            thumbnailUrl = if (video) {
                wideArtworkUrl(wideArtwork.ifBlank { artwork })
            } else {
                squareArtwork(artwork.ifBlank { wideArtwork })
            },
            durationText = formatDuration(durationMs),
            artistId = artistId.takeIf { it.isNotBlank() }?.let { AppleIds.encode("artist", it) },
            albumId = albumId.takeIf { it.isNotBlank() }?.let { AppleIds.encode("album", it) },
            albumName = album.takeIf { it.isNotBlank() },
            isVideo = video,
            isExplicit = explicit,
            trackNumber = track.takeIf { it > 0 },
            setVideoId = libraryId.takeIf { it.isNotBlank() },
        )
    }

    private fun squareArtwork(url: String): String? =
        url.takeIf { it.isNotBlank() }?.artworkAt(SQUARE_ART_PX)

    private fun wideArtworkUrl(url: String): String? {
        if (url.isBlank()) return null
        return if ("{w}" in url || "{h}" in url) {
            url.replace("{w}x{h}", "${WIDE_ART_W}x${WIDE_ART_H}")
                .replace("{w}", WIDE_ART_W.toString())
                .replace("{h}", WIDE_ART_H.toString())
                .replace("{c}", "bb")
                .replace("{f}", "jpg")
                .replace("{q}", "80")
        } else {
            APPLE_RENDITION.replace(url) { m -> "${WIDE_ART_W}x${WIDE_ART_H}bb${m.groupValues[1]}.jpg" }
        }
    }

    private fun formatDuration(ms: Long): String? {
        if (ms <= 0) return null
        val totalSeconds = (ms + 500) / 1000
        val seconds = totalSeconds % 60
        return "${totalSeconds / 60}:${seconds.toString().padStart(2, '0')}"
    }
}
