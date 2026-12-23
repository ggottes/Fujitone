package app.fujitone.ui.screens

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withLink
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.fujitone.R
import app.fujitone.data.DeviceCodecs
import app.fujitone.data.model.Account
import app.fujitone.data.settings.AppFont
import app.fujitone.data.settings.AppSettings
import app.fujitone.data.settings.AtmosMode
import app.fujitone.data.settings.AudioQuality
import app.fujitone.data.settings.AutomixPerformanceMode
import app.fujitone.data.settings.BitPerfectMode
import app.fujitone.data.settings.DownloadQuality
import app.fujitone.data.settings.QualityPolicyMode
import app.fujitone.ui.components.MessageState
import app.fujitone.ui.components.SearchField
import app.fujitone.ui.icons.SfIcons
import java.util.Locale

/**
 * Settings, in the grouped shape phones have taught people to expect: an
 * account summary and eleven categories on the main page, each opening a page
 * of its own, and a search field that reaches every row of every category.
 *
 * Nothing is repeated between categories: a setting lives in exactly one page,
 * and is either tapped through one level or opens a choice page a single tap
 * further.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    /** The window's width, for the gates that depend on it. */
    windowWidth: Dp,
    signedIn: Boolean,
    account: Account?,
    onSignIn: () -> Unit,
    onAccountScrobbling: () -> Unit,
    onEqualizer: () -> Unit,
    onOpenReplay: () -> Unit,
    /** Opens [DriveBackupScreen], under Data & Privacy. */
    onDriveBackup: () -> Unit,
    onLyricsSources: () -> Unit,
    /** Opens the Home order and visibility editor. */
    onCustomizeHome: () -> Unit,
    onTranslationLanguage: () -> Unit,
    onSources: () -> Unit,
    onListenTogether: () -> Unit,
    onWearOs: () -> Unit,
    /** Opens [ConnectScreen]: the Fujitone desktop app on the same network. */
    onConnect: () -> Unit = {},
    onAppLanguage: () -> Unit,
    onEditSignatureApi: () -> Unit,
    /** Opens the app-wide proxy editor, under Network. */
    onEditProxy: () -> Unit = {},
    /**
     * Asks before [mode] is turned on: it hands volume to the DAC at full
     * scale. Shown in the app's frosted alert, which needs the app's blur.
     */
    onConfirmBitPerfect: (BitPerfectMode) -> Unit,
    /** Asks before a DAC with no settable volume may play at full scale. */
    onConfirmFixedVolume: () -> Unit,
    /** Opens Listening history, under Data & Privacy. */
    onHistory: () -> Unit = {},
    /** Opens the Drive device picker, under Devices & Connections. */
    onDriveDevices: () -> Unit = {},
    /** Reopens the update dialog after an explicit check finds a newer build. */
    onShowUpdate: () -> Unit = {},
    contentPadding: PaddingValues,
    modifier: Modifier = Modifier,
    /**
     * The category this page is, or null for the main page - which lists the
     * categories rather than their rows, until something is typed into its
     * search field.
     */
    section: SettingsCategory? = null,
    /** Opens one category as a page of its own. */
    onOpenSection: (SettingsCategory) -> Unit = {},
    /** Opens a choice with more options than its row can show, as a page. */
    onOpenChoice: (SettingsChoiceKind) -> Unit = {},
) {
    val context = LocalContext.current
    var searchQuery by rememberSaveable { mutableStateOf("") }
    val version = remember(context) {
        runCatching {
            context.packageManager.getPackageInfo(context.packageName, 0).versionName
        }.getOrNull() ?: "1.0"
    }

    // Made fresh on every pass rather than remembered: it tallies the rows
    // that answered to the query, and that tally has to start from zero each
    // time the query changes.
    val search = SettingsSearch(if (section == null) searchQuery else "", inPage = section != null)
    val searching = section == null && searchQuery.isNotBlank()

    // What is left after a keystroke is a different list, and the offset the
    // last one was scrolled to means nothing in it.
    val scrollState = rememberSaveable(saver = ScrollState.Saver) { ScrollState(0) }
    var isFirstSearchComposition by remember { mutableStateOf(true) }
    LaunchedEffect(searchQuery) {
        if (isFirstSearchComposition) {
            isFirstSearchComposition = false
        } else {
            isFirstSearchComposition = false
            scrollState.scrollTo(0)
        }
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .verticalScroll(scrollState)
            .padding(contentPadding),
    ) {
        SettingsPageTitle(stringResource(section?.title ?: R.string.settings))
        if (section == null) {
            SearchField(
                query = searchQuery,
                onQueryChange = { searchQuery = it },
                onSubmit = {},
                placeholder = stringResource(R.string.settings_search_hint),
                modifier = Modifier.padding(start = 20.dp, end = 20.dp, bottom = 4.dp),
            )
            if (searchQuery.isBlank()) {
                Spacer(Modifier.height(10.dp))
                AccountCard(
                    signedIn = signedIn,
                    account = account,
                    onSignIn = onSignIn,
                    onClick = onAccountScrobbling,
                )
                SettingsCategoryList(onOpen = onOpenSection)
                SettingsColophon(version)
            } else {
                SettingsCategory.entries.forEach { category ->
                    SettingsSectionContent(
                        category = category,
                        search = search,
                        windowWidth = windowWidth,
                        signedIn = signedIn,
                        account = account,
                        onSignIn = onSignIn,
                        onAccountScrobbling = onAccountScrobbling,
                        onEqualizer = onEqualizer,
                        onOpenReplay = onOpenReplay,
                        onDriveBackup = onDriveBackup,
                        onLyricsSources = onLyricsSources,
                        onCustomizeHome = onCustomizeHome,
                        onTranslationLanguage = onTranslationLanguage,
                        onSources = onSources,
                        onListenTogether = onListenTogether,
                        onWearOs = onWearOs,
                        onConnect = onConnect,
                        onAppLanguage = onAppLanguage,
                        onEditSignatureApi = onEditSignatureApi,
                        onEditProxy = onEditProxy,
                        onConfirmFixedVolume = onConfirmFixedVolume,
                        onHistory = onHistory,
                        onDriveDevices = onDriveDevices,
                        onShowUpdate = onShowUpdate,
                        onOpenChoice = onOpenChoice,
                    )
                }
                if (!search.anyMatch) {
                    MessageState(stringResource(R.string.settings_search_empty, searchQuery))
                }
            }
        } else {
            SettingsSectionContent(
                category = section,
                search = search,
                windowWidth = windowWidth,
                signedIn = signedIn,
                account = account,
                onSignIn = onSignIn,
                onAccountScrobbling = onAccountScrobbling,
                onEqualizer = onEqualizer,
                onOpenReplay = onOpenReplay,
                onDriveBackup = onDriveBackup,
                onLyricsSources = onLyricsSources,
                onCustomizeHome = onCustomizeHome,
                onTranslationLanguage = onTranslationLanguage,
                onSources = onSources,
                onListenTogether = onListenTogether,
                onWearOs = onWearOs,
                onConnect = onConnect,
                onAppLanguage = onAppLanguage,
                onEditSignatureApi = onEditSignatureApi,
                onEditProxy = onEditProxy,
                onConfirmFixedVolume = onConfirmFixedVolume,
                onHistory = onHistory,
                onDriveDevices = onDriveDevices,
                onShowUpdate = onShowUpdate,
                onOpenChoice = onOpenChoice,
            )
            Spacer(Modifier.height(32.dp))
        }
    }
}

/** Every section's rows, drawn for either its own page or the main search. */
@Composable
private fun SettingsSectionContent(
    category: SettingsCategory,
    search: SettingsSearch,
    windowWidth: Dp,
    signedIn: Boolean,
    account: Account?,
    onSignIn: () -> Unit,
    onAccountScrobbling: () -> Unit,
    onEqualizer: () -> Unit,
    onOpenReplay: () -> Unit,
    onDriveBackup: () -> Unit,
    onLyricsSources: () -> Unit,
    onCustomizeHome: () -> Unit,
    onTranslationLanguage: () -> Unit,
    onSources: () -> Unit,
    onListenTogether: () -> Unit,
    onWearOs: () -> Unit,
    onConnect: () -> Unit,
    onAppLanguage: () -> Unit,
    onEditSignatureApi: () -> Unit,
    onEditProxy: () -> Unit,
    onConfirmFixedVolume: () -> Unit,
    onHistory: () -> Unit,
    onDriveDevices: () -> Unit,
    onShowUpdate: () -> Unit,
    onOpenChoice: (SettingsChoiceKind) -> Unit,
) {
    when (category) {
        SettingsCategory.ACCOUNT -> SettingsAccountSection(
            search = search,
            signedIn = signedIn,
            account = account,
            onSignIn = onSignIn,
            onAccountScrobbling = onAccountScrobbling,
            onListenTogether = onListenTogether,
        )
        SettingsCategory.AUDIO -> SettingsAudioSection(
            search = search,
            onOpenChoice = onOpenChoice,
            onEqualizer = onEqualizer,
            onOpenReplay = onOpenReplay,
            onConfirmFixedVolume = onConfirmFixedVolume,
        )
        SettingsCategory.DOWNLOADS -> SettingsDownloadsSection(
            search = search,
            onOpenChoice = onOpenChoice,
        )
        SettingsCategory.LIBRARY -> SettingsLibrarySection(
            search = search,
            onSources = onSources,
            onCustomizeHome = onCustomizeHome,
            onLyricsSources = onLyricsSources,
            onTranslationLanguage = onTranslationLanguage,
        )
        SettingsCategory.APPEARANCE -> SettingsAppearanceSection(
            search = search,
            windowWidth = windowWidth,
            onOpenChoice = onOpenChoice,
            onEditSignatureApi = onEditSignatureApi,
        )
        SettingsCategory.PERFORMANCE -> SettingsPerformanceSection(
            search = search,
            onOpenChoice = onOpenChoice,
        )
        SettingsCategory.NETWORK -> SettingsNetworkSection(
            search = search,
            onEditProxy = onEditProxy,
        )
        SettingsCategory.DATA -> SettingsDataSection(
            search = search,
            onHistory = onHistory,
            onDriveBackup = onDriveBackup,
        )
        SettingsCategory.DEVICES -> SettingsDevicesSection(
            search = search,
            onWearOs = onWearOs,
            onConnect = onConnect,
            onDriveDevices = onDriveDevices,
        )
        SettingsCategory.ADVANCED -> SettingsAdvancedSection(
            search = search,
            onShowUpdate = onShowUpdate,
        )
        SettingsCategory.LANGUAGE -> SettingsLanguageSection(
            search = search,
            onAppLanguage = onAppLanguage,
        )
    }
}

/** The version line is the page's colophon, not a setting. */
@Composable
private fun SettingsColophon(version: String) {
    Text(
        text = buildAnnotatedString {
            append("Fujitone $version  ")
            val linkStyles = TextLinkStyles(
                style = SpanStyle(
                    color = MaterialTheme.colorScheme.primary,
                    textDecoration = TextDecoration.Underline,
                ),
            )
            withLink(LinkAnnotation.Url("https://github.com/ggottes/Fujitone", linkStyles)) {
                append("GitHub")
            }
            append("\nApple Music for Android")
        },
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        textAlign = TextAlign.Center,
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 24.dp, bottom = 8.dp),
    )
}

// ---- Pages ------------------------------------------------------------------

/**
 * The eleven categories the main page lists, in the order it lists them.
 * [title] is the page's large heading and row label, [subtitle] the one-line
 * summary under each row, and [icon] its glyph.
 */
enum class SettingsCategory(
    @param:StringRes val title: Int,
    @param:StringRes val subtitle: Int,
    val icon: ImageVector,
) {
    ACCOUNT(R.string.account_integrations, R.string.settings_category_account_subtitle, SfIcons.Person),
    AUDIO(R.string.settings_category_audio, R.string.settings_category_audio_subtitle, SfIcons.PlayCircle),
    DOWNLOADS(R.string.settings_category_downloads, R.string.settings_category_downloads_subtitle, SfIcons.Download),
    LIBRARY(R.string.settings_category_library, R.string.settings_category_library_subtitle, SfIcons.LibraryMusic),
    APPEARANCE(R.string.appearance, R.string.settings_category_appearance_subtitle, SfIcons.Appearance),
    PERFORMANCE(R.string.performance, R.string.settings_category_performance_subtitle, SfIcons.Performance),
    NETWORK(R.string.network, R.string.settings_category_network_subtitle, SfIcons.Dns),
    DATA(R.string.settings_category_data, R.string.settings_category_data_subtitle, SfIcons.YourData),
    DEVICES(R.string.settings_category_devices, R.string.settings_category_devices_subtitle, SfIcons.Groups),
    ADVANCED(R.string.settings_category_advanced, R.string.settings_category_advanced_subtitle, SfIcons.Miscellaneous),
    LANGUAGE(R.string.language, R.string.settings_category_language_subtitle, SfIcons.Language),
}

/** The settings whose options are a page of their own - see [SettingsChoicePage]. */
enum class SettingsChoiceKind(@param:StringRes val title: Int) {
    AUDIO_QUALITY_WIFI(R.string.on_wifi),
    AUDIO_QUALITY_CELLULAR(R.string.on_mobile_data),
    DOWNLOAD_QUALITY(R.string.download_quality),
    ATMOS_MODE(R.string.atmos_mode),
    DOWNLOAD_ATMOS(R.string.download_atmos),
    QUALITY_BEHAVIOR(R.string.quality_behavior),
    AUTOMIX_PERFORMANCE(R.string.automix_performance),
    BIT_PERFECT(R.string.bit_perfect_output),
    FONT(R.string.font),
}

/** The main page's list of categories: glyph, title, summary and a chevron each. */
@Composable
private fun SettingsCategoryList(onOpen: (SettingsCategory) -> Unit) {
    SettingsGroup(topSpacing = 14.dp) {
        SettingsCategory.entries.forEachIndexed { index, category ->
            if (index > 0) RowDivider()
            SettingsRow(
                icon = category.icon,
                title = stringResource(category.title),
                subtitle = stringResource(category.subtitle),
                onClick = { onOpen(category) },
            )
        }
    }
}

/**
 * One of [SettingsChoiceKind]'s settings as a page: its options in a card,
 * the one in force ticked, and what the choice is about in the footer. A pick
 * is saved at once and [onChosen] then leaves the page, as the drawer this
 * replaces closed on one.
 */
@Composable
fun SettingsChoicePage(
    choice: SettingsChoiceKind,
    onChosen: () -> Unit,
    /** Asks before a bit-perfect mode is turned on - see [SettingsScreen]. */
    onConfirmBitPerfect: (BitPerfectMode) -> Unit,
    contentPadding: PaddingValues,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(contentPadding),
    ) {
        SettingsPageTitle(stringResource(choice.title))
        when (choice) {
            SettingsChoiceKind.AUDIO_QUALITY_WIFI, SettingsChoiceKind.AUDIO_QUALITY_CELLULAR -> {
                val wifi = choice == SettingsChoiceKind.AUDIO_QUALITY_WIFI
                val wifiQuality by AppSettings.audioQualityWifi.collectAsStateWithLifecycle()
                val cellularQuality by AppSettings.audioQualityCellular.collectAsStateWithLifecycle()
                ChoiceGroup(
                    // Best first - the option most people want shouldn't be last.
                    options = AudioQuality.entries.reversed(),
                    selected = if (wifi) wifiQuality else cellularQuality,
                    label = { it.localizedLabel() },
                    detail = { stringResource(R.string.quality_hourly, it.detail, it.hourly) },
                    footer = stringResource(
                        R.string.audio_quality_connection,
                        stringResource(if (wifi) R.string.wifi else R.string.mobile_data).lowercase(Locale.getDefault()),
                    ),
                ) { quality ->
                    if (wifi) AppSettings.setAudioQualityWifi(quality) else AppSettings.setAudioQualityCellular(quality)
                    onChosen()
                }
            }

            // Priced per track rather than per hour, unlike the streaming
            // ceilings: a stream is paid for again on every replay, a download
            // once. Same list, different question.
            SettingsChoiceKind.DOWNLOAD_QUALITY -> {
                val selected by AppSettings.downloadQuality.collectAsStateWithLifecycle()
                ChoiceGroup(
                    options = DownloadQuality.entries.reversed(),
                    selected = selected,
                    label = { it.localizedLabel() },
                    detail = { stringResource(R.string.quality_per_track, it.detail, it.perTrack) },
                    footer = stringResource(R.string.download_quality_dialog_subtitle),
                ) { quality ->
                    AppSettings.setDownloadQuality(quality)
                    onChosen()
                }
            }

            SettingsChoiceKind.ATMOS_MODE -> {
                val selected by AppSettings.atmosMode.collectAsStateWithLifecycle()
                val dolbyAtmosSupported = DeviceCodecs.playsDolbyAtmos
                ChoiceGroup(
                    options = AtmosMode.entries,
                    selected = selected,
                    label = { it.localizedLabel() },
                    detail = { mode ->
                        stringResource(
                            when (mode) {
                                AtmosMode.OFF -> R.string.atmos_mode_off_subtitle
                                AtmosMode.HEADPHONES -> R.string.atmos_mode_headphones_subtitle
                                AtmosMode.SPEAKERS -> R.string.atmos_mode_speakers_subtitle
                                AtmosMode.DOLBY_ATMOS -> R.string.atmos_mode_ec3_subtitle
                            },
                        )
                    },
                    footer = stringResource(R.string.atmos_mode_footer),
                    enabled = { it != AtmosMode.DOLBY_ATMOS || dolbyAtmosSupported },
                    disabledReason = {
                        if (it == AtmosMode.DOLBY_ATMOS && !dolbyAtmosSupported) {
                            stringResource(R.string.atmos_ec3_unavailable)
                        } else {
                            null
                        }
                    },
                ) { mode ->
                    AppSettings.setAtmosMode(mode)
                    onChosen()
                }
            }

            SettingsChoiceKind.DOWNLOAD_ATMOS -> {
                val selected by AppSettings.downloadAtmosMode.collectAsStateWithLifecycle()
                val dolbyAtmosSupported = DeviceCodecs.playsDolbyAtmos
                ChoiceGroup(
                    options = AtmosMode.entries,
                    selected = selected,
                    label = { it.localizedLabel() },
                    detail = { mode ->
                        stringResource(
                            when (mode) {
                                AtmosMode.OFF -> R.string.atmos_mode_off_subtitle
                                AtmosMode.HEADPHONES -> R.string.atmos_mode_headphones_subtitle
                                AtmosMode.SPEAKERS -> R.string.atmos_mode_speakers_subtitle
                                AtmosMode.DOLBY_ATMOS -> R.string.atmos_mode_ec3_subtitle
                            },
                        )
                    },
                    footer = stringResource(R.string.download_atmos_note),
                    enabled = { it != AtmosMode.DOLBY_ATMOS || dolbyAtmosSupported },
                    disabledReason = {
                        if (it == AtmosMode.DOLBY_ATMOS && !dolbyAtmosSupported) {
                            stringResource(R.string.atmos_ec3_unavailable)
                        } else {
                            null
                        }
                    },
                ) { mode ->
                    AppSettings.setDownloadAtmosMode(mode)
                    onChosen()
                }
            }

            SettingsChoiceKind.QUALITY_BEHAVIOR -> {
                val selected by AppSettings.qualityPolicyMode.collectAsStateWithLifecycle()
                ChoiceGroup(
                    options = QualityPolicyMode.entries,
                    selected = selected,
                    label = { it.localizedLabel() },
                    detail = { mode ->
                        stringResource(
                            when (mode) {
                                QualityPolicyMode.AUTO -> R.string.quality_behavior_auto_subtitle
                                QualityPolicyMode.STRICT -> R.string.quality_behavior_strict_subtitle
                            },
                        )
                    },
                    footer = stringResource(R.string.quality_behavior_footer),
                ) { mode ->
                    AppSettings.setQualityPolicyMode(mode)
                    onChosen()
                }
            }

            SettingsChoiceKind.AUTOMIX_PERFORMANCE -> {
                val selected by AppSettings.automixPerformanceMode.collectAsStateWithLifecycle()
                ChoiceGroup(
                    options = AutomixPerformanceMode.entries,
                    selected = selected,
                    label = { it.localizedLabel() },
                    detail = {
                        stringResource(
                            when (it) {
                                AutomixPerformanceMode.EFFICIENT -> R.string.automix_mode_efficient_subtitle
                                AutomixPerformanceMode.BALANCED -> R.string.automix_mode_balanced_subtitle
                                AutomixPerformanceMode.PERFORMANCE -> R.string.automix_mode_performance_subtitle
                            },
                        )
                    },
                    footer = stringResource(R.string.automix_performance_warning),
                ) { mode ->
                    AppSettings.setAutomixPerformanceMode(mode)
                    onChosen()
                }
            }

            SettingsChoiceKind.BIT_PERFECT -> {
                val selected by AppSettings.bitPerfectMode.collectAsStateWithLifecycle()
                ChoiceGroup(
                    options = BitPerfectMode.entries,
                    selected = selected,
                    label = { it.localizedLabel() },
                    detail = { it.description() },
                    footer = stringResource(R.string.bit_perfect_sheet_warning),
                    enabled = { it.isSupported },
                ) { mode ->
                    onChosen()
                    // Leaving the mode needs no warning; entering it hands
                    // volume to the DAC, at full scale.
                    if (mode == BitPerfectMode.OFF) AppSettings.setBitPerfectMode(mode) else onConfirmBitPerfect(mode)
                }
            }

            SettingsChoiceKind.FONT -> {
                val selected by AppSettings.appFont.collectAsStateWithLifecycle()
                ChoiceGroup(
                    options = AppFont.entries,
                    selected = selected,
                    label = { it.localizedLabel() },
                    detail = { it.description() },
                    footer = stringResource(R.string.font_footer),
                ) { font ->
                    AppSettings.setAppFont(font)
                    onChosen()
                }
            }
        }
        Spacer(Modifier.height(32.dp))
    }
}
