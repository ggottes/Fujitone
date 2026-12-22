package app.fujitone.data

/**
 * A typed failure that came back from the Go core. [code] is one of the
 * `core/fujitone` error codes (`no_account`, `session_expired`, `unavailable`…)
 * and [message] is the user-facing text the core already wrote.
 */
class CoreBridgeException(
    val code: String,
    message: String,
    val detail: String = "",
) : Exception(message)

/**
 * The shared catalogue layer's doorway to the Go core.
 *
 * `:shared` cannot see `FujitoneCore` (that lives in `:app`), so the app
 * installs an adapter over it into [CoreBridgeRegistry] at startup. The
 * Android adapter forwards to `FujitoneCore.call`, which runs the Go method on
 * [kotlinx.coroutines.Dispatchers.IO]. JVM tests run without an installed
 * bridge and read the catalogue as unavailable.
 */
interface CoreBridge {
    /** Whether the Go core holds a signed-in Apple Account. */
    fun signedIn(): Boolean

    /** Calls catalogue method [method] with a JSON arguments object; returns its JSON reply. */
    suspend fun call(method: String, argsJson: String): String
}

/** Process-wide holder for the installed [CoreBridge]. */
object CoreBridgeRegistry {
    @Volatile
    var bridge: CoreBridge? = null
        private set

    fun install(bridge: CoreBridge?) {
        this.bridge = bridge
    }
}
