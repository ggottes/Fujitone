package app.fujitone

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager

/**
 * The home-screen icon. The launcher entries are `<activity-alias>`es in the
 * manifest carrying the launcher intent filter; the app now ships the single
 * Fujitone icon, so [Default] is the only choice.
 *
 * Earlier builds offered alternate icons, each on its own alias. Those aliases
 * stay in the manifest so an install that had one enabled keeps its launcher
 * entry across the update (all of them now draw the same icon); [migrate] and
 * [apply] move it back to [Default].
 */
enum class AppIcon(val alias: String, val iconRes: Int, val labelRes: Int) {
    Default("LauncherDefault", R.mipmap.ic_launcher, R.string.app_name);

    private fun component(context: Context) =
        ComponentName(context.packageName, "app.fujitone.$alias")

    companion object {
        /** Every launcher alias the picker has ever shipped, Default first. */
        private val allAliases = listOf(
            "LauncherDefault",
            "LauncherMonochrome",
            "LauncherGlassLight",
            "LauncherGlassDark",
            "LauncherGlassClear",
            "LauncherGlassClearDark",
            "LauncherSamsungGlass",
            "LauncherSamsungGlassDark",
            "LauncherSamsungGlassClear",
            "LauncherSamsungGlassClearDark",
            "LauncherPixelGlass",
            "LauncherPixelGlassDark",
            "LauncherPixelGlassClear",
            "LauncherPixelGlassClearDark",
            "LauncherNeonSilver",
            "LauncherNeonCyan",
            "LauncherNeonViolet",
            "LauncherSamsungNeonSilver",
            "LauncherSamsungNeonCyan",
            "LauncherSamsungNeonViolet",
            "LauncherPixelNeonSilver",
            "LauncherPixelNeonCyan",
            "LauncherPixelNeonViolet",
        )

        private fun isEnabled(context: Context, alias: String): Boolean =
            context.packageManager.getComponentEnabledSetting(
                ComponentName(context.packageName, "app.fujitone.$alias"),
            ) == PackageManager.COMPONENT_ENABLED_STATE_ENABLED

        fun current(context: Context): AppIcon = Default

        /** Moves a launcher entry left on an old alternate alias back to [Default]. */
        fun migrate(context: Context) {
            if (allAliases.drop(1).any { isEnabled(context, it) }) apply(context, Default)
        }

        /** Enables [icon] before disabling the rest so there is never a moment with no launcher entry. */
        fun apply(context: Context, icon: AppIcon) {
            val pm = context.packageManager
            pm.setComponentEnabledSetting(
                icon.component(context),
                PackageManager.COMPONENT_ENABLED_STATE_ENABLED,
                PackageManager.DONT_KILL_APP,
            )
            allAliases.filter { it != icon.alias }.forEach {
                pm.setComponentEnabledSetting(
                    ComponentName(context.packageName, "app.fujitone.$it"),
                    PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                    PackageManager.DONT_KILL_APP,
                )
            }
        }
    }
}
