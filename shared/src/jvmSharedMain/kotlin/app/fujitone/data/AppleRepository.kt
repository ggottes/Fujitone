package app.fujitone.data

import app.fujitone.data.model.Account
import app.fujitone.data.model.AccountChannel
import app.fujitone.data.model.ArtistPage
import app.fujitone.data.model.HomeFeed
import app.fujitone.data.model.HomeShelf
import app.fujitone.data.model.KeyedMix
import app.fujitone.data.model.LibraryPage
import app.fujitone.data.model.LibraryState
import app.fujitone.data.model.LikeStatus
import app.fujitone.data.model.MoodGenreSection
import app.fujitone.data.model.PlaylistPrivacy
import app.fujitone.data.model.SearchFilter
import app.fujitone.data.model.SearchResult
import app.fujitone.data.model.ShelfItem
import app.fujitone.data.model.Song
import app.fujitone.data.model.SongMenu
import app.fujitone.data.model.UserPlaylist
import app.fujitone.data.model.VersionTimeMap
import app.fujitone.data.model.WatchTarget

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

    suspend fun home(chipParams: String? = null): Result<HomeFeed> =
        Result.success(HomeFeed(shelves = emptyList(), continuation = null))

    suspend fun homeRecentlyPlayed(): Result<HomeShelf?> = Result.success(null)

    suspend fun homeSupplement(browseId: String): Result<List<HomeShelf>> = Result.success(emptyList())

    val HOME_SUPPLEMENT_BROWSE_IDS = emptyList<String>()

    suspend fun moreHome(token: String): Result<HomeFeed> =
        Result.success(HomeFeed(shelves = emptyList(), continuation = null))

    suspend fun history(): Result<List<Song>> = Result.success(emptyList())

    suspend fun recents(): Result<List<Song>> = Result.success(emptyList())

    suspend fun removeFromHistory(token: String): Result<Unit> = unsupported

    fun invalidateHistoryCache() = Unit

    internal fun quickPicksFromHome(shelves: List<HomeShelf>, excludeSongIds: Set<String>): List<Song> =
        emptyList()

    suspend fun quickPicks(
        excludeSongIds: Set<String> = emptySet(),
        shelves: List<HomeShelf>? = null,
    ): Result<List<Song>> = Result.success(emptyList())

    const val RECENT_TITLE = "Recents"

    suspend fun moodAndGenres(): Result<List<MoodGenreSection>> = Result.success(emptyList())

    suspend fun moodGenreShelves(browseId: String, params: String?): Result<List<HomeShelf>> =
        Result.success(emptyList())

    suspend fun moodGenreArtwork(browseId: String, params: String?): Result<String?> =
        Result.success(null)

    data class SearchPage(
        val rows: List<SearchResult>,
        val continuation: String?,
    )

    suspend fun searchPage(query: String, filter: SearchFilter, anonymous: Boolean = true): Result<SearchPage> =
        Result.success(SearchPage(emptyList(), null))

    suspend fun searchContinuation(token: String, filter: SearchFilter): Result<SearchPage> =
        Result.success(SearchPage(emptyList(), null))

    suspend fun search(query: String, filter: SearchFilter): Result<List<SearchResult>> =
        searchPage(query, filter).map { it.rows }

    suspend fun searchSuggestions(input: String): Result<List<String>> = Result.success(emptyList())

    suspend fun searchTypeahead(input: String): Result<SearchPage> =
        Result.success(SearchPage(emptyList(), null))

    suspend fun resolveAudio(song: Song): Song = song

    suspend fun resolveVideo(song: Song): Song? = null

    suspend fun account(): Result<Account> = unsupported

    suspend fun accountChannels(): Result<List<AccountChannel>> = Result.success(emptyList())

    suspend fun library(): Result<LibraryPage> =
        Result.success(LibraryPage(likedSongs = emptyList(), librarySongs = emptyList(), shelves = emptyList()))

    suspend fun syncLikedMusic(
        firstToken: String?,
        loadNext: suspend (String) -> SongPage? = { moreSongs(it).getOrNull() },
    ) = Unit

    suspend fun radio(videoId: String, preferVideo: Boolean = false): Result<List<Song>> =
        Result.success(emptyList())

    suspend fun findArtistPageId(name: String): Result<String?> = Result.success(null)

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
    )

    suspend fun browseSongs(browseId: String): Result<SongPage> =
        Result.success(SongPage(songs = emptyList(), continuation = null))

    suspend fun moreSongs(token: String): Result<SongPage> =
        Result.success(SongPage(songs = emptyList(), continuation = null))

    suspend fun playlistOwned(browseId: String): Result<Boolean?> = Result.success(null)

    suspend fun allSongs(browseId: String): Result<List<Song>> = Result.success(emptyList())

    const val MAX_PAGES = 10
    const val LIKED_MUSIC = "VLLM"
    const val PLAYLISTS_SHELF = "Playlists"

    suspend fun songMenu(videoId: String): Result<SongMenu> = unsupported

    suspend fun rate(videoId: String, status: LikeStatus): Result<Unit> = unsupported

    suspend fun setLibraryStatus(token: String): Result<Unit> = unsupported

    suspend fun releaseLibraryState(browseId: String): Result<LibraryState?> = Result.success(null)

    suspend fun setSaved(playlistId: String, saved: Boolean): Result<Unit> = unsupported

    suspend fun setSubscribed(channelId: String, subscribed: Boolean): Result<Unit> = unsupported

    suspend fun userPlaylists(): Result<List<UserPlaylist>> = Result.success(emptyList())

    suspend fun libraryPlaylists(): Result<List<ShelfItem>> = Result.success(emptyList())

    suspend fun createPlaylist(
        title: String,
        privacy: PlaylistPrivacy,
        videoIds: List<String> = emptyList(),
    ): Result<String> = unsupported

    suspend fun addToPlaylist(
        playlistId: String,
        videoIds: List<String>,
    ): Result<Map<String, String>> = unsupported

    suspend fun removeFromPlaylist(
        playlistId: String,
        entries: List<Pair<String, String>>,
    ): Result<Unit> = unsupported

    suspend fun playlistEntries(browseId: String): Result<List<Song>> = Result.success(emptyList())

    suspend fun reorderPlaylist(
        playlistId: String,
        current: List<String>,
        target: List<String>,
    ): Result<Unit> = unsupported

    suspend fun renamePlaylist(playlistId: String, title: String): Result<Unit> = unsupported

    suspend fun deletePlaylist(playlistId: String): Result<Unit> = unsupported

    suspend fun artistPage(browseId: String): Result<ArtistPage> = unsupported

    suspend fun artistLanding(browseId: String): Result<ArtistPage> = unsupported

    suspend fun watchQueue(target: WatchTarget): Result<List<Song>> = Result.success(emptyList())

    suspend fun playlistAsAudio(playlistId: String): Result<List<Song>> = Result.success(emptyList())

    suspend fun mixedForYou(): Result<List<ShelfItem>> = Result.success(emptyList())

    suspend fun mixedForYouKeyed(): Result<List<KeyedMix>> = Result.success(emptyList())

    suspend fun recentHistory(): Result<List<Song>> = Result.success(emptyList())
}
