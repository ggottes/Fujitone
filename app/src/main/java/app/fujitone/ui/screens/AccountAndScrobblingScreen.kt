package app.fujitone.ui.screens

import android.widget.Toast
import app.fujitone.ui.icons.SfIcons
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.TextButton
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.rounded.Cloud
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.SwitchAccount
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.MaterialTheme
import app.fujitone.ui.components.AccountAvatar
import app.fujitone.ui.components.IosSwitch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.fujitone.R
import app.fujitone.core.Account as CoreAccount
import app.fujitone.core.CoreResult
import app.fujitone.core.DeviceSlot
import app.fujitone.core.DeviceSlotList
import app.fujitone.core.FujitoneCore
import app.fujitone.data.model.Account
import app.fujitone.data.scrobbling.ResonanceManager
import app.fujitone.data.settings.AppSettings
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

@Composable
fun AccountAndScrobblingScreen(
    signedIn: Boolean,
    account: Account?,
    accounts: List<CoreAccount>,
    accountMessage: String?,
    onClearAccountMessage: () -> Unit,
    onSignIn: () -> Unit,
    onRemoveAccount: (String) -> Unit,
    onSwitchAccount: (String) -> Unit,
    onAddAccount: () -> Unit,
    onOpenListenBrainzLogin: () -> Unit,
    onOpenLastfmLogin: () -> Unit,
    onOpenResonanceLogin: () -> Unit,
    onOpenDiscord: () -> Unit,
    contentPadding: PaddingValues,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    var pendingRemoval by remember { mutableStateOf<CoreAccount?>(null) }
    val defaultAccount = accounts.firstOrNull { it.isDefault } ?: accounts.firstOrNull()
    LaunchedEffect(accountMessage) {
        if (!accountMessage.isNullOrBlank()) {
            Toast.makeText(context, accountMessage, Toast.LENGTH_SHORT).show()
            onClearAccountMessage()
        }
    }
    val lastfmEnabled by AppSettings.lastfmEnabled.collectAsStateWithLifecycle()
    val lastfmUsername by AppSettings.lastfmUsername.collectAsStateWithLifecycle()
    val lastfmSessionKey by AppSettings.lastfmSessionKey.collectAsStateWithLifecycle()
    val lastfmScrobbleEnabled by AppSettings.lastfmScrobbleEnabled.collectAsStateWithLifecycle()
    val lastfmNowPlayingEnabled by AppSettings.lastfmNowPlaying.collectAsStateWithLifecycle()
    val lastfmPrimaryArtistOnly by AppSettings.lastfmPrimaryArtistOnly.collectAsStateWithLifecycle()
    val scrobbleMinDuration by AppSettings.scrobbleMinDuration.collectAsStateWithLifecycle()
    val scrobbleDelayPercent by AppSettings.scrobbleDelayPercent.collectAsStateWithLifecycle()
    val scrobbleDelaySeconds by AppSettings.scrobbleDelaySeconds.collectAsStateWithLifecycle()
    val listenBrainzEnabled by AppSettings.listenBrainzEnabled.collectAsStateWithLifecycle()
    val listenBrainzToken by AppSettings.listenBrainzToken.collectAsStateWithLifecycle()
    val listenBrainzPrimaryArtistOnly by AppSettings.listenBrainzPrimaryArtistOnly.collectAsStateWithLifecycle()
    val resonanceEnabled by AppSettings.resonanceEnabled.collectAsStateWithLifecycle()
    val resonanceServer by AppSettings.resonanceServer.collectAsStateWithLifecycle()
    val resonanceUsername by AppSettings.resonanceUsername.collectAsStateWithLifecycle()
    val resonanceApiKey by AppSettings.resonanceApiKey.collectAsStateWithLifecycle()
    val resonancePrimaryArtistOnly by AppSettings.resonancePrimaryArtistOnly.collectAsStateWithLifecycle()
    val resonanceThresholdPercent by AppSettings.resonanceThresholdPercent.collectAsStateWithLifecycle()
    val resonanceConfigured = ResonanceManager.isConfigured(resonanceServer, resonanceUsername, resonanceApiKey)
    val discordToken by AppSettings.discordToken.collectAsStateWithLifecycle()
    val discordUsername by AppSettings.discordUsername.collectAsStateWithLifecycle()
    val discordRpcEnabled by AppSettings.discordRpcEnabled.collectAsStateWithLifecycle()

    Column(
        modifier = modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(contentPadding),
    ) {
        SettingsPageTitle(stringResource(R.string.account_integrations))

        // One card: the signed-in Apple Account, the storefront it listens
        // in, its subscription, and the way out.
        SettingsGroup(topSpacing = 0.dp) {
            AccountCard(
                signedIn = signedIn,
                account = account,
                onSignIn = onSignIn,
                onClick = null,
                grouped = true,
            )
            if (signedIn) {
                account?.storefront?.let { region ->
                    FullWidthDivider()
                    SettingsRow(
                        icon = SfIcons.Language,
                        title = stringResource(R.string.storefront),
                        subtitle = region,
                    )
                }
                FullWidthDivider()
                SettingsRow(
                    icon = SfIcons.StarFill,
                    title = stringResource(R.string.account_subscription),
                    subtitle = when (account?.subscriptionActive) {
                        true -> stringResource(R.string.subscription_active)
                        false -> stringResource(R.string.subscription_inactive)
                        null -> stringResource(R.string.subscription_unknown)
                    },
                )
                if (defaultAccount != null) {
                    FullWidthDivider()
                    DestructiveRow(
                        label = stringResource(R.string.sign_out),
                        onClick = { pendingRemoval = defaultAccount },
                    )
                }
            }
        }

        if (signedIn) {
            SettingsGroup(
                header = stringResource(R.string.accounts),
                footer = stringResource(R.string.accounts_footer),
            ) {
                accounts.forEachIndexed { index, acc ->
                    if (index > 0) RowDivider()
                    val region = acc.region.trim().uppercase()
                    val status = when (acc.subscriptionActive) {
                        true -> stringResource(R.string.subscription_active_short)
                        false -> stringResource(R.string.subscription_inactive_short)
                        null -> ""
                    }
                    SettingsRow(
                        iconContent = {
                            AccountAvatar(
                                name = acc.label,
                                avatarUrl = acc.avatarUrl,
                                size = 40.dp,
                            )
                        },
                        title = acc.label.ifBlank { acc.name },
                        subtitle = listOf(region, status)
                            .filter { it.isNotBlank() }
                            .joinToString(" · ")
                            .ifBlank { null },
                        trailing = {
                            if (acc.isDefault) {
                                Icon(
                                    SfIcons.Check,
                                    contentDescription = stringResource(R.string.current_account),
                                    tint = MaterialTheme.colorScheme.primary,
                                )
                            } else {
                                IconButton(onClick = { pendingRemoval = acc }) {
                                    Icon(
                                        SfIcons.Trash,
                                        contentDescription = stringResource(R.string.remove),
                                        tint = MaterialTheme.colorScheme.error,
                                    )
                                }
                            }
                        },
                        onClick = if (acc.isDefault) null else ({ onSwitchAccount(acc.id) }),
                    )
                }
                RowDivider()
                SettingsRow(
                    icon = SfIcons.Add,
                    title = stringResource(R.string.add_account),
                    onClick = onAddAccount,
                    trailing = { Chevron() },
                )
            }

            defaultAccount?.let { current ->
                AccountDevicesGroup(
                    accountId = current.id,
                    accountName = current.label,
                )
            }
        }

        SettingsGroup(
            header = stringResource(R.string.rich_presence),
            footer = stringResource(R.string.rich_presence_footer),
        ) {
            SettingsRow(
                icon = ImageVector.vectorResource(R.drawable.ic_discord),
                title = "Discord",
                subtitle = when {
                    discordToken.isEmpty() -> stringResource(R.string.tap_to_connect)
                    !discordRpcEnabled -> stringResource(R.string.connected_presence_off)
                    discordUsername.isNotEmpty() -> stringResource(R.string.sharing_as, discordUsername)
                    else -> stringResource(R.string.sharing_listens)
                },
                onClick = onOpenDiscord,
            )
        }

        if (AppSettings.scrobblingAvailable) {
            SettingsGroup(
                header = stringResource(R.string.scrobbling),
                footer = stringResource(R.string.scrobbling_footer),
            ) {
                SettingsRow(
                    icon = SfIcons.Cloud,
                    title = "ListenBrainz",
                    subtitle = if (listenBrainzEnabled && listenBrainzToken.isNotBlank()) {
                        stringResource(R.string.connected)
                    } else {
                        stringResource(R.string.enter_token_to_enable)
                    },
                    trailing = {
                        IosSwitch(
                            checked = listenBrainzEnabled,
                            onCheckedChange = { checked ->
                                if (checked && listenBrainzToken.isBlank()) {
                                    onOpenListenBrainzLogin()
                                } else {
                                    AppSettings.setListenBrainzEnabled(checked)
                                }
                            },
                        )
                    },
                    onClick = onOpenListenBrainzLogin,
                )
                if (listenBrainzEnabled && listenBrainzToken.isNotBlank()) {
                    RowDivider()
                    SettingsRow(
                        icon = SfIcons.GraphicEq,
                        title = stringResource(R.string.scrobble_primary_artist_only),
                        subtitle = stringResource(R.string.scrobble_primary_artist_only_subtitle),
                        trailing = {
                            IosSwitch(
                                checked = listenBrainzPrimaryArtistOnly,
                                onCheckedChange = AppSettings::setListenBrainzPrimaryArtistOnly,
                            )
                        },
                        onClick = { AppSettings.setListenBrainzPrimaryArtistOnly(!listenBrainzPrimaryArtistOnly) },
                    )
                }
                RowDivider()
                SettingsRow(
                    icon = SfIcons.History,
                    title = "Last.fm",
                    subtitle = if (lastfmSessionKey.isNotBlank()) {
                        stringResource(R.string.signed_in_as, lastfmUsername)
                    } else {
                        stringResource(R.string.tap_to_sign_in)
                    },
                    trailing = {
                        IosSwitch(
                            checked = lastfmEnabled,
                            onCheckedChange = { checked ->
                                if (checked && lastfmSessionKey.isBlank()) {
                                    onOpenLastfmLogin()
                                } else {
                                    AppSettings.setLastfmEnabled(checked)
                                }
                            },
                        )
                    },
                    onClick = {
                        if (lastfmSessionKey.isNotBlank()) {
                            AppSettings.setLastfmSessionKey("")
                            AppSettings.setLastfmUsername("")
                            AppSettings.setLastfmEnabled(false)
                            AppSettings.setLastfmScrobbleEnabled(false)
                            AppSettings.setLastfmNowPlaying(false)
                        } else {
                            onOpenLastfmLogin()
                        }
                    },
                )
                if (lastfmEnabled && lastfmSessionKey.isNotBlank()) {
                    RowDivider()
                    SettingsRow(
                        icon = SfIcons.GraphicEq,
                        title = stringResource(R.string.scrobble_tracks),
                        subtitle = stringResource(R.string.scrobble_tracks_subtitle),
                        trailing = {
                            IosSwitch(
                                checked = lastfmScrobbleEnabled,
                                onCheckedChange = AppSettings::setLastfmScrobbleEnabled,
                            )
                        },
                        onClick = { AppSettings.setLastfmScrobbleEnabled(!lastfmScrobbleEnabled) },
                    )
                    RowDivider()
                    SettingsRow(
                        icon = SfIcons.GraphicEq,
                        title = stringResource(R.string.scrobble_primary_artist_only),
                        subtitle = stringResource(R.string.scrobble_primary_artist_only_subtitle),
                        trailing = {
                            IosSwitch(
                                checked = lastfmPrimaryArtistOnly,
                                onCheckedChange = AppSettings::setLastfmPrimaryArtistOnly,
                            )
                        },
                        onClick = { AppSettings.setLastfmPrimaryArtistOnly(!lastfmPrimaryArtistOnly) },
                    )
                    RowDivider()
                    SettingsRow(
                        icon = SfIcons.GraphicEq,
                        title = stringResource(R.string.now_playing),
                        subtitle = stringResource(R.string.lastfm_now_playing_subtitle),
                        trailing = {
                            IosSwitch(
                                checked = lastfmNowPlayingEnabled,
                                onCheckedChange = AppSettings::setLastfmNowPlaying,
                            )
                        },
                        onClick = { AppSettings.setLastfmNowPlaying(!lastfmNowPlayingEnabled) },
                    )
                }
                RowDivider()
                SettingsRow(
                    icon = SfIcons.Cloud,
                    title = stringResource(R.string.resonance),
                    subtitle = if (resonanceConfigured) {
                        stringResource(R.string.signed_in_as, resonanceUsername)
                    } else {
                        stringResource(R.string.resonance_enter_details)
                    },
                    trailing = {
                        IosSwitch(
                            checked = resonanceEnabled,
                            onCheckedChange = { checked ->
                                if (checked && !resonanceConfigured) {
                                    onOpenResonanceLogin()
                                } else {
                                    AppSettings.setResonanceEnabled(checked)
                                }
                            },
                        )
                    },
                    onClick = {
                        if (resonanceConfigured) {
                            AppSettings.clearResonance()
                        } else {
                            onOpenResonanceLogin()
                        }
                    },
                )
                if (resonanceEnabled && resonanceConfigured) {
                    RowDivider()
                    SettingsRow(
                        icon = SfIcons.GraphicEq,
                        title = stringResource(R.string.scrobble_primary_artist_only),
                        subtitle = stringResource(R.string.scrobble_primary_artist_only_subtitle),
                        trailing = {
                            IosSwitch(
                                checked = resonancePrimaryArtistOnly,
                                onCheckedChange = AppSettings::setResonancePrimaryArtistOnly,
                            )
                        },
                        onClick = { AppSettings.setResonancePrimaryArtistOnly(!resonancePrimaryArtistOnly) },
                    )
                    RowDivider()
                    SliderRow(
                        icon = SfIcons.Tune,
                        title = stringResource(R.string.resonance_threshold),
                        subtitle = stringResource(R.string.resonance_threshold_subtitle),
                        value = "$resonanceThresholdPercent%",
                        sliderValue = resonanceThresholdPercent.toFloat(),
                        onSliderValue = { AppSettings.setResonanceThresholdPercent(it.roundToInt()) },
                        valueRange = 10f..100f,
                        steps = 17,
                    )
                }
            }

            if (lastfmEnabled && lastfmSessionKey.isNotBlank()) {
                SettingsGroup(header = stringResource(R.string.scrobble_timing)) {
                    SliderRow(
                        icon = SfIcons.Tune,
                        title = stringResource(R.string.min_song_duration),
                        subtitle = stringResource(R.string.min_song_duration_subtitle),
                        value = "${scrobbleMinDuration}s",
                        sliderValue = scrobbleMinDuration.toFloat(),
                        onSliderValue = { AppSettings.setScrobbleMinDuration(it.roundToInt()) },
                        valueRange = 15f..120f,
                        steps = 20,
                    )
                    RowDivider()
                    SliderRow(
                        icon = SfIcons.Tune,
                        title = stringResource(R.string.scrobble_delay),
                        subtitle = stringResource(R.string.scrobble_delay_subtitle),
                        value = "${(scrobbleDelayPercent * 100).roundToInt()}%",
                        sliderValue = scrobbleDelayPercent,
                        onSliderValue = { AppSettings.setScrobbleDelayPercent(it) },
                        valueRange = 0.1f..1.0f,
                        steps = 8,
                    )
                    RowDivider()
                    SliderRow(
                        icon = SfIcons.Tune,
                        title = stringResource(R.string.max_delay),
                        subtitle = stringResource(R.string.max_delay_subtitle),
                        value = "${scrobbleDelaySeconds}s",
                        sliderValue = scrobbleDelaySeconds.toFloat(),
                        onSliderValue = { AppSettings.setScrobbleDelaySeconds(it.roundToInt()) },
                        valueRange = 30f..300f,
                        steps = 26,
                    )
                }
            }
        } else {
            // Left in place rather than dropped: a section that simply vanishes
            // reads as a feature that never existed, and this one is coming back.
            // The rows are dimmed and inert via `enabled = false`.
            SettingsGroup(
                header = stringResource(R.string.scrobbling),
                footer = stringResource(R.string.scrobbling_paused_footer),
            ) {
                SettingsRow(
                    icon = SfIcons.Cloud,
                    title = "ListenBrainz",
                    subtitle = stringResource(R.string.back_in_future_version),
                    enabled = false,
                )
                RowDivider()
                SettingsRow(
                    icon = SfIcons.History,
                    title = "Last.fm",
                    subtitle = stringResource(R.string.back_in_future_version),
                    enabled = false,
                )
                RowDivider()
                SettingsRow(
                    icon = SfIcons.Cloud,
                    title = stringResource(R.string.resonance),
                    subtitle = stringResource(R.string.back_in_future_version),
                    enabled = false,
                )
            }
        }

        Spacer(Modifier.height(24.dp))
    }

    pendingRemoval?.let { acc ->
        AlertDialog(
            onDismissRequest = { pendingRemoval = null },
            title = { Text(stringResource(R.string.remove_account_title)) },
            text = { Text(stringResource(R.string.remove_account_body, acc.label.ifBlank { acc.name })) },
            confirmButton = {
                TextButton(onClick = {
                    pendingRemoval = null
                    onRemoveAccount(acc.id)
                }) {
                    Text(
                        stringResource(R.string.remove),
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingRemoval = null }) {
                    Text(stringResource(R.string.cancel))
                }
            },
        )
    }
}

private sealed interface DeviceSlotsUi {
    data object Loading : DeviceSlotsUi
    data class Loaded(val list: DeviceSlotList) : DeviceSlotsUi
    data class Failed(val message: String) : DeviceSlotsUi
}

/** Authorized devices on the active Apple Account, read from Apple and removable from here. */
@Composable
private fun AccountDevicesGroup(
    accountId: String,
    accountName: String,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var state by remember(accountId) { mutableStateOf<DeviceSlotsUi>(DeviceSlotsUi.Loading) }
    var pendingRemoval by remember { mutableStateOf<DeviceSlot?>(null) }
    var removingGuid by remember { mutableStateOf<String?>(null) }

    suspend fun load() {
        state = DeviceSlotsUi.Loading
        state = when (val result = FujitoneCore.get(context).deviceSlots(accountId)) {
            is CoreResult.Ok -> DeviceSlotsUi.Loaded(result.value)
            is CoreResult.Err -> DeviceSlotsUi.Failed(result.error.message)
        }
    }

    LaunchedEffect(accountId) { load() }

    SettingsGroup(
        header = stringResource(R.string.devices_title),
        footer = stringResource(R.string.devices_footer),
    ) {
        when (val shown = state) {
            DeviceSlotsUi.Loading -> SettingsRow(
                icon = SfIcons.Phone,
                title = stringResource(R.string.devices_loading),
            )
            is DeviceSlotsUi.Failed -> SettingsRow(
                icon = SfIcons.ErrorOutline,
                title = stringResource(R.string.devices_unavailable),
                subtitle = shown.message.ifBlank { stringResource(R.string.devices_failed) },
                onClick = { scope.launch { load() } },
                trailing = { Chevron() },
            )
            is DeviceSlotsUi.Loaded -> {
                val list = shown.list
                if (list.slots.isEmpty()) {
                    SettingsRow(
                        icon = SfIcons.Phone,
                        title = stringResource(R.string.devices_empty),
                        onClick = { scope.launch { load() } },
                    )
                } else {
                    SettingsRow(
                        icon = SfIcons.Phone,
                        title = stringResource(R.string.devices_count, list.total, list.limit),
                    )
                    list.slots.forEach { slot ->
                        RowDivider()
                        val name = slot.deviceName.ifBlank {
                            slot.productName.ifBlank { stringResource(R.string.device_unknown) }
                        }
                        val subtitle = listOfNotNull(
                            slot.productName.takeIf { it.isNotBlank() && it != slot.deviceName },
                            stringResource(R.string.device_current).takeIf { slot.current },
                        ).joinToString(" · ").ifBlank { null }
                        SettingsRow(
                            icon = SfIcons.Phone,
                            title = name,
                            subtitle = subtitle,
                            trailing = if (!slot.current && !slot.unlinkDisabled && slot.removable && removingGuid != slot.guid) {
                                {
                                    IconButton(onClick = { pendingRemoval = slot }) {
                                        Icon(
                                            SfIcons.Trash,
                                            contentDescription = stringResource(R.string.remove),
                                            tint = MaterialTheme.colorScheme.error,
                                        )
                                    }
                                }
                            } else null,
                        )
                    }
                }
            }
        }
    }

    pendingRemoval?.let { slot ->
        val slotName = slot.deviceName.ifBlank {
            slot.productName.ifBlank { stringResource(R.string.device_unknown) }
        }
        AlertDialog(
            onDismissRequest = { pendingRemoval = null },
            title = { Text(stringResource(R.string.remove_device_title)) },
            text = { Text(stringResource(R.string.remove_device_body, slotName, accountName)) },
            confirmButton = {
                TextButton(onClick = {
                    pendingRemoval = null
                    removingGuid = slot.guid
                    scope.launch {
                        when (val result = FujitoneCore.get(context).removeDeviceSlot(accountId, slot.guid)) {
                            is CoreResult.Ok -> {
                                removingGuid = null
                                load()
                            }
                            is CoreResult.Err -> {
                                removingGuid = null
                                Toast.makeText(context, result.error.message, Toast.LENGTH_SHORT).show()
                            }
                        }
                    }
                }) {
                    Text(
                        stringResource(R.string.remove),
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingRemoval = null }) {
                    Text(stringResource(R.string.cancel))
                }
            },
        )
    }
}

/** A hairline across the whole card, for setting a destructive row apart from the rows above it. */
@Composable
private fun FullWidthDivider() {
    HorizontalDivider(thickness = 0.5.dp, color = MaterialTheme.colorScheme.outline)
}
