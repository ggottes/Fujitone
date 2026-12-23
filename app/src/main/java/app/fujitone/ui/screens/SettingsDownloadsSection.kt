package app.fujitone.ui.screens

import android.widget.Toast
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.core.net.toUri
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.fujitone.R
import app.fujitone.data.settings.AppSettings
import app.fujitone.data.settings.AtmosMode
import app.fujitone.download.DownloadStore
import app.fujitone.download.Downloads
import app.fujitone.playback.AudioCache
import app.fujitone.ui.components.IosSwitch
import app.fujitone.ui.icons.SfIcons
import kotlinx.coroutines.launch
import java.util.Locale
import kotlin.math.roundToInt

private fun formatDownloadBytes(bytes: Long): String {
    if (bytes < 1024L) return "$bytes B"
    val mb = bytes / (1024.0 * 1024.0)
    if (mb < 1024.0) return "%.1f MB".format(Locale.ROOT, mb)
    return "%.2f GB".format(Locale.ROOT, mb / 1024.0)
}

/**
 * 3. Downloads and offline: the quality ladder including Hi-Res Lossless, the
 * download Atmos rendering, sync/download rules, storage breakdown with
 * upgrade and clearing, prefetch, and the offline status.
 */
@Composable
internal fun SettingsDownloadsSection(
    search: SettingsSearch,
    onOpenChoice: (SettingsChoiceKind) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val downloadQuality by AppSettings.downloadQuality.collectAsStateWithLifecycle()
    val downloadAtmosMode by AppSettings.downloadAtmosMode.collectAsStateWithLifecycle()
    val metered by AppSettings.meteredConnection.collectAsStateWithLifecycle()
    val wifiOnlyDownloads by AppSettings.wifiOnlyDownloads.collectAsStateWithLifecycle()
    val exportDownloads by AppSettings.exportDownloads.collectAsStateWithLifecycle()
    val syncDownloadedPlaylists by AppSettings.syncDownloadedPlaylists.collectAsStateWithLifecycle()
    val downloadLikedSongs by AppSettings.downloadLikedSongs.collectAsStateWithLifecycle()
    val prefetchEnabled by AppSettings.prefetchEnabled.collectAsStateWithLifecycle()
    val savedMetadata by Downloads.savedMetadata.collectAsStateWithLifecycle()
    val cacheLimitBytes by AppSettings.audioCacheLimitBytes.collectAsStateWithLifecycle()
    val showCacheFolder by AppSettings.showCacheFolder.collectAsStateWithLifecycle()

    var confirmClearSongCache by remember { mutableStateOf(false) }
    var confirmUpgrade by remember { mutableStateOf(false) }

    val cacheUnlimited = cacheLimitBytes == AppSettings.UNLIMITED_CACHE_LIMIT_BYTES
    val cacheLimitMb = if (cacheUnlimited) CACHE_UNLIMITED_STOP_MB else (cacheLimitBytes / (1024 * 1024)).toInt()
    val unlimitedLabel = stringResource(R.string.song_cache_unlimited)
    val cacheLimitLabel = if (cacheUnlimited) unlimitedLabel else formatCacheSize(cacheLimitMb)

    val storageEntries = remember(savedMetadata) {
        val byType = linkedMapOf<String, Long>()
        var total = 0L
        savedMetadata.values.distinctBy { it.uri }.forEach { entry ->
            val uri = runCatching { entry.uri.toUri() }.getOrNull() ?: return@forEach
            val size = DownloadStore.sizeOf(context, uri)
            val label = entry.downloadFormat?.takeIf { it.isNotBlank() } ?: "Standard"
            byType[label] = (byType[label] ?: 0L) + size
            total += size
        }
        total to byType
    }
    val totalDownloadBytes = storageEntries.first
    val breakdown = storageEntries.second.entries.joinToString(" · ") { (label, size) ->
        "$label ${formatDownloadBytes(size)}"
    }
    val freeBytes = remember { DownloadStore.availableBytes(context) }
    val storageSummary = stringResource(
        R.string.download_storage_summary,
        formatDownloadBytes(totalDownloadBytes),
        formatDownloadBytes(freeBytes),
    )
    val offline = remember { AudioCache.isOffline() }
    val offlineLabel = stringResource(
        if (offline) R.string.offline_status_offline else R.string.offline_status_online,
    )

    SearchableSettingsGroup(search, header = stringResource(R.string.downloads)) {
        val downloadQualityTitle = stringResource(R.string.download_quality)
        row(downloadQualityTitle, "offline", "lossless", "hi-res", "hires", "quality") {
            SettingsRow(
                icon = SfIcons.Download,
                title = downloadQualityTitle,
                subtitle = stringResource(R.string.download_quality_subtitle, downloadQuality.perTrack),
                value = downloadQuality.localizedLabel(),
                onClick = { onOpenChoice(SettingsChoiceKind.DOWNLOAD_QUALITY) },
            )
        }
        val downloadAtmosTitle = stringResource(R.string.download_atmos)
        row(downloadAtmosTitle, "atmos", "dolby", "surround", "e-ac-3", "ec-3", "binaural", "downmix") {
            SettingsRow(
                icon = SfIcons.SurroundSound,
                title = downloadAtmosTitle,
                subtitle = stringResource(R.string.download_atmos_note),
                value = downloadAtmosMode.localizedLabel(),
                onClick = { onOpenChoice(SettingsChoiceKind.DOWNLOAD_ATMOS) },
            )
        }
        // Reads as part of Download quality above it, not as a setting
        // of its own — same treatment as Play animated cover over
        // cellular gets under Animated cover art.
        val downloadWifiOnlyTitle = stringResource(R.string.download_wifi_only)
        row(downloadWifiOnlyTitle, "wi-fi", "cellular", "offline", divided = false) {
            SettingsSubRow(
                title = downloadWifiOnlyTitle,
                checked = wifiOnlyDownloads,
                onCheckedChange = AppSettings::setWifiOnlyDownloads,
                badge = stringResource(R.string.blocking).takeIf { wifiOnlyDownloads && metered == true },
            )
        }
        val exportDownloadsTitle = stringResource(R.string.export_compatible_downloads)
        row(exportDownloadsTitle, "music folder", "export") {
            SettingsSubRow(
                title = exportDownloadsTitle,
                checked = exportDownloads,
                onCheckedChange = AppSettings::setExportDownloads,
                subtitle = stringResource(R.string.export_downloads_subtitle).takeIf { exportDownloads },
            )
        }
        val syncPlaylistsTitle = stringResource(R.string.sync_downloaded_playlists)
        row(syncPlaylistsTitle, "playlist", "new songs", "background", "automatic") {
            SettingsSubRow(
                title = syncPlaylistsTitle,
                checked = syncDownloadedPlaylists,
                onCheckedChange = AppSettings::setSyncDownloadedPlaylists,
                subtitle = stringResource(R.string.sync_downloaded_playlists_subtitle),
            )
        }
        val downloadLikedTitle = stringResource(R.string.download_liked_songs)
        row(downloadLikedTitle, "liked", "favorites", "offline", "automatic") {
            SettingsSubRow(
                title = downloadLikedTitle,
                checked = downloadLikedSongs,
                onCheckedChange = AppSettings::setDownloadLikedSongs,
                subtitle = stringResource(R.string.download_liked_songs_subtitle),
            )
        }
        val upgradeTitle = stringResource(R.string.upgrade_quality)
        row(upgradeTitle, "upgrade", "quality", "hi-res", "lossless", "re-download") {
            SettingsRow(
                icon = SfIcons.Upgrade,
                title = upgradeTitle,
                subtitle = stringResource(R.string.upgrade_quality_subtitle),
                onClick = { confirmUpgrade = true },
            )
        }
        val prefetchTitle = stringResource(R.string.prefetch_enabled)
        row(prefetchTitle, "prefetch", "preload", "warm", "cache", "offline", "upcoming") {
            SettingsRow(
                icon = SfIcons.Cached,
                title = prefetchTitle,
                subtitle = stringResource(R.string.prefetch_enabled_subtitle),
                trailing = {
                    IosSwitch(
                        checked = prefetchEnabled,
                        onCheckedChange = AppSettings::setPrefetchEnabled,
                    )
                },
                onClick = { AppSettings.setPrefetchEnabled(!prefetchEnabled) },
            )
        }
        val offlineStatusTitle = stringResource(R.string.offline_status)
        row(offlineStatusTitle, "offline", "airplane", "connection", "status") {
            SettingsRow(
                icon = SfIcons.CloudOff,
                title = offlineStatusTitle,
                subtitle = null,
                trailing = {
                    Text(
                        text = offlineLabel,
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                },
            )
        }
    }

    SearchableSettingsGroup(search, header = stringResource(R.string.storage)) {
        val storageTitle = stringResource(R.string.download_storage)
        row(storageTitle, "storage", "size", "space", "downloads", "atmos", "hi-res", "cache") {
            SettingsRow(
                icon = SfIcons.Storage,
                title = storageTitle,
                subtitleContent = {
                    Text(
                        text = storageSummary,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        text = breakdown.ifBlank { stringResource(R.string.download_storage_empty) },
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                },
            )
        }
        val showCacheFolderTitle = stringResource(R.string.show_cache_folder)
        row(showCacheFolderTitle, "cache", "cached songs", "library", "folder") {
            SettingsRow(
                icon = SfIcons.Cached,
                title = showCacheFolderTitle,
                subtitle = stringResource(R.string.show_cache_folder_subtitle),
                trailing = {
                    IosSwitch(
                        checked = showCacheFolder,
                        onCheckedChange = AppSettings::setShowCacheFolder,
                    )
                },
                onClick = { AppSettings.setShowCacheFolder(!showCacheFolder) },
            )
        }
        val songCacheLimitTitle = stringResource(R.string.song_cache_limit)
        row(songCacheLimitTitle, "cache", "space", "unlimited") {
            SliderRow(
                icon = SfIcons.Storage,
                title = songCacheLimitTitle,
                subtitle = when {
                    cacheUnlimited -> stringResource(R.string.song_cache_unlimited_subtitle)
                    cacheLimitMb > CACHE_WARNING_MB ->
                        stringResource(R.string.song_cache_large_subtitle, cacheLimitLabel)
                    else -> stringResource(R.string.song_cache_limit_subtitle)
                },
                value = cacheLimitLabel,
                sliderValue = cacheLimitMb.toFloat(),
                onSliderValue = {
                    AppSettings.setAudioCacheLimitBytes(it.roundToInt().toLong() * 1024 * 1024)
                },
                valueRange = (AppSettings.DEFAULT_CACHE_LIMIT_BYTES / (1024 * 1024)).toFloat()..
                    CACHE_UNLIMITED_STOP_MB.toFloat(),
                steps = 19,
            )
        }
        val clearSongCacheTitle = stringResource(R.string.clear_song_cache)
        row(clearSongCacheTitle, "cache", "free space", "clear") {
            SettingsRow(
                icon = SfIcons.DeleteSweep,
                title = clearSongCacheTitle,
                subtitle = stringResource(R.string.clear_song_cache_subtitle),
                onClick = { confirmClearSongCache = true },
            )
        }
    }

    // Everything in the Cached songs folder goes with it, so say so first.
    if (confirmClearSongCache) {
        AlertDialog(
            onDismissRequest = { confirmClearSongCache = false },
            title = { Text(stringResource(R.string.clear_song_cache_title)) },
            text = { Text(stringResource(R.string.clear_song_cache_warning)) },
            confirmButton = {
                TextButton(onClick = {
                    confirmClearSongCache = false
                    AudioCache.clear {
                        Toast.makeText(context, context.getString(R.string.song_cache_cleared), Toast.LENGTH_SHORT).show()
                    }
                }) {
                    Text(stringResource(R.string.clear))
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmClearSongCache = false }) {
                    Text(stringResource(R.string.cancel))
                }
            },
        )
    }

    if (confirmUpgrade) {
        AlertDialog(
            onDismissRequest = { confirmUpgrade = false },
            title = { Text(stringResource(R.string.upgrade_downloads_title)) },
            text = { Text(stringResource(R.string.upgrade_downloads_warning)) },
            confirmButton = {
                TextButton(onClick = {
                    confirmUpgrade = false
                    scope.launch {
                        val count = Downloads.upgradeAll(context.applicationContext)
                        Toast.makeText(
                            context,
                            context.getString(R.string.upgrade_downloads_queued, count),
                            Toast.LENGTH_SHORT,
                        ).show()
                    }
                }) {
                    Text(stringResource(R.string.upgrade_quality))
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmUpgrade = false }) {
                    Text(stringResource(R.string.cancel))
                }
            },
        )
    }
}
