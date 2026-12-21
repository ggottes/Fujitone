package app.fujitone.auth

import android.content.Context
import android.content.SharedPreferences

/**
 * Encrypted-at-rest storage for credentials that settings own.
 *
 * A credential that belongs to a setting — the Discord account's bearer token,
 * a scrobbler session key, a lyrics API key — lives here rather than in the
 * plain settings file, which goes into Android's Auto Backup; this store never
 * does. The Apple Music session itself is kept by the Go core in its own
 * no-backup storage. Prefixed so a settings key can never collide with one of
 * this store's own.
 *
 * A restored file whose keyset this device can't unwrap is recreated, and a
 * Keystore that can't be used at all degrades to plain prefs rather than
 * crashing on launch; see [EncryptedPrefs]. Kept out of backups for that
 * reason, in backup_rules.xml and data_extraction_rules.xml.
 */
class AuthStore(context: Context) {

    private val prefs: SharedPreferences =
        EncryptedPrefs.open(context, "fujitone_auth", "fujitone_auth_plain")

    /** The Discord account's bearer token. See DiscordRPC for why a user token. */
    var discordToken: String?
        get() = prefs.getString(KEY_DISCORD_TOKEN, null)
        set(value) = prefs.edit().putString(KEY_DISCORD_TOKEN, value).apply()

    /** Encrypted WebDAV password kept for the settings store. */
    var webdavPassword: String?
        get() = prefs.getString(KEY_WEBDAV_PASSWORD, null)
        set(value) = prefs.edit().putString(KEY_WEBDAV_PASSWORD, value).apply()

    /** Encrypted SMB password kept for the settings store. */
    var smbPassword: String?
        get() = prefs.getString(KEY_SMB_PASSWORD, null)
        set(value) = prefs.edit().putString(KEY_SMB_PASSWORD, value).apply()

    fun settingSecret(key: String): String? = prefs.getString(SETTING_PREFIX + key, null)

    fun setSettingSecret(key: String, value: String?) {
        prefs.edit().apply {
            if (value.isNullOrEmpty()) remove(SETTING_PREFIX + key) else putString(SETTING_PREFIX + key, value)
        }.apply()
    }

    fun hasSettingSecret(key: String): Boolean = prefs.contains(SETTING_PREFIX + key)

    /**
     * The Apple Music session is held by the Go core, not here; the credentials
     * this store owns belong to settings (scrobblers, Discord) and survive a
     * sign-out, as they always have.
     */
    @Suppress("UNUSED_PARAMETER")
    fun signOut() = Unit

    private companion object {
        private const val KEY_DISCORD_TOKEN = "discord_token"
        private const val KEY_WEBDAV_PASSWORD = "webdav_password"
        private const val KEY_SMB_PASSWORD = "smb_password"
        private const val SETTING_PREFIX = "setting."
    }
}
