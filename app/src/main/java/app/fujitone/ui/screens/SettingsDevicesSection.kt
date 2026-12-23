package app.fujitone.ui.screens

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import app.fujitone.R
import app.fujitone.ui.icons.SfIcons
import app.fujitone.wear.WatchInstaller

/**
 * 9. Devices and connections: Wear OS, TV, the desktop app, and the Google
 * Drive devices that hold this phone's backup.
 */
@Composable
internal fun SettingsDevicesSection(
    search: SettingsSearch,
    onWearOs: () -> Unit,
    onConnect: () -> Unit,
    onDriveDevices: () -> Unit,
) {
    val context = LocalContext.current
    val watchAvailable = remember { WatchInstaller.available(context) }

    SearchableSettingsGroup(search, header = stringResource(R.string.settings_category_devices)) {
        row(
            stringResource(R.string.wear_os_section),
            "watch", "wear os", "galaxy watch", "pixel watch", "install",
        ) {
            if (watchAvailable) {
                WearOsSettingsRow(onClick = onWearOs)
            } else {
                SettingsRow(
                    icon = SfIcons.Watch,
                    title = stringResource(R.string.wear_os_section),
                    subtitle = stringResource(R.string.wear_os_unavailable),
                    enabled = false,
                    trailing = {},
                )
            }
        }
        val tvTitle = stringResource(R.string.tv_app)
        row(tvTitle, "tv", "television", "cast", "big screen") {
            SettingsRow(
                icon = SfIcons.Video,
                title = tvTitle,
                subtitle = stringResource(R.string.tv_app_unavailable),
                enabled = false,
                trailing = {},
            )
        }
        row(
            stringResource(R.string.connect_to_pc),
            "pc", "desktop", "computer", "laptop", "devices", "connect", "transfer",
        ) {
            ConnectSettingsRow(onClick = onConnect)
        }
        val driveDevicesTitle = stringResource(R.string.drive_devices_title)
        row(driveDevicesTitle, "backup", "drive", "google", "devices", "restore", "cloud") {
            SettingsRow(
                icon = SfIcons.Cloud,
                title = driveDevicesTitle,
                subtitle = stringResource(R.string.drive_devices_header),
                onClick = onDriveDevices,
            )
        }
    }
}
