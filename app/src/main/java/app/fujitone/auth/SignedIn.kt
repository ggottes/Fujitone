package app.fujitone.auth

import android.content.Context
import app.fujitone.core.FujitoneCore
import kotlinx.coroutines.flow.MutableStateFlow

/**
 * Whether an Apple Music account is signed in, as one flow for the whole process.
 *
 * The Go core's session state is the only source of truth: [refresh] asks it and
 * publishes the answer here, the sign-in gate reads it to choose between the
 * sign-in screen and the app, and the surfaces that branch on it (likes,
 * scrobble identity, Listen Together) follow the same flow.
 */
object SignedIn {

    @Volatile private var state: MutableStateFlow<Boolean>? = null

    fun state(context: Context): MutableStateFlow<Boolean> =
        state ?: synchronized(this) {
            state ?: MutableStateFlow(false).also { state = it }
        }

    /**
     * Reads the Go core's session state and publishes it. Blocking — it loads
     * the native core and the account store from disk — so call it off the main
     * thread. A core that cannot start reports signed out rather than throwing.
     */
    fun refresh(context: Context): Boolean {
        val app = context.applicationContext
        val signed = runCatching { FujitoneCore.get(app).signedIn() }.getOrDefault(false)
        state(app).value = signed
        return signed
    }
}
