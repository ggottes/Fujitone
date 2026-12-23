package app.fujitone.ui.screens

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.fujitone.R
import app.fujitone.data.listentogether.ListenTogether
import app.fujitone.data.settings.AppSettings
import app.fujitone.ui.components.IosSwitch
import app.fujitone.ui.icons.SfIcons

/**
 * 7. Network: proxy and the direct source streaming preference, cleaned of
 * the old module wording.
 */
@Composable
internal fun SettingsNetworkSection(
    search: SettingsSearch,
    onEditProxy: () -> Unit,
) {
    val proxyEnabled by AppSettings.proxyEnabled.collectAsStateWithLifecycle()
    val proxyProtocol by AppSettings.proxyProtocol.collectAsStateWithLifecycle()
    val proxyHost by AppSettings.proxyHost.collectAsStateWithLifecycle()
    val proxyPort by AppSettings.proxyPort.collectAsStateWithLifecycle()
    val directSourceStream by AppSettings.directSourceStream.collectAsStateWithLifecycle()
    val party by ListenTogether.state.collectAsStateWithLifecycle()

    SearchableSettingsGroup(search, header = stringResource(R.string.network)) {
        val proxyTitle = stringResource(R.string.proxy)
        row(proxyTitle, "proxy", "http", "https", "socks5", "network", "connection") {
            SettingsRow(
                icon = SfIcons.Dns,
                title = proxyTitle,
                subtitle = when {
                    !proxyEnabled -> stringResource(R.string.proxy_off)
                    proxyHost.isBlank() || proxyPort == 0 -> stringResource(R.string.proxy_not_configured)
                    else -> {
                        val host = if (proxyHost.contains(':')) "[$proxyHost]" else proxyHost
                        "${proxyProtocol.name} · $host:$proxyPort"
                    }
                },
                value = stringResource(if (proxyEnabled) R.string.proxy_on else R.string.off),
                onClick = onEditProxy,
            )
        }
        val directTitle = stringResource(R.string.direct_source_stream)
        row(directTitle, "addon", "direct", "prefetch", "read-ahead", "stream", "source") {
            SettingsRow(
                icon = SfIcons.Download,
                title = directTitle,
                subtitle = if (party.inParty) {
                    stringResource(R.string.direct_source_stream_in_party)
                } else {
                    stringResource(R.string.direct_source_stream_subtitle)
                },
                enabled = !party.inParty,
                trailing = {
                    IosSwitch(
                        checked = directSourceStream && !party.inParty,
                        onCheckedChange = AppSettings::setDirectSourceStream,
                        enabled = !party.inParty,
                    )
                },
                onClick = if (party.inParty) null else {
                    { AppSettings.setDirectSourceStream(!directSourceStream) }
                },
            )
        }
    }
}
