package app.fujitone.data

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * Wire shapes of the Go core's catalogue replies (`core/fujitone/catalog.go`
 * and `call.go`). Kept private to the catalogue layer: every screen still sees
 * the shared `Song` / `HomeShelf` / `SearchResult` models.
 */
internal val AppleJson = Json {
    ignoreUnknownKeys = true
    isLenient = true
}

@Serializable
internal data class AppleItemDto(
    val kind: String = "",
    val id: String = "",
    val catalogId: String = "",
    val libraryId: String = "",
    val title: String = "",
    val subtitle: String = "",
    val note: String = "",
    val badge: String = "",
    val artist: String = "",
    val album: String = "",
    val artistId: String = "",
    val albumId: String = "",
    val artwork: String = "",
    val wideArtwork: String = "",
    val tallArtwork: String = "",
    val videoUrl: String = "",
    val color: String = "",
    val textColor: String = "",
    val durationMs: Long = 0,
    val track: Int = 0,
    val disc: Int = 0,
    val trackCount: Int = 0,
    val releaseDate: String = "",
    val genre: String = "",
    val explicit: Boolean = false,
    val isLive: Boolean = false,
    val popular: Boolean = false,
    val uploaded: Boolean = false,
    val inLibrary: Boolean = false,
    val inFavorites: Boolean = false,
    val pinned: Boolean = false,
    val audioTraits: List<String> = emptyList(),
    val url: String = "",
    val targetKind: String = "",
    val targetId: String = "",
    val targetGenreId: String = "",
    val targetResourceType: String = "",
    val targetView: String = "",
    val targetPath: String = "",
)

@Serializable
internal data class AppleSectionDto(
    val kind: String = "",
    val title: String = "",
    val subtitle: String = "",
    val kicker: String = "",
    val moreUrl: String = "",
    val moreKind: String = "",
    val moreId: String = "",
    val moreGenreId: String = "",
    val moreResourceType: String = "",
    val moreView: String = "",
    val morePath: String = "",
    val next: String = "",
    val seed: AppleItemDto? = null,
    val items: List<AppleItemDto> = emptyList(),
)

@Serializable
internal data class ApplePageDto(
    val kind: String = "",
    val title: String = "",
    val subtitle: String = "",
    val description: String = "",
    val imageUrl: String = "",
    val wideUrl: String = "",
    val color: String = "",
    val sections: List<AppleSectionDto> = emptyList(),
    val next: String = "",
    val total: Int = 0,
    val inLibrary: Boolean = false,
    val libraryId: String = "",
    /** Whether the account made this library playlist; absent on pages that don't say. */
    val owned: Boolean? = null,
)

@Serializable
internal data class AppleGroupDto(
    val key: String = "",
    val name: String = "",
    val style: String = "",
    val nextOffset: Int = 0,
    val items: List<AppleItemDto> = emptyList(),
)

@Serializable
internal data class AppleSearchDto(
    val term: String = "",
    val groups: List<AppleGroupDto> = emptyList(),
)

@Serializable
internal data class AppleSongDto(
    val id: String = "",
    val libraryId: String = "",
    val title: String = "",
    val artist: String = "",
    val album: String = "",
    val artwork: String = "",
    val durationMs: Long = 0,
    val uploaded: Boolean = false,
    val audioTraits: List<String> = emptyList(),
    val feedbackToken: String = "",
)

@Serializable
internal data class AppleSongsDto(
    val songs: List<AppleSongDto> = emptyList(),
)

@Serializable
internal data class AppleSuggestionsDto(
    val suggestions: List<String> = emptyList(),
)

@Serializable
internal data class AppleAccountDto(
    val id: String = "",
    val name: String = "",
    val displayName: String = "",
    val avatarUrl: String = "",
    val region: String = "",
    @SerialName("default") val isDefault: Boolean = false,
    val subscriptionActive: Boolean? = null,
    val subscriptionState: String? = null,
)

@Serializable
internal data class AppleSearchArgs(
    val term: String,
    val types: List<String> = emptyList(),
    val limit: Int = 0,
    val offset: Int = 0,
)

@Serializable
internal data class AppleTermArgs(val term: String)

@Serializable
internal data class AppleLimitArgs(val limit: Int)

@Serializable
internal data class AppleSearchContinuation(val term: String, val offset: Int)

@Serializable
internal data class ApplePageArgs(
    val kind: String,
    val id: String = "",
    val view: String = "",
    val resourceType: String = "",
    val genreId: String = "",
    val path: String = "",
    val next: String = "",
    val limit: Int = 0,
)

/** A page's continuation cursor, kept inside `SongPage`/`DetailPage` continuation tokens. */
@Serializable
internal data class ApplePageContinuation(
    val kind: String,
    val id: String = "",
    val view: String = "",
    val resourceType: String = "",
    val genreId: String = "",
    val path: String = "",
    val next: String = "",
)

@Serializable
internal data class AppleGroupingArgs(val name: String)

@Serializable
internal data class AppleRadioArgs(val seedId: String)

@Serializable
internal data class AppleStationNextArgs(val stationId: String, val limit: Int = 0)

@Serializable
internal data class AppleStationDto(
    val id: String = "",
    val name: String = "",
    val subtitle: String = "",
    val description: String = "",
    val artworkUrl: String = "",
    val wideUrl: String = "",
    val format: String = "",
    val live: Boolean = false,
)

@Serializable
internal data class AppleStationsDto(
    val stations: List<AppleStationDto> = emptyList(),
)

@Serializable
internal data class AppleRateArgs(
    val trackId: String,
    val on: Boolean,
    val status: String = "",
)

@Serializable
internal data class AppleSongMenuArgs(val trackId: String)

@Serializable
internal data class AppleSongMenuDto(
    val likeStatus: Int = 0,
    val inLibrary: Boolean = false,
    val addToLibraryToken: String = "",
    val removeFromLibraryToken: String = "",
)

@Serializable
internal data class ApplePlaylistOwnedArgs(val id: String)

@Serializable
internal data class ApplePlaylistOwnedDto(val owned: Boolean = false)

@Serializable
internal data class AppleLibraryDto(
    val kind: String = "",
    val title: String = "",
    val subtitle: String = "",
    val artwork: String = "",
    val liked: List<AppleSongDto> = emptyList(),
    val songs: List<AppleSongDto> = emptyList(),
    val sections: List<AppleSectionDto> = emptyList(),
    val items: List<AppleItemDto> = emptyList(),
    val pins: List<AppleItemDto> = emptyList(),
    val total: Int = 0,
    val hasMore: Boolean = false,
    val next: String = "",
)

@Serializable
internal data class AppleLibraryArgs(
    val kind: String = "all",
    val id: String = "",
    val sort: String = "",
    val favorites: Boolean = false,
    val term: String = "",
    val offset: Int = 0,
    val limit: Int = 0,
)

@Serializable
internal data class AppleLibraryPinArgs(
    val id: String,
    val on: Boolean,
    val after: String = "",
)

@Serializable
internal data class AppleLibrarySaveArgs(
    val kind: String,
    val id: String,
    val on: Boolean,
)

@Serializable
internal data class AppleLibrarySaveId(val id: String = "")

@Serializable
internal data class ApplePlaylistArgs(
    val op: String,
    val id: String = "",
    val title: String = "",
    val trackIds: List<String> = emptyList(),
    val current: List<String> = emptyList(),
    val target: List<String> = emptyList(),
)

/** The continuation cursor of a library list (kind pages and favorites). */
@Serializable
internal data class AppleLibraryContinuation(
    val kind: String,
    val sort: String = "",
    val term: String = "",
    val favorites: Boolean = false,
    val offset: Int = 0,
    val limit: Int = 0,
)

/**
 * The quality policy the Go core's resolver runs under. An empty [mode] means
 * "prefer quality"; [maxSampleRate]/[maxBitDepth]/[maxBitRate] are ceilings
 * (0 = no limit). Encoded with defaults omitted so an empty policy is `{}`.
 */
@Serializable
data class AppleQualityPolicy(
    val mode: String = "",
    val maxSampleRate: Int = 0,
    val maxBitDepth: Int = 0,
    val maxBitRate: Int = 0,
    /**
     * PCM engine render hint for an E-AC-3/JOC stream: `binaural`, `downmix`
     * or `multichannel`. Empty leaves the engine's own default in place.
     */
    val render: String = "",
) {
    fun toJson(): String = ApplePolicyJson.encodeToString(serializer(), this)
}

private val ApplePolicyJson = Json { encodeDefaults = false }

@Serializable
internal data class AppleStreamArgs(
    val trackId: String,
    val quality: String,
    val policy: AppleQualityPolicy? = null,
)

@Serializable
internal data class AppleTrackArgs(val trackId: String)

@Serializable
internal data class AppleLyricsArgs(
    val trackId: String,
    val language: String = "",
    val script: String = "",
)

@Serializable
internal data class AppleLyricsDto(val ttml: String = "")

@Serializable
internal data class AppleMotionArgs(
    val kind: String,
    val ids: List<String> = emptyList(),
)

@Serializable
internal data class AppleMotionColorsDto(
    val bgColor: String = "",
    val textColor1: String = "",
    val textColor2: String = "",
    val textColor3: String = "",
    val textColor4: String = "",
)

@Serializable
internal data class AppleMotionItemDto(
    val square: String = "",
    val tall: String = "",
    val squareColors: AppleMotionColorsDto? = null,
    val tallColors: AppleMotionColorsDto? = null,
)

@Serializable
internal data class AppleMotionDto(
    val items: Map<String, AppleMotionItemDto> = emptyMap(),
)

/** Apple's editorial motion artwork for one catalog item: two looping HLS URLs. */
data class AppleMotionArtwork(
    val square: String = "",
    val tall: String = "",
) {
    val isEmpty: Boolean get() = square.isBlank() && tall.isBlank()
}

/** Where the playing song came from, in the terms Apple's play-activity service expects. */
data class PlayActivityContainer(
    val kind: String = "",
    val id: String = "",
    val catalogId: String = "",
    val version: String = "",
)

/** One serialized player event for the opt-in play-activity reporter. */
data class PlayActivityEvent(
    val action: String,
    val trackId: String = "",
    val durationMs: Long = 0,
    val positionMs: Long = 0,
    val fromMs: Long = 0,
    val waitMs: Long = 0,
    val reason: Int = 0,
    val resumed: Boolean = false,
    val autoplay: Boolean = false,
    val shuffle: Boolean = false,
    val repeat: Int = 0,
    val container: PlayActivityContainer? = null,
)

@Serializable
internal data class AppleMusicVideoArgs(
    val trackId: String,
    val quality: String = "best",
)

@Serializable
internal data class AppleMusicVideoDto(
    val url: String = "",
    val title: String = "",
    val bytes: Long = 0,
    val cached: Boolean = false,
)

@Serializable
internal data class AppleActivityContainer(
    val kind: String = "",
    val id: String = "",
    val catalogId: String = "",
    val version: String = "",
)

@Serializable
internal data class AppleActivityArgs(
    val action: String,
    val trackId: String = "",
    val durationMs: Long = 0,
    val positionMs: Long = 0,
    val fromMs: Long = 0,
    val waitMs: Long = 0,
    val reason: Int = 0,
    val resumed: Boolean = false,
    val autoplay: Boolean = false,
    val shuffle: Boolean = false,
    val repeat: Int = 0,
    val container: AppleActivityContainer? = null,
)

@Serializable
internal data class AppleStreamUrlDto(
    val id: String = "",
    val url: String = "",
    val headers: Map<String, String> = emptyMap(),
    val type: String = "",
    val codec: String = "",
    val requestedQuality: String = "",
    val quality: String = "",
    val fallbackReason: String = "",
    val sampleRate: Int = 0,
    val bitDepth: Int = 0,
    val bitRate: Int = 0,
    val atmos: Boolean = false,
    val noAtmos: Boolean = false,
    val durationMs: Long = 0,
    val size: Long = 0,
    val policyMode: String = "",
    val soundCheckGainDb: Double = 0.0,
    val loudnessLkfs: Double = 0.0,
    val renderedAs: String = "",
)

/** A playable stream: the URL the phone's player opens and the format facts beside it. */
data class StreamTarget(
    val url: String,
    val headers: Map<String, String> = emptyMap(),
    val type: String = "",
    val codec: String = "",
    val quality: String = "",
    val sampleRate: Int = 0,
    val bitDepth: Int = 0,
    val bitRate: Int = 0,
    val atmos: Boolean = false,
    val durationMs: Long = 0,
    val size: Long = 0,
    /** Whether the ask deliberately avoided Atmos (lossless/Hi-Res ask). */
    val noAtmos: Boolean = false,
    /** The quality policy mode the selection ran under; empty for prefer-quality. */
    val policyMode: String = "",
    /** Apple's Sound Check normalization gain in dB; 0 when Apple sent no loudness metadata. */
    val soundCheckGainDb: Double = 0.0,
    /** The track's measured loudness in LKFS; 0 when unknown. */
    val loudnessLkfs: Double = 0.0,
    /** Playback mode the source already applied: `binaural` or `downmix`. */
    val renderedAs: String = "",
)
