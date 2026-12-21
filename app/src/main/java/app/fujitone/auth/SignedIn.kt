package app.fujitone.auth

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow

/**
 * Whether an Apple Music account is signed in, as one flow for the whole process.
 *
 * The single-gate sign-in (Faz 2) wires this to the Go core's session state.
 * Until then it reports signed out, so surfaces that branch on it take the
 * local-only path.
 */
object SignedIn {

    @Volatile private var state: MutableStateFlow<Boolean>? = null

    fun state(context: Context): MutableStateFlow<Boolean> =
        state ?: synchronized(this) {
            state ?: MutableStateFlow(false).also { state = it }
        }
}
