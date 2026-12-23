package app.fujitone.core

import android.content.Context
import app.fujitone.core.fujitone.Core
import app.fujitone.core.fujitone.Fujitone
import app.fujitone.core.fujitone.Result as GoResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** A typed error that crossed the Go bridge (or was produced while decoding its reply). */
data class CoreError(
    val code: String,
    val message: String,
    val detail: String = "",
) {
    /** Exception form for callers that cannot use [CoreResult] (blocking PCM reads). */
    fun asException() = CoreException(this)
}

class CoreException(val coreError: CoreError) : Exception("${coreError.code}: ${coreError.message}")

sealed interface CoreResult<out T> {
    data class Ok<T>(val value: T) : CoreResult<T>
    data class Err(val error: CoreError) : CoreResult<Nothing>
}

inline fun <T> CoreResult<T>.onOk(block: (T) -> Unit): CoreResult<T> {
    if (this is CoreResult.Ok) block(value)
    return this
}

fun <T> CoreResult<T>.valueOrNull(): T? = (this as? CoreResult.Ok)?.value

fun <T> CoreResult<T>.errorOrNull(): CoreError? = (this as? CoreResult.Err)?.error

data class Account(
    val id: String,
    /** The Apple ID the account signed in with. */
    val name: String,
    /** The Apple Music profile display name, empty when Apple didn't return one. */
    val displayName: String = "",
    val avatarUrl: String = "",
    val region: String,
    val ready: Boolean,
    val isDefault: Boolean,
    val subscriptionActive: Boolean? = null,
    val subscriptionState: String = "",
) {
    /** Profile name first, Apple ID second — never the e-mail twice. */
    val label: String get() = displayName.trim().ifBlank { name.trim() }
}

data class DeviceSlot(
    val guid: String,
    val deviceName: String,
    val productName: String,
    val registerDate: String,
    val daysRemaining: String,
    val unlinkDisabled: Boolean,
    val removable: Boolean,
    val current: Boolean,
)

data class DeviceSlotList(
    val total: Int,
    val limit: Int,
    val removable: Int,
    val locked: Int,
    val atLimit: Boolean,
    val slots: List<DeviceSlot>,
)

data class LoginReply(
    val status: String,
    val loginId: String,
    val account: Account?,
) {
    val needsTwoFactor: Boolean get() = status == "needs_2fa"
    val loggedIn: Boolean get() = status == "logged_in"
}

data class ArtworkItem(
    val kind: String,
    val id: String,
    val catalogId: String,
    val title: String,
    val subtitle: String,
    val artist: String,
    val album: String,
    val artwork: String,
    val color: String,
    val durationMs: Long,
    val audioTraits: List<String>,
    val targetKind: String,
    val targetId: String,
)

data class HomeSection(
    val kind: String,
    val title: String,
    val subtitle: String,
    val kicker: String,
    val items: List<ArtworkItem>,
)

data class HomePage(
    val title: String,
    val subtitle: String,
    val sections: List<HomeSection>,
) {
    /** Every song reachable from the Home page, in display order, de-duplicated by catalog id. */
    fun songs(): List<ArtworkItem> {
        val seen = LinkedHashSet<String>()
        val out = ArrayList<ArtworkItem>()
        for (section in sections) {
            for (item in section.items) {
                if (item.kind == "song" && item.id.isNotEmpty() && seen.add(item.id)) {
                    out.add(item)
                }
            }
        }
        return out
    }
}

data class SearchGroup(
    val key: String,
    val name: String,
    val items: List<ArtworkItem>,
)

data class SearchPage(
    val term: String,
    val groups: List<SearchGroup>,
) {
    fun songs(): List<ArtworkItem> = groups.flatMap { g -> g.items.filter { it.kind == "song" } }
}

data class StreamInfo(
    val id: String,
    val requestedQuality: String,
    val quality: String,
    val fallbackReason: String,
    val type: String,
    val codec: String,
    val sampleRate: Int,
    val bitDepth: Int,
    val bitRate: Int,
    val atmos: Boolean,
    val durationMs: Long,
    val noAtmos: Boolean = false,
    val policyMode: String = "",
    val soundCheckGainDb: Double = 0.0,
    val loudnessLkfs: Double = 0.0,
)

data class PcmInfo(
    val handle: Long,
    val id: String,
    val codec: String,
    val container: String,
    val requestedQuality: String,
    val quality: String,
    val fallbackReason: String,
    val sampleRate: Int,
    val channels: Int,
    val sourceBitDepth: Int,
    val durationMs: Long,
    val frames: Long,
    val sampleFormat: String,
    val sourceBitRate: Int = 0,
    val atmos: Boolean = false,
    val noAtmos: Boolean = false,
    val policyMode: String = "",
    val soundCheckGainDb: Double = 0.0,
    val loudnessLkfs: Double = 0.0,
    /** Real playback mode produced by the PCM engine: binaural/downmix/multichannel. */
    val renderedAs: String = "",
    /** WAVEFORMATEXTENSIBLE speaker mask for multichannel output; 0 when unspecified. */
    val channelMask: Int = 0,
)

/**
 * The one Kotlin face of the Go core (`app/libs/fujitone-core.aar`, package
 * `app.fujitone.core.fujitone`). All blocking Go calls run on [Dispatchers.IO];
 * callers get typed [CoreResult]s and never see gomobile's generated types.
 */
class FujitoneCore private constructor(private val core: Core) {

    private fun resultOrThrowBlocking(res: GoResult): JSONObject {
        val err = res.error
        if (!res.ok || err != null) {
            throw CoreException(CoreError(err?.code ?: "unknown", err?.message ?: "Something went wrong.", err?.detail ?: ""))
        }
        val data = res.data
        return if (data.isNullOrBlank() || data == "null") JSONObject() else JSONObject(data)
    }

    private fun <T> parseResult(res: GoResult, parse: (JSONObject) -> T): CoreResult<T> {
        val err = res.error
        if (!res.ok || err != null) {
            return CoreResult.Err(CoreError(err?.code ?: "unknown", err?.message ?: "Something went wrong.", err?.detail ?: ""))
        }
        return try {
            val data = res.data
            val obj = if (data.isNullOrBlank() || data == "null") JSONObject() else JSONObject(data)
            CoreResult.Ok(parse(obj))
        } catch (e: Exception) {
            CoreResult.Err(CoreError("decode", "Something went wrong.", e.message ?: e.javaClass.simpleName))
        }
    }

    private fun <T> parseListResult(res: GoResult, parseElement: (JSONObject) -> T): CoreResult<List<T>> {
        val err = res.error
        if (!res.ok || err != null) {
            return CoreResult.Err(CoreError(err?.code ?: "unknown", err?.message ?: "Something went wrong.", err?.detail ?: ""))
        }
        return try {
            val data = res.data ?: "[]"
            val arr = JSONArray(data)
            val out = ArrayList<T>(arr.length())
            for (i in 0 until arr.length()) out.add(parseElement(arr.getJSONObject(i)))
            CoreResult.Ok(out)
        } catch (e: Exception) {
            CoreResult.Err(CoreError("decode", "Something went wrong.", e.message ?: e.javaClass.simpleName))
        }
    }

    private suspend fun <T> io(call: () -> CoreResult<T>): CoreResult<T> = withContext(Dispatchers.IO) { call() }

    fun signedIn(): Boolean = core.signedIn()

    suspend fun accounts(): CoreResult<List<Account>> = io {
        parseListResult(core.accounts()) { o -> parseAccount(o) }
    }

    /** Device slots (authorized devices) bound to an Apple Account. */
    suspend fun deviceSlots(accountId: String): CoreResult<DeviceSlotList> =
        when (val res = call("deviceSlots", JSONObject().put("accountId", accountId).toString())) {
            is CoreResult.Ok -> try {
                val o = JSONObject(res.value)
                val slots = ArrayList<DeviceSlot>()
                val arr = o.optJSONArray("slots") ?: JSONArray()
                for (i in 0 until arr.length()) {
                    val s = arr.getJSONObject(i)
                    slots.add(
                        DeviceSlot(
                            guid = s.optString("guid"),
                            deviceName = s.optString("deviceName"),
                            productName = s.optString("productName"),
                            registerDate = s.optString("registerDate"),
                            daysRemaining = s.optString("daysRemaining"),
                            unlinkDisabled = s.optBoolean("unlinkDisabled"),
                            removable = s.optBoolean("removable"),
                            current = s.optBoolean("current"),
                        ),
                    )
                }
                CoreResult.Ok(
                    DeviceSlotList(
                        total = o.optInt("total"),
                        limit = o.optInt("limit"),
                        removable = o.optInt("removable"),
                        locked = o.optInt("locked"),
                        atLimit = o.optBoolean("atLimit"),
                        slots = slots,
                    ),
                )
            } catch (e: Exception) {
                CoreResult.Err(CoreError("decode", "Something went wrong.", e.message ?: e.javaClass.simpleName))
            }
            is CoreResult.Err -> res
        }

    suspend fun removeDeviceSlot(accountId: String, guid: String): CoreResult<Unit> =
        when (
            val res = call(
                "removeDeviceSlot",
                JSONObject().put("accountId", accountId).put("guid", guid).toString(),
            )
        ) {
            is CoreResult.Ok -> CoreResult.Ok(Unit)
            is CoreResult.Err -> res
        }

    suspend fun startLogin(username: String, password: String): CoreResult<LoginReply> = io {
        parseResult(core.startLogin(username, password)) { parseLoginReply(it) }
    }

    suspend fun submitTwoFactor(loginId: String, code: String): CoreResult<LoginReply> = io {
        parseResult(core.submitTwoFactor(loginId, code)) { parseLoginReply(it) }
    }

    fun cancelLogin(loginId: String): Boolean = core.cancelLogin(loginId)

    suspend fun signOut(accountId: String, force: Boolean): CoreResult<Unit> = io {
        parseResult(core.signOut(accountId, force)) { }
    }

    suspend fun setDefaultAccount(accountId: String): CoreResult<Unit> = io {
        parseResult(core.setDefaultAccount(accountId)) { }
    }

    suspend fun home(accountId: String): CoreResult<HomePage> = io {
        parseResult(core.home(accountId)) { o ->
            HomePage(
                title = o.optString("title"),
                subtitle = o.optString("subtitle"),
                sections = parseSections(o.optJSONArray("sections")),
            )
        }
    }

    suspend fun search(accountId: String, term: String): CoreResult<SearchPage> = io {
        parseResult(core.search(accountId, term)) { o ->
            val groups = ArrayList<SearchGroup>()
            val arr = o.optJSONArray("groups") ?: JSONArray()
            for (i in 0 until arr.length()) {
                val g = arr.getJSONObject(i)
                groups.add(
                    SearchGroup(
                        key = g.optString("key"),
                        name = g.optString("name"),
                        items = parseItems(g.optJSONArray("items")),
                    ),
                )
            }
            SearchPage(term = o.optString("term"), groups = groups)
        }
    }

    /**
     * Calls a catalogue endpoint of the Go core by name with a JSON arguments
     * object and returns its raw JSON reply. This is the doorway behind the
     * shared catalogue layer's bridge (`app.fujitone.data.CoreBridge`).
     */
    suspend fun call(method: String, argsJson: String): CoreResult<String> = io {
        val res = core.call(method, argsJson)
        val err = res.error
        val data = res.data
        if (!res.ok || err != null) {
            CoreResult.Err(CoreError(err?.code ?: "unknown", err?.message ?: "Something went wrong.", err?.detail ?: ""))
        } else {
            CoreResult.Ok(data ?: "null")
        }
    }

    suspend fun resolve(accountId: String, trackId: String, quality: String): CoreResult<StreamInfo> = io {
        parseResult(core.resolve(accountId, trackId, quality)) { parseStreamInfo(it) }
    }

    suspend fun resolvePolicy(
        accountId: String,
        trackId: String,
        quality: String,
        policyJson: String,
    ): CoreResult<StreamInfo> = io {
        parseResult(core.resolvePolicy(accountId, trackId, quality, policyJson)) { parseStreamInfo(it) }
    }

    private fun parseStreamInfo(o: JSONObject): StreamInfo = StreamInfo(
        id = o.optString("id"),
        requestedQuality = o.optString("requestedQuality"),
        quality = o.optString("quality"),
        fallbackReason = o.optString("fallbackReason"),
        type = o.optString("type"),
        codec = o.optString("codec"),
        sampleRate = o.optInt("sampleRate"),
        bitDepth = o.optInt("bitDepth"),
        bitRate = o.optInt("bitRate"),
        atmos = o.optBoolean("atmos"),
        durationMs = o.optLong("durationMs"),
        noAtmos = o.optBoolean("noAtmos"),
        policyMode = o.optString("policyMode"),
        soundCheckGainDb = o.optDouble("soundCheckGainDb", 0.0),
        loudnessLkfs = o.optDouble("loudnessLkfs", 0.0),
    )

    /** Opens a decoded PCM stream. Blocking; call off the main thread. */
    fun pcmOpenBlocking(accountId: String, trackId: String, quality: String): PcmInfo =
        parsePcmInfo(resultOrThrowBlocking(core.pcmOpen(accountId, trackId, quality)))

    /** Opens a decoded PCM stream under an explicit quality policy JSON document. */
    fun pcmOpenBlockingPolicy(
        accountId: String,
        trackId: String,
        quality: String,
        policyJson: String,
    ): PcmInfo =
        parsePcmInfo(resultOrThrowBlocking(core.pcmOpenPolicy(accountId, trackId, quality, policyJson)))

    private fun parsePcmInfo(o: JSONObject): PcmInfo = PcmInfo(
        handle = o.optLong("handle"),
        id = o.optString("id"),
        codec = o.optString("codec"),
        container = o.optString("container"),
        requestedQuality = o.optString("requestedQuality"),
        quality = o.optString("quality"),
        fallbackReason = o.optString("fallbackReason"),
        sampleRate = o.optInt("sampleRate"),
        channels = o.optInt("channels", 2),
        sourceBitDepth = o.optInt("sourceBitDepth"),
        durationMs = o.optLong("durationMs"),
        frames = o.optLong("frames"),
        sampleFormat = o.optString("sampleFormat"),
        sourceBitRate = o.optInt("sourceBitRate"),
        atmos = o.optBoolean("atmos"),
        noAtmos = o.optBoolean("noAtmos"),
        policyMode = o.optString("policyMode"),
        soundCheckGainDb = o.optDouble("soundCheckGainDb", 0.0),
        loudnessLkfs = o.optDouble("loudnessLkfs", 0.0),
        renderedAs = o.optString("renderedAs"),
        channelMask = o.optInt("channelMask", 0),
    )

    /**
     * Blocks until up to [maxFrames] frames of interleaved little-endian
     * float32 are decoded. Returns an empty array at the end of the track.
     */
    fun pcmRead(handle: Long, maxFrames: Int): ByteArray {
        return try {
            core.pcmRead(handle, maxFrames.toLong()) ?: ByteArray(0)
        } catch (e: Exception) {
            val msg = e.message ?: "Playback failed."
            val sep = msg.indexOf(": ")
            val code = if (sep in 1..24) msg.substring(0, sep) else "playback"
            val text = if (sep in 1..24) msg.substring(sep + 2) else msg
            throw CoreException(CoreError(code, readableMessage(code, text), msg))
        }
    }

    fun pcmSeekBlocking(handle: Long, positionMs: Long) {
        resultOrThrowBlocking(core.pcmSeek(handle, positionMs))
    }

    fun pcmClose(handle: Long): Boolean = core.pcmClose(handle)

    /** Sets the PCM disk cache budget in bytes and evicts entries past it. */
    fun pcmCacheConfigureBlocking(limitBytes: Long) {
        resultOrThrowBlocking(core.pcmCacheConfigure(limitBytes))
    }

    /** Empties the PCM disk cache. */
    fun pcmCacheClearBlocking() {
        resultOrThrowBlocking(core.pcmCacheClear())
    }

    /**
     * Resolves and downloads the exact stream the PCM engine would play into
     * its disk cache. Blocking; call off the main thread. Returns true when the
     * entry is cached (already or after this call).
     */
    fun pcmPrefetchBlocking(
        accountId: String,
        trackId: String,
        quality: String,
        policyJson: String,
    ): Boolean =
        resultOrThrowBlocking(core.pcmPrefetch(accountId, trackId, quality, policyJson))
            .optBoolean("cached")

    /** Stops an in-flight PCM prefetch; a completed entry stays cached. */
    fun pcmCancelPrefetch() {
        runCatching { core.pcmCancelPrefetch() }
    }

    fun close() = core.close()

    private fun readableMessage(code: String, fallback: String): String = when (code) {
        "no_account" -> "No Apple Account is signed in."
        "session_expired" -> "Your session expired. Sign in again."
        "closed" -> "The player was closed."
        "timeout" -> "The request timed out. Check your connection and try again."
        "unavailable" -> "This item is not available in your storefront."
        "no_subscription" -> "This Apple Account does not have an active Apple Music subscription."
        "quality" -> fallback.substringBefore(" (").ifBlank { "The requested quality is not available." }
        "interrupted" -> "Playback was interrupted."
        "network" -> "Check your connection and try again."
        "rate_limited" -> "Apple Music is rate limiting requests. Try again shortly."
        "playback" -> fallback.substringBefore(" (").ifBlank { "Playback failed." }
        else -> fallback.substringBefore(" (").ifBlank { "Playback failed." }
    }

    companion object {
        @Volatile
        private var instance: FujitoneCore? = null

        /**
         * Process-wide core. State lives under `noBackupFilesDir` so Apple
         * session tokens never leave the device through cloud backup.
         */
        fun get(context: Context): FujitoneCore {
            instance?.let { return it }
            synchronized(this) {
                instance?.let { return it }
                val app = context.applicationContext
                val stateDir = File(app.noBackupFilesDir, "fujitone-core").apply { mkdirs() }
                val core = Fujitone.new_(stateDir.absolutePath)
                return FujitoneCore(core).also { instance = it }
            }
        }
    }
}

private fun parseAccount(o: JSONObject): Account = Account(
    id = o.optString("id"),
    name = o.optString("name"),
    displayName = o.optString("displayName"),
    avatarUrl = o.optString("avatarUrl"),
    region = o.optString("region"),
    ready = o.optBoolean("ready"),
    isDefault = o.optBoolean("default"),
    subscriptionActive = if (o.has("subscriptionActive") && !o.isNull("subscriptionActive")) {
        o.optBoolean("subscriptionActive")
    } else {
        null
    },
    subscriptionState = o.optString("subscriptionState"),
)

private fun parseLoginReply(o: JSONObject): LoginReply {
    val acc = o.optJSONObject("account")
    return LoginReply(
        status = o.optString("status"),
        loginId = o.optString("loginId"),
        account = acc?.let { parseAccount(it) },
    )
}

private fun parseItems(arr: JSONArray?): List<ArtworkItem> {
    if (arr == null) return emptyList()
    val out = ArrayList<ArtworkItem>(arr.length())
    for (i in 0 until arr.length()) {
        val o = arr.getJSONObject(i)
        val traits = ArrayList<String>()
        o.optJSONArray("audioTraits")?.let { t -> for (j in 0 until t.length()) traits.add(t.optString(j)) }
        out.add(
            ArtworkItem(
                kind = o.optString("kind"),
                id = o.optString("id"),
                catalogId = o.optString("catalogId"),
                title = o.optString("title"),
                subtitle = o.optString("subtitle"),
                artist = o.optString("artist"),
                album = o.optString("album"),
                artwork = o.optString("artwork"),
                color = o.optString("color"),
                durationMs = o.optLong("durationMs"),
                audioTraits = traits,
                targetKind = o.optString("targetKind"),
                targetId = o.optString("targetId"),
            ),
        )
    }
    return out
}

private fun parseSections(arr: JSONArray?): List<HomeSection> {
    if (arr == null) return emptyList()
    val out = ArrayList<HomeSection>(arr.length())
    for (i in 0 until arr.length()) {
        val o = arr.getJSONObject(i)
        out.add(
            HomeSection(
                kind = o.optString("kind"),
                title = o.optString("title"),
                subtitle = o.optString("subtitle"),
                kicker = o.optString("kicker"),
                items = parseItems(o.optJSONArray("items")),
            ),
        )
    }
    return out
}
