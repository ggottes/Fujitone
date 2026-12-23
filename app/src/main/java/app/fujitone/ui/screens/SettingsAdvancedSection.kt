package app.fujitone.ui.screens

import android.widget.Toast
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.fujitone.R
import app.fujitone.data.AppUpdateChecker
import app.fujitone.data.NerdStats
import app.fujitone.data.TrackLog
import app.fujitone.data.settings.AppSettings
import app.fujitone.ui.components.AudioPipelineDialog
import app.fujitone.ui.components.IosSwitch
import app.fujitone.ui.icons.SfIcons
import dev.chrisbanes.haze.HazeState
import kotlinx.coroutines.launch
import java.util.Locale

/** A compact, technical description of the last stream the player reported. */
private fun NerdStats.Snapshot.formatSummary(): String = listOfNotNull(
    mimeType?.let { it.substringAfter('/', it) },
    bitDepth?.let { "${it}-bit" },
    sampleRateHz?.let {
        if (it % 1000 == 0) "${it / 1000} kHz" else "%.1f kHz".format(Locale.ROOT, it / 1000.0)
    },
    channels?.let { "${it}ch" },
    bitrateKbps?.let { "$it kbps" },
).joinToString(" · ")

/** The one-word answer to "what did the last resolve give us". */
@Composable
private fun NerdStats.Snapshot?.resolutionLabel(): String = when {
    this == null -> stringResource(R.string.last_resolution_none)
    isDolbyAtmos -> stringResource(R.string.last_resolution_atmos)
    downgraded -> stringResource(R.string.last_resolution_fallback)
    else -> stringResource(R.string.last_resolution_no_atmos)
}

/**
 * 10. Advanced and diagnostics: the live signal path, the last resolution,
 * the redacted diagnostics log, the stats-for-nerds overlay, experimental
 * switches, and the build's version, licence and update check.
 */
@Composable
internal fun SettingsAdvancedSection(
    search: SettingsSearch,
    onShowUpdate: () -> Unit,
) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val scope = rememberCoroutineScope()
    val nerdStats by AppSettings.showNerdStats.collectAsStateWithLifecycle()
    val experimentalFeatures by AppSettings.experimentalFeatures.collectAsStateWithLifecycle()
    val playingFormat by NerdStats.current.collectAsStateWithLifecycle()
    var showPipeline by remember { mutableStateOf(false) }
    var checkingForUpdates by remember { mutableStateOf(false) }
    var updateStatus by remember { mutableStateOf<String?>(null) }
    val hazeState = remember { HazeState() }
    val version = remember(context) {
        runCatching {
            context.packageManager.getPackageInfo(context.packageName, 0).versionName
        }.getOrNull() ?: "1.0"
    }
    val lastResolutionSubtitle = playingFormat?.formatSummary()
        ?: stringResource(R.string.last_resolution_none)

    SearchableSettingsGroup(search, header = stringResource(R.string.settings_category_advanced)) {
        val pipelineTitle = stringResource(R.string.audio_pipeline)
        row(
            pipelineTitle, "signal path", "signal", "path", "pipeline", "decoder", "output",
            "dsp", "resampler",
        ) {
            SettingsRow(
                icon = SfIcons.Waves,
                title = pipelineTitle,
                subtitle = stringResource(R.string.audio_pipeline_subtitle),
                onClick = { showPipeline = true },
            )
        }
        val lastResolutionTitle = stringResource(R.string.last_resolution)
        row(
            lastResolutionTitle, "atmos", "no atmos", "fallback", "downgrade", "quality",
            "stream", "resolved",
        ) {
            SettingsRow(
                icon = SfIcons.BarChart,
                title = lastResolutionTitle,
                subtitle = lastResolutionSubtitle,
                trailing = {
                    Text(
                        text = playingFormat.resolutionLabel(),
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                },
            )
        }
        val nerdTitle = stringResource(R.string.show_nerd_stats)
        row(nerdTitle, "debug", "bitrate", "codec", "stats", "overlay") {
            SettingsRow(
                icon = SfIcons.ShowChart,
                title = nerdTitle,
                subtitle = stringResource(R.string.show_nerd_stats_subtitle),
                trailing = {
                    IosSwitch(
                        checked = nerdStats,
                        onCheckedChange = AppSettings::setShowNerdStats,
                    )
                },
                onClick = { AppSettings.setShowNerdStats(!nerdStats) },
            )
        }
        val diagnosticsTitle = stringResource(R.string.share_diagnostics)
        row(diagnosticsTitle, "log", "logs", "copy", "share", "diagnostics", "export", "debug") {
            SettingsRow(
                icon = SfIcons.ContentCopy,
                title = diagnosticsTitle,
                subtitle = stringResource(R.string.share_diagnostics_subtitle),
                onClick = {
                    val text = TrackLog.fullLog(NerdStats.current.value)
                    clipboard.setText(AnnotatedString(text))
                    Toast.makeText(
                        context,
                        context.resources.getQuantityString(
                            R.plurals.log_copied_line_count,
                            text.lineSequence().count(),
                            text.lineSequence().count(),
                        ),
                        Toast.LENGTH_SHORT,
                    ).show()
                },
            )
        }
        val experimentalTitle = stringResource(R.string.experimental_features)
        row(experimentalTitle, "experimental", "beta", "labs", "developer", "testing") {
            SettingsRow(
                icon = SfIcons.Bug,
                title = experimentalTitle,
                subtitle = stringResource(R.string.experimental_features_subtitle),
                trailing = {
                    IosSwitch(
                        checked = experimentalFeatures,
                        onCheckedChange = AppSettings::setExperimentalFeatures,
                    )
                },
                onClick = { AppSettings.setExperimentalFeatures(!experimentalFeatures) },
            )
        }
        val versionTitle = stringResource(R.string.app_version)
        row(versionTitle, "version", "build", "about") {
            SettingsRow(
                icon = SfIcons.Info,
                title = versionTitle,
                subtitle = stringResource(R.string.license_subtitle),
                trailing = {
                    Text(
                        text = version,
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                },
            )
        }
        val licenseTitle = stringResource(R.string.license)
        row(licenseTitle, "licence", "agpl", "open source", "gpl", "github") {
            SettingsRow(
                icon = SfIcons.Info,
                title = licenseTitle,
                value = "AGPL-3.0",
                onClick = {
                    runCatching {
                        context.startActivity(
                            android.content.Intent(
                                android.content.Intent.ACTION_VIEW,
                                android.net.Uri.parse("https://www.gnu.org/licenses/agpl-3.0.html"),
                            ),
                        )
                    }
                },
            )
        }
        val updatesTitle = stringResource(R.string.check_for_updates)
        row(updatesTitle, "update", "updates", "upgrade", "github", "release", "version") {
            SettingsRow(
                icon = SfIcons.CloudUpload,
                title = updatesTitle,
                subtitle = if (checkingForUpdates) {
                    stringResource(R.string.checking_for_updates)
                } else {
                    updateStatus ?: stringResource(R.string.check_for_updates_subtitle)
                },
                enabled = !checkingForUpdates,
                onClick = {
                    checkingForUpdates = true
                    updateStatus = null
                    scope.launch {
                        AppUpdateChecker.check()
                        checkingForUpdates = false
                        if (AppUpdateChecker.available.value != null) {
                            onShowUpdate()
                        } else {
                            updateStatus = context.getString(R.string.up_to_date)
                        }
                    }
                },
            )
        }
    }

    if (showPipeline) {
        Dialog(
            onDismissRequest = { showPipeline = false },
            properties = DialogProperties(usePlatformDefaultWidth = false),
        ) {
            AudioPipelineDialog(
                hazeState = hazeState,
                onDismiss = { showPipeline = false },
            )
        }
    }
}
