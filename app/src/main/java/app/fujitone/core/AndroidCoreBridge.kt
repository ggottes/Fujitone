package app.fujitone.core

import android.content.Context
import app.fujitone.data.CoreBridge
import app.fujitone.data.CoreBridgeException

/**
 * Connects the shared catalogue layer (`AppleRepository`) to the Go core.
 * Installed once from `FujitoneApplication.onCreate`; the core itself opens
 * lazily on the first call.
 */
class AndroidCoreBridge(context: Context) : CoreBridge {
    private val app = context.applicationContext

    override fun signedIn(): Boolean = runCatching { FujitoneCore.get(app).signedIn() }.getOrDefault(false)

    override suspend fun call(method: String, argsJson: String): String =
        when (val res = FujitoneCore.get(app).call(method, argsJson)) {
            is CoreResult.Ok -> res.value
            is CoreResult.Err -> throw CoreBridgeException(res.error.code, res.error.message, res.error.detail)
        }
}
