package app.fujitone.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Brightness4
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.fujitone.AppIcon
import app.fujitone.R
import app.fujitone.data.settings.AppSettings
import app.fujitone.data.settings.PlayerTheme
import app.fujitone.data.settings.ThemeMode
import app.fujitone.ui.components.IosSwitch
import app.fujitone.ui.components.isGlassSupported
import app.fujitone.ui.icons.SfIcons
import app.fujitone.ui.player.fullBleedArtworkAvailable

/**
 * 5. Appearance: theme, app icon, font and colour blending; Liquid Glass and
 * blur; animated artwork and signatures; the Now Playing / full-bleed cover
 * look and the player bar.
 */
@Composable
internal fun SettingsAppearanceSection(
    search: SettingsSearch,
    windowWidth: Dp,
    onOpenChoice: (SettingsChoiceKind) -> Unit,
    onEditSignatureApi: () -> Unit,
) {
    val context = LocalContext.current
    val theme by AppSettings.themeMode.collectAsStateWithLifecycle()
    val appFont by AppSettings.appFont.collectAsStateWithLifecycle()
    val reduceAnimation by AppSettings.reduceAnimation.collectAsStateWithLifecycle()
    val reduceDynamicBlur by AppSettings.reduceDynamicBlur.collectAsStateWithLifecycle()
    val disableBlendEffects by AppSettings.disableBlendEffects.collectAsStateWithLifecycle()
    val liquidGlass by AppSettings.liquidGlass.collectAsStateWithLifecycle()
    val glassPerformance by AppSettings.glassPerformance.collectAsStateWithLifecycle()
    val progressiveBlur by AppSettings.progressiveBlur.collectAsStateWithLifecycle()
    val liquidGlassSupported = isGlassSupported()
    val fullBleedArtwork by AppSettings.fullBleedArtwork.collectAsStateWithLifecycle()
    val portraitCoverArt by AppSettings.portraitCoverArt.collectAsStateWithLifecycle()
    val fullBleedDetailArtwork by AppSettings.fullBleedDetailArtwork.collectAsStateWithLifecycle()
    val showTotalDuration by AppSettings.showTotalDuration.collectAsStateWithLifecycle()
    val playerTheme by AppSettings.playerTheme.collectAsStateWithLifecycle()
    val animatedCanvas by AppSettings.animatedCanvas.collectAsStateWithLifecycle()
    val disableArtistVideo by AppSettings.disableArtistVideo.collectAsStateWithLifecycle()
    val canvasOverCellular by AppSettings.canvasOverCellular.collectAsStateWithLifecycle()
    val signatureApiEnabled by AppSettings.signatureApiEnabled.collectAsStateWithLifecycle()
    val signatureApiUrl by AppSettings.signatureApiUrl.collectAsStateWithLifecycle()
    val hideVolumeBar by AppSettings.hideVolumeBar.collectAsStateWithLifecycle()
    val hidePlayerHandle by AppSettings.hidePlayerHandle.collectAsStateWithLifecycle()
    val hideStatusBarInPlayer by AppSettings.hideStatusBarInPlayer.collectAsStateWithLifecycle()
    val hideSongStatus by AppSettings.hideSongStatus.collectAsStateWithLifecycle()
    val listenTogetherButton by AppSettings.showListenTogetherButton.collectAsStateWithLifecycle()
    val keepScreenOn by AppSettings.keepScreenOn.collectAsStateWithLifecycle()

    SearchableSettingsGroup(search, header = stringResource(R.string.appearance)) {
        val themeTitle = stringResource(R.string.theme)
        row(themeTitle, "dark mode", "light mode", "theme") {
            SettingsRow(icon = Icons.Rounded.Brightness4, title = themeTitle)
            SegmentedControl(
                options = ThemeMode.entries.map { it.localizedLabel() },
                selectedIndex = ThemeMode.entries.indexOf(theme),
                onSelect = { AppSettings.setThemeMode(ThemeMode.entries[it]) },
                modifier = Modifier.padding(start = ROW_INSET, end = ROW_INSET, bottom = 14.dp),
            )
        }
        val fontTitle = stringResource(R.string.font)
        row(fontTitle, "typeface", "sf pro", "legacy") {
            SettingsRow(
                icon = SfIcons.Font,
                title = fontTitle,
                subtitle = appFont.description(),
                value = appFont.localizedLabel(),
                onClick = { onOpenChoice(SettingsChoiceKind.FONT) },
            )
        }
        val appIconTitle = stringResource(R.string.app_icon)
        row(appIconTitle, "icon", "launcher", "logo") {
            var selectedIcon by remember { mutableStateOf(AppIcon.current(context)) }
            SettingsRow(icon = SfIcons.Apps, title = appIconTitle)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(start = ROW_INSET, end = ROW_INSET, bottom = 14.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                AppIcon.entries.forEach { option ->
                    val selected = option == selectedIcon
                    Column(
                        modifier = Modifier
                            .width(84.dp)
                            .clip(RoundedCornerShape(16.dp))
                            .clickable {
                                selectedIcon = option
                                AppIcon.apply(context, option)
                            }
                            .padding(vertical = 6.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        AndroidView(
                            factory = { ctx ->
                                android.widget.ImageView(ctx).apply { setImageResource(option.iconRes) }
                            },
                            modifier = Modifier
                                .size(68.dp)
                                .clip(RoundedCornerShape(22.dp)),
                        )
                        Text(
                            text = stringResource(option.labelRes),
                            textAlign = TextAlign.Center,
                            maxLines = 2,
                            style = MaterialTheme.typography.labelMedium,
                            color = if (selected) MaterialTheme.colorScheme.primary
                            else MaterialTheme.colorScheme.onSurfaceVariant,
                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                            modifier = Modifier.padding(top = 6.dp),
                        )
                    }
                }
            }
        }
        val disableBlendEffectsTitle = stringResource(R.string.disable_blend_effects)
        row(disableBlendEffectsTitle, "blend", "blending", "colour", "color", "tint", "player", "menu") {
            SettingsRow(
                icon = SfIcons.Gradient,
                title = disableBlendEffectsTitle,
                subtitle = stringResource(R.string.disable_blend_effects_subtitle),
                trailing = {
                    IosSwitch(
                        checked = disableBlendEffects,
                        onCheckedChange = AppSettings::setDisableBlendEffects,
                    )
                },
                onClick = { AppSettings.setDisableBlendEffects(!disableBlendEffects) },
            )
        }
        val liquidGlassTitle = stringResource(R.string.liquid_glass)
        row(liquidGlassTitle, "glass", "blur") {
            SettingsRow(
                icon = SfIcons.AutoAwesome,
                title = liquidGlassTitle,
                subtitle = stringResource(
                    if (liquidGlassSupported) {
                        R.string.liquid_glass_subtitle
                    } else {
                        R.string.liquid_glass_unavailable
                    },
                ),
                enabled = liquidGlassSupported,
                trailing = {
                    IosSwitch(
                        checked = liquidGlass,
                        onCheckedChange = AppSettings::setLiquidGlass,
                        enabled = liquidGlassSupported,
                    )
                },
                onClick = { AppSettings.setLiquidGlass(!liquidGlass) },
            )
        }
        // One line each, like Direct Source Stream under Sources, and only
        // while Liquid Glass is on: they qualify the glass rather than standing
        // on their own. Progressive Blur has its own switch because it costs
        // frames of its own. Reduce dynamic blur turns it off.
        if (liquidGlass && liquidGlassSupported) {
            val glassPerformanceTitle = stringResource(R.string.glass_performance)
            row(glassPerformanceTitle, "glass", "performance", "refraction", "frosted", "lag", divided = false) {
                SettingsSubRow(
                    title = glassPerformanceTitle,
                    checked = glassPerformance,
                    onCheckedChange = AppSettings::setGlassPerformance,
                )
            }
            val progressiveBlurTitle = stringResource(R.string.progressive_blur)
            row(progressiveBlurTitle, "blur", "status bar", "top", divided = false) {
                SettingsSubRow(
                    title = progressiveBlurTitle,
                    checked = progressiveBlur,
                    onCheckedChange = AppSettings::setProgressiveBlur,
                )
            }
        }
        val artistSignaturesTitle = stringResource(R.string.artist_signatures)
        row(artistSignaturesTitle, "signature", "artist", "logo") {
            SettingsRow(
                icon = SfIcons.Draw,
                title = artistSignaturesTitle,
                subtitle = stringResource(R.string.artist_signatures_subtitle),
                trailing = {
                    IosSwitch(
                        checked = signatureApiEnabled,
                        onCheckedChange = AppSettings::setSignatureApiEnabled,
                    )
                },
                onClick = { AppSettings.setSignatureApiEnabled(!signatureApiEnabled) },
            )
        }
        if (signatureApiEnabled) {
            val signatureUrlTitle = stringResource(R.string.artist_signatures_url)
            row(signatureUrlTitle, "signature", "api", "url", divided = false) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable(onClick = onEditSignatureApi)
                        .padding(start = ROW_INSET, end = ROW_INSET, top = 4.dp, bottom = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = signatureApiUrl.ifBlank {
                            stringResource(R.string.artist_signatures_unconfigured)
                        },
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onBackground,
                        modifier = Modifier.weight(1f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Chevron()
                }
            }
        }
        // The animated cover draws its own line for the cellular split: the
        // switch is the parent, this only qualifies it while it is on.
        val animatedCoverArtTitle = stringResource(R.string.animated_cover_art)
        row(animatedCoverArtTitle, "canvas", "video", "spotify", "animated", "cover") {
            SettingsRow(
                icon = SfIcons.Animation,
                title = animatedCoverArtTitle,
                subtitle = stringResource(R.string.animated_cover_art_subtitle),
                trailing = {
                    IosSwitch(
                        checked = animatedCanvas,
                        onCheckedChange = AppSettings::setAnimatedCanvas,
                    )
                },
                onClick = { AppSettings.setAnimatedCanvas(!animatedCanvas) },
            )
            if (animatedCanvas) {
                val coverCellularTitle = stringResource(R.string.animated_cover_cellular)
                SettingsSubRow(
                    title = coverCellularTitle,
                    checked = canvasOverCellular,
                    onCheckedChange = AppSettings::setCanvasOverCellular,
                    subtitleEndPadding = 12.dp,
                )
            }
        }
    }

    SearchableSettingsGroup(search, header = stringResource(R.string.now_playing)) {
        // Left out where the player won't honour it: a window too wide for
        // the player to fill and too narrow to stand a page beside it keeps
        // the sleeve either way. A docked pane is a phone's width, so it does
        // honour it — see [fullBleedArtworkAvailable].
        if (fullBleedArtworkAvailable(windowWidth)) {
            val fullScreenCoverArtTitle = stringResource(R.string.full_screen_cover_art)
            row(fullScreenCoverArtTitle, "artwork", "player", "full screen", "cover") {
                SettingsRow(
                    icon = SfIcons.Fullscreen,
                    title = fullScreenCoverArtTitle,
                    subtitle = stringResource(R.string.full_screen_cover_art_subtitle),
                    trailing = {
                        IosSwitch(
                            checked = fullBleedArtwork,
                            onCheckedChange = AppSettings::setFullBleedArtwork,
                        )
                    },
                    onClick = { AppSettings.setFullBleedArtwork(!fullBleedArtwork) },
                )
                // Qualifies the full-screen cover rather than standing on its
                // own, so one line under it and only while it is on: a card
                // sleeve has no banner to reshape.
                if (fullBleedArtwork) {
                    val portraitCoverArtTitle = stringResource(R.string.portrait_cover_art)
                    SettingsSubRow(
                        title = portraitCoverArtTitle,
                        checked = portraitCoverArt,
                        onCheckedChange = AppSettings::setPortraitCoverArt,
                        subtitleEndPadding = 12.dp,
                    )
                }
            }
        }
        // Listed at every width: the page itself keeps the framed sleeve
        // wherever a square the window's width wouldn't fit — see
        // [ReleaseHeader].
        val fullScreenDetailCoverTitle = stringResource(R.string.full_screen_detail_cover)
        row(fullScreenDetailCoverTitle, "artwork", "album", "playlist", "cover", "full screen") {
            SettingsRow(
                icon = SfIcons.Fullscreen,
                title = fullScreenDetailCoverTitle,
                subtitle = stringResource(R.string.full_screen_detail_cover_subtitle),
                trailing = {
                    IosSwitch(
                        checked = fullBleedDetailArtwork,
                        onCheckedChange = AppSettings::setFullBleedDetailArtwork,
                    )
                },
                onClick = { AppSettings.setFullBleedDetailArtwork(!fullBleedDetailArtwork) },
            )
        }
        val playerThemeTitle = stringResource(R.string.player_theme)
        row(playerThemeTitle, "background", "player", "mesh", "gradient", "legacy", "simple", "blur") {
            SettingsRow(
                icon = SfIcons.Gradient,
                title = playerThemeTitle,
                subtitle = playerTheme.description(),
            )
            SegmentedControl(
                options = PlayerTheme.entries.map { it.localizedLabel() },
                selectedIndex = PlayerTheme.entries.indexOf(playerTheme),
                onSelect = { AppSettings.setPlayerTheme(PlayerTheme.entries[it]) },
                modifier = Modifier.padding(start = ROW_INSET, end = ROW_INSET, bottom = 14.dp),
            )
        }
        val showTotalDurationTitle = stringResource(R.string.show_total_duration)
        row(showTotalDurationTitle, "seek bar", "remaining time", "duration", "song length", "player bar") {
            SettingsRow(
                icon = SfIcons.Clock,
                title = showTotalDurationTitle,
                subtitle = stringResource(R.string.show_total_duration_subtitle),
                trailing = {
                    IosSwitch(
                        checked = showTotalDuration,
                        onCheckedChange = AppSettings::setShowTotalDuration,
                    )
                },
                onClick = { AppSettings.setShowTotalDuration(!showTotalDuration) },
            )
        }
        val disableArtistVideoTitle = stringResource(R.string.disable_artist_video)
        row(disableArtistVideoTitle, "artist", "video", "motion") {
            SettingsRow(
                icon = SfIcons.Video,
                title = disableArtistVideoTitle,
                subtitle = stringResource(R.string.disable_artist_video_subtitle),
                trailing = {
                    IosSwitch(
                        checked = disableArtistVideo,
                        onCheckedChange = AppSettings::setDisableArtistVideo,
                    )
                },
                onClick = { AppSettings.setDisableArtistVideo(!disableArtistVideo) },
            )
        }
        val hideVolumeBarTitle = stringResource(R.string.hide_volume_bar)
        row(hideVolumeBarTitle, "volume", "player", "player bar") {
            SettingsRow(
                icon = SfIcons.VolumeOff,
                title = hideVolumeBarTitle,
                subtitle = stringResource(R.string.hide_volume_bar_subtitle),
                trailing = {
                    IosSwitch(
                        checked = hideVolumeBar,
                        onCheckedChange = AppSettings::setHideVolumeBar,
                    )
                },
                onClick = { AppSettings.setHideVolumeBar(!hideVolumeBar) },
            )
        }
        val hidePlayerHandleTitle = stringResource(R.string.hide_player_handle)
        row(hidePlayerHandleTitle, "handle", "dash", "pill", "grabber", "player", "player bar") {
            SettingsRow(
                icon = SfIcons.DragHandle,
                title = hidePlayerHandleTitle,
                subtitle = stringResource(R.string.hide_player_handle_subtitle),
                trailing = {
                    IosSwitch(
                        checked = hidePlayerHandle,
                        onCheckedChange = AppSettings::setHidePlayerHandle,
                    )
                },
                onClick = { AppSettings.setHidePlayerHandle(!hidePlayerHandle) },
            )
        }
        val listenTogetherButtonTitle = stringResource(R.string.show_listen_together_button)
        row(listenTogetherButtonTitle, "party", "jam", "output", "headphones", "player") {
            SettingsRow(
                icon = SfIcons.Groups,
                title = listenTogetherButtonTitle,
                subtitle = stringResource(R.string.show_listen_together_button_subtitle),
                trailing = {
                    IosSwitch(
                        checked = listenTogetherButton,
                        onCheckedChange = AppSettings::setShowListenTogetherButton,
                    )
                },
                onClick = { AppSettings.setShowListenTogetherButton(!listenTogetherButton) },
            )
        }
        val keepScreenOnTitle = stringResource(R.string.keep_screen_on)
        row(keepScreenOnTitle, "screen", "awake", "display", "timeout", "player") {
            SettingsRow(
                icon = SfIcons.Brightness,
                title = keepScreenOnTitle,
                subtitle = stringResource(R.string.keep_screen_on_subtitle),
                trailing = {
                    IosSwitch(
                        checked = keepScreenOn,
                        onCheckedChange = AppSettings::setKeepScreenOn,
                    )
                },
                onClick = { AppSettings.setKeepScreenOn(!keepScreenOn) },
            )
        }
        val hideStatusBarTitle = stringResource(R.string.hide_status_bar_in_player)
        row(hideStatusBarTitle, "status bar", "immersive", "fullscreen", "player") {
            SettingsRow(
                icon = SfIcons.WebAssetOff,
                title = hideStatusBarTitle,
                subtitle = stringResource(R.string.hide_status_bar_in_player_subtitle),
                trailing = {
                    IosSwitch(
                        checked = hideStatusBarInPlayer,
                        onCheckedChange = AppSettings::setHideStatusBarInPlayer,
                    )
                },
                onClick = { AppSettings.setHideStatusBarInPlayer(!hideStatusBarInPlayer) },
            )
        }
        val hideSongStatusTitle = stringResource(R.string.hide_song_status)
        row(hideSongStatusTitle, "player", "playing from", "played by") {
            SettingsRow(
                icon = SfIcons.VisibilityOff,
                title = hideSongStatusTitle,
                subtitle = stringResource(R.string.hide_song_status_subtitle),
                trailing = {
                    IosSwitch(
                        checked = hideSongStatus,
                        onCheckedChange = AppSettings::setHideSongStatus,
                    )
                },
                onClick = { AppSettings.setHideSongStatus(!hideSongStatus) },
            )
        }
    }
}
