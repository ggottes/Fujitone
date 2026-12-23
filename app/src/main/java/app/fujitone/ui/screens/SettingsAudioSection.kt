package app.fujitone.ui.screens

import android.media.AudioFormat
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.fujitone.R
import app.fujitone.data.DeviceCodecs
import app.fujitone.data.NerdStats
import app.fujitone.data.settings.AppSettings
import app.fujitone.data.settings.AtmosMode
import app.fujitone.data.settings.AudioQuality
import app.fujitone.data.settings.BitPerfectMode
import app.fujitone.data.settings.OutputPcmMode
import app.fujitone.playback.AudioOutputStatus
import app.fujitone.playback.audio.bitperfect.BitPerfectOutput
import app.fujitone.playback.karaoke.KaraokeDevice
import app.fujitone.playback.smart.AutomixModels
import app.fujitone.ui.components.IosSwitch
import app.fujitone.ui.icons.FujitoneIcons
import app.fujitone.ui.icons.SfIcons
import kotlin.math.roundToInt

/**
 * 2. Audio and playback, in three groups: sound quality (2A), playback
 * behaviour (2B) and audio output (2C). Every former audio and playback row
 * appears exactly once across these groups.
 */
@Composable
internal fun SettingsAudioSection(
    search: SettingsSearch,
    onOpenChoice: (SettingsChoiceKind) -> Unit,
    onEqualizer: () -> Unit,
    onOpenReplay: () -> Unit,
    onConfirmFixedVolume: () -> Unit,
) {
    val wifiQuality by AppSettings.audioQualityWifi.collectAsStateWithLifecycle()
    val cellularQuality by AppSettings.audioQualityCellular.collectAsStateWithLifecycle()
    val metered by AppSettings.meteredConnection.collectAsStateWithLifecycle()
    val atmosMode by AppSettings.atmosMode.collectAsStateWithLifecycle()
    val qualityPolicyMode by AppSettings.qualityPolicyMode.collectAsStateWithLifecycle()
    val dolbyAtmosSupported = DeviceCodecs.playsDolbyAtmos
    val bitPerfectReady by BitPerfectOutput.ready.collectAsStateWithLifecycle()
    val loudnessNormalization by AppSettings.loudnessNormalization.collectAsStateWithLifecycle()
    val loudnessOffOnSpeaker by AppSettings.loudnessOffOnSpeaker.collectAsStateWithLifecycle()
    val playingFormat by NerdStats.current.collectAsStateWithLifecycle()
    val playingDolbyAtmos = playingFormat?.isDolbyAtmos == true

    val crossfade by AppSettings.crossfadeSeconds.collectAsStateWithLifecycle()
    val smartFade by AppSettings.smartFadeEnabled.collectAsStateWithLifecycle()
    val skipSilence by AppSettings.skipSilence.collectAsStateWithLifecycle()
    val hapticFeedback by AppSettings.hapticFeedbackEnabled.collectAsStateWithLifecycle()
    val sleepTimerFadeOut by AppSettings.sleepTimerFadeOut.collectAsStateWithLifecycle()
    val autoPlayOnBluetoothConnection by AppSettings.autoPlayOnBluetoothConnection.collectAsStateWithLifecycle()
    val spatialAudio by AppSettings.spatialAudio.collectAsStateWithLifecycle()
    val automixModels by AutomixModels.state.collectAsStateWithLifecycle()
    val replayGenres by AppSettings.replayGenres.collectAsStateWithLifecycle()
    val swipeToPlayNext by AppSettings.swipeToPlayNext.collectAsStateWithLifecycle()
    val dontRepeatSuggestions by AppSettings.dontRepeatSuggestions.collectAsStateWithLifecycle()
    val stopOnTaskRemoved by AppSettings.stopOnTaskRemoved.collectAsStateWithLifecycle()
    val showQueueHistory by AppSettings.showQueueHistory.collectAsStateWithLifecycle()
    val smartVersionAlignment by AppSettings.smartVersionAlignment.collectAsStateWithLifecycle()
    val bestPart by AppSettings.showBestPart.collectAsStateWithLifecycle()

    val outputPcmMode by AppSettings.outputPcmMode.collectAsStateWithLifecycle()
    val preferUsbDac by AppSettings.preferUsbDac.collectAsStateWithLifecycle()
    val bitPerfectMode by AppSettings.bitPerfectMode.collectAsStateWithLifecycle()
    val bitPerfectStatus by BitPerfectOutput.status.collectAsStateWithLifecycle()
    val dacVolume by BitPerfectOutput.hardwareVolume.collectAsStateWithLifecycle()
    val usbAllowFixedVolume by AppSettings.usbAllowFixedVolume.collectAsStateWithLifecycle()
    val convertForLimitedDac by AppSettings.convertForLimitedDac.collectAsStateWithLifecycle()
    val outputStatus by AudioOutputStatus.current.collectAsStateWithLifecycle()

    var confirmDeleteAutomixModel by remember { mutableStateOf(false) }
    val bypassedReason = stringResource(R.string.bit_perfect_bypassed_reason)
    val connectionLabel = when (metered) {
        false -> stringResource(R.string.wifi)
        true -> stringResource(R.string.mobile_data)
        null -> null
    }

    // ---- 2A. Sound quality --------------------------------------------------
    SearchableSettingsGroup(search, header = stringResource(R.string.audio_quality)) {
        val onWifiTitle = stringResource(R.string.on_wifi)
        row(onWifiTitle, "wi-fi", "streaming quality", "lossless", "hi-res") {
            SettingsRow(
                icon = SfIcons.Wifi,
                title = onWifiTitle,
                badge = stringResource(R.string.in_use).takeIf { metered == false },
                value = wifiQuality.localizedLabel(),
                onClick = { onOpenChoice(SettingsChoiceKind.AUDIO_QUALITY_WIFI) },
            )
        }
        val onMobileDataTitle = stringResource(R.string.on_mobile_data)
        row(onMobileDataTitle, "cellular", "streaming quality", "lossless", "hi-res") {
            SettingsRow(
                icon = SfIcons.SignalCellularAlt,
                title = onMobileDataTitle,
                badge = stringResource(R.string.in_use).takeIf { metered == true },
                value = cellularQuality.localizedLabel(),
                onClick = { onOpenChoice(SettingsChoiceKind.AUDIO_QUALITY_CELLULAR) },
            )
        }
        val atmosModeTitle = stringResource(R.string.atmos_mode)
        row(
            atmosModeTitle, "atmos", "dolby", "surround", "e-ac-3", "ec-3",
            "binaural", "headphones", "speakers", "downmix", "spatial",
        ) {
            BypassedByBitPerfect(
                bypassed = bitPerfectReady,
                reason = if (bitPerfectReady) stringResource(R.string.atmos_off_bit_perfect_reason) else null,
            ) {
                SettingsRow(
                    iconPainter = painterResource(R.drawable.ic_dolby_atmos),
                    title = atmosModeTitle,
                    subtitle = stringResource(
                        if (dolbyAtmosSupported) {
                            R.string.dolby_atmos_subtitle
                        } else {
                            R.string.dolby_atmos_unavailable
                        },
                    ),
                    value = atmosMode.localizedLabel(),
                    onClick = { onOpenChoice(SettingsChoiceKind.ATMOS_MODE) },
                )
            }
        }
        val qualityBehaviorTitle = stringResource(R.string.quality_behavior)
        row(qualityBehaviorTitle, "fallback", "strict", "automatic", "auto", "lossless", "hi-res", "quality") {
            SettingsRow(
                icon = SfIcons.Tune,
                title = qualityBehaviorTitle,
                subtitle = stringResource(R.string.quality_behavior_subtitle),
                value = qualityPolicyMode.localizedLabel(),
                onClick = { onOpenChoice(SettingsChoiceKind.QUALITY_BEHAVIOR) },
            )
        }
        val soundCheckTitle = stringResource(R.string.sound_check)
        row(soundCheckTitle, "sound check", "loudness", "volume", "normalize", "replaygain", "lufs", "apple") {
            BypassedByBitPerfect(bitPerfectReady, reason = bypassedReason.takeIf { bitPerfectReady }) {
                SettingsRow(
                    icon = SfIcons.VolumeUp,
                    title = soundCheckTitle,
                    subtitle = stringResource(R.string.sound_check_subtitle),
                    trailing = {
                        IosSwitch(
                            checked = loudnessNormalization,
                            onCheckedChange = AppSettings::setLoudnessNormalization,
                        )
                    },
                    onClick = { AppSettings.setLoudnessNormalization(!loudnessNormalization) },
                )
            }
        }
        val loudnessSpeakerTitle = stringResource(R.string.loudness_off_on_speaker)
        row(loudnessSpeakerTitle, "loudness", "speaker", "normalize", divided = false) {
            BypassedByBitPerfect(bitPerfectReady, reason = null) {
                SettingsSubRow(
                    title = loudnessSpeakerTitle,
                    checked = loudnessOffOnSpeaker,
                    onCheckedChange = AppSettings::setLoudnessOffOnSpeaker,
                )
            }
        }
        val suitabilityTitle = stringResource(R.string.quality_suitability)
        val suitabilityValue = playingFormat?.let { format ->
            val tier = when {
                format.isDolbyAtmos -> stringResource(R.string.dolby_atmos)
                format.isHiRes -> stringResource(R.string.hires)
                format.isLossless -> stringResource(R.string.lossless)
                format.isHiQuality -> stringResource(R.string.high)
                else -> stringResource(R.string.medium)
            }
            listOfNotNull(connectionLabel, tier).joinToString(" · ")
        } ?: "—"
        row(suitabilityTitle, "quality", "suitability", "status", "lossless", "hi-res", "atmos") {
            SettingsRow(
                icon = SfIcons.BarChart,
                title = suitabilityTitle,
                subtitle = stringResource(R.string.quality_suitability_subtitle),
                trailing = {
                    Text(
                        text = suitabilityValue,
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                },
            )
        }
    }

    // ---- 2B. Playback behaviour --------------------------------------------
    SearchableSettingsGroup(search, header = stringResource(R.string.settings_playback_behavior)) {
        // Automix decides its own length from each pair of tracks — tempo,
        // key, structure — so it replaces the manual slider rather than
        // needing it set to anything first.
        if (!smartFade) {
            val crossfadeTitle = stringResource(R.string.crossfade)
            row(crossfadeTitle, "fade", "gapless", "crossfade") {
                BypassedByBitPerfect(bitPerfectReady, reason = bypassedReason.takeIf { bitPerfectReady }) {
                    SliderRow(
                        icon = SfIcons.Waves,
                        title = crossfadeTitle,
                        subtitle = stringResource(R.string.crossfade_subtitle),
                        value = if (crossfade == 0) stringResource(R.string.off) else "${crossfade}s",
                        sliderValue = crossfade.toFloat(),
                        onSliderValue = { AppSettings.setCrossfadeSeconds(it.roundToInt()) },
                        valueRange = 0f..12f,
                        steps = 11,
                    )
                }
            }
        }
        val automixTitle = stringResource(R.string.automix)
        val artTransitionTitle = stringResource(R.string.automix_art_transition)
        val miniArtTransitionTitle = stringResource(R.string.automix_mini_art_transition)
        row(
            automixTitle, "crossfade", "smart fade", "mix", "beta",
            artTransitionTitle.takeIf { smartFade }, miniArtTransitionTitle.takeIf { smartFade },
        ) {
            BypassedByBitPerfect(bitPerfectReady, reason = bypassedReason.takeIf { bitPerfectReady }) {
                SettingsRow(
                    icon = SfIcons.AutoAwesome,
                    title = automixTitle,
                    badge = stringResource(R.string.beta),
                    subtitle = stringResource(
                        if (smartFade) R.string.automix_enabled_subtitle else R.string.automix_disabled_subtitle,
                    ),
                    trailing = {
                        IosSwitch(
                            checked = smartFade,
                            onCheckedChange = AppSettings::setSmartFadeEnabled,
                        )
                    },
                    onClick = { AppSettings.setSmartFadeEnabled(!smartFade) },
                )
                if (smartFade) {
                    val artwork by AppSettings.autoMixArtwork.collectAsStateWithLifecycle()
                    SettingsSubRow(
                        title = artTransitionTitle,
                        subtitle = stringResource(R.string.automix_art_transition_subtitle),
                        checked = artwork.artTransition,
                        onCheckedChange = AppSettings::setAutoMixArtTransition,
                        enabled = !bitPerfectReady,
                        subtitleEndPadding = 12.dp,
                    )
                    SettingsSubRow(
                        title = miniArtTransitionTitle,
                        subtitle = stringResource(R.string.automix_mini_art_transition_subtitle),
                        checked = artwork.miniPlayerTransition,
                        onCheckedChange = AppSettings::setAutoMixMiniPlayerTransition,
                        enabled = !bitPerfectReady,
                        titleMaxLines = 2,
                        subtitleEndPadding = 12.dp,
                    )
                }
            }
        }
        // Karaoke is opt-in while in beta: it works every song out on the phone as it
        // plays, which only a fast one keeps up with, and it runs hot doing it. Turning
        // it on says so first; turning it off needs no warning.
        val karaokeTitle = stringResource(R.string.karaoke_setting)
        row(karaokeTitle, "karaoke", "sing", "stems", "vocals", "beta") {
            val karaokeFeature by AppSettings.karaokeFeature.collectAsStateWithLifecycle()
            val karaokeUnsupported by KaraokeDevice.unsupported.collectAsStateWithLifecycle()
            val setKaraoke = { on: Boolean ->
                if (on) KaraokeAlert.asking = true else AppSettings.setKaraokeFeature(false)
            }
            SettingsRow(
                icon = SfIcons.MusicMicrophone,
                title = karaokeTitle,
                badge = stringResource(R.string.beta),
                subtitle = stringResource(
                    if (karaokeUnsupported) R.string.karaoke_setting_unsupported else R.string.karaoke_setting_subtitle,
                ),
                trailing = { IosSwitch(checked = karaokeFeature, onCheckedChange = setKaraoke) },
                onClick = { setKaraoke(!karaokeFeature) },
            )
        }
        // The weights Automix and Karaoke run live outside the APK (see
        // AutomixModels): switching either on fetches its own, and this row
        // lets them be fetched ahead of time, retried after a failure, or
        // removed to free the space.
        val automixModelTitle = stringResource(R.string.automix_model)
        row(automixModelTitle, "automix", "karaoke", "model", "download", "storage", "free space") {
            val modelMb = (AutomixModels.totalBytes / 1_000_000).toInt()
            when (val model = automixModels) {
                is AutomixModels.State.Downloading -> SettingsRow(
                    icon = SfIcons.Download,
                    title = automixModelTitle,
                    subtitle = stringResource(
                        R.string.automix_models_downloading,
                        modelMb,
                        (model.fraction * 100).toInt(),
                    ),
                )
                // The action sits under the description rather than on the
                // right, where it squeezed the title and the text.
                AutomixModels.State.Failed -> SettingsRow(
                    icon = SfIcons.Download,
                    title = automixModelTitle,
                    subtitleContent = {
                        SubtitleWithAction(
                            stringResource(R.string.automix_models_failed),
                            stringResource(R.string.retry),
                        )
                    },
                    onClick = AutomixModels::download,
                    trailing = {},
                )
                AutomixModels.State.Ready -> SettingsRow(
                    icon = SfIcons.Downloaded,
                    title = automixModelTitle,
                    subtitleContent = {
                        SubtitleWithAction(
                            stringResource(R.string.automix_model_ready, (AutomixModels.presentBytes / 1_000_000).toInt()),
                            stringResource(R.string.delete),
                            actionColor = MaterialTheme.colorScheme.error,
                        )
                    },
                    onClick = { confirmDeleteAutomixModel = true },
                    trailing = {},
                )
                AutomixModels.State.Missing -> SettingsRow(
                    icon = SfIcons.Download,
                    title = automixModelTitle,
                    subtitleContent = {
                        SubtitleWithAction(
                            stringResource(R.string.automix_model_missing),
                            stringResource(R.string.automix_model_download, (AutomixModels.missingBytes / 1_000_000).toInt()),
                        )
                    },
                    onClick = AutomixModels::download,
                    trailing = {},
                )
            }
        }
        val skipSilenceTitle = stringResource(R.string.skip_silence)
        row(skipSilenceTitle, "silence", "skip") {
            BypassedByBitPerfect(bitPerfectReady, reason = bypassedReason.takeIf { bitPerfectReady }) {
                SettingsRow(
                    icon = SfIcons.VolumeOff,
                    title = skipSilenceTitle,
                    // Silence skipping is Media3's own processor, and
                    // `DefaultAudioSink.configure` appends that processor list
                    // only on its 16-bit branch — the float branch gets the
                    // format converter and nothing else. So on a float track
                    // this switch really does nothing, and the row says so
                    // rather than letting someone toggle it and wonder. The
                    // equaliser is unaffected: it runs upstream of that sink.
                    subtitle = if (outputStatus.actualEncoding == AudioFormat.ENCODING_PCM_FLOAT) {
                        stringResource(R.string.skip_silence_float_subtitle)
                    } else {
                        stringResource(R.string.skip_silence_subtitle)
                    },
                    trailing = {
                        IosSwitch(
                            checked = skipSilence,
                            onCheckedChange = AppSettings::setSkipSilence,
                        )
                    },
                    onClick = { AppSettings.setSkipSilence(!skipSilence) },
                )
            }
        }
        val hapticFeedbackTitle = stringResource(R.string.haptic_feedback)
        row(hapticFeedbackTitle, "haptic", "vibration", "feedback", "touch", "watch") {
            SettingsRow(
                icon = SfIcons.SmartButton,
                title = hapticFeedbackTitle,
                subtitle = stringResource(R.string.haptic_feedback_subtitle),
                trailing = {
                    IosSwitch(
                        checked = hapticFeedback,
                        onCheckedChange = AppSettings::setHapticFeedbackEnabled,
                    )
                },
                onClick = { AppSettings.setHapticFeedbackEnabled(!hapticFeedback) },
            )
        }
        val sleepTimerFadeOutTitle = stringResource(R.string.sleep_timer_fade_out)
        row(sleepTimerFadeOutTitle, "sleep", "timer", "fade") {
            SettingsRow(
                icon = SfIcons.SleepTimer,
                title = sleepTimerFadeOutTitle,
                subtitle = stringResource(R.string.sleep_timer_fade_out_subtitle),
                trailing = {
                    IosSwitch(
                        checked = sleepTimerFadeOut,
                        onCheckedChange = AppSettings::setSleepTimerFadeOut,
                    )
                },
                onClick = { AppSettings.setSleepTimerFadeOut(!sleepTimerFadeOut) },
            )
        }
        val autoPlayOnBluetoothConnectionTitle = stringResource(R.string.auto_play_on_bluetooth_connection)
        row(autoPlayOnBluetoothConnectionTitle, "bluetooth", "auto", "play", "autoplay") {
            SettingsRow(
                icon = FujitoneIcons.BluetoothBroadcast,
                title = autoPlayOnBluetoothConnectionTitle,
                subtitle = stringResource(R.string.auto_play_on_bluetooth_connection_subtitle),
                trailing = {
                    IosSwitch(
                        checked = autoPlayOnBluetoothConnection,
                        onCheckedChange = AppSettings::setAutoPlayOnBluetoothConnection,
                    )
                },
                onClick = { AppSettings.setAutoPlayOnBluetoothConnection(!autoPlayOnBluetoothConnection) },
            )
        }
        val spatialAudioTitle = stringResource(R.string.spatial_audio)
        row(spatialAudioTitle, "surround", "3d", "spatial") {
            BypassedByBitPerfect(bitPerfectReady, reason = bypassedReason.takeIf { bitPerfectReady }) {
                SettingsRow(
                    icon = SfIcons.SurroundSound,
                    title = spatialAudioTitle,
                    // Widening a JOC stream would fight the object-based mix
                    // Dolby has already spatialized, so the service holds this
                    // off for the duration of an Atmos track — see
                    // `PlaybackService.applySpatialAudioEnabled`. Said on the
                    // row because the switch stays where the listener left it,
                    // and a switch reading "on" over an effect that is not
                    // running is the same silent lie the equaliser screen used
                    // to tell.
                    subtitle = if (playingDolbyAtmos) {
                        stringResource(R.string.spatial_audio_atmos_subtitle)
                    } else {
                        stringResource(R.string.spatial_audio_subtitle)
                    },
                    trailing = {
                        IosSwitch(
                            checked = spatialAudio,
                            onCheckedChange = AppSettings::setSpatialAudio,
                        )
                    },
                    onClick = { AppSettings.setSpatialAudio(!spatialAudio) },
                )
            }
        }
        val playNextOnSwipeTitle = stringResource(R.string.play_next_on_swipe)
        row(playNextOnSwipeTitle, "swipe", "queue") {
            SettingsRow(
                icon = SfIcons.PlaylistPlay,
                title = playNextOnSwipeTitle,
                subtitle = if (swipeToPlayNext) {
                    stringResource(R.string.swipe_plays_next)
                } else {
                    stringResource(R.string.swipe_adds_to_queue)
                },
                trailing = {
                    IosSwitch(
                        checked = swipeToPlayNext,
                        onCheckedChange = AppSettings::setSwipeToPlayNext,
                    )
                },
                onClick = { AppSettings.setSwipeToPlayNext(!swipeToPlayNext) },
            )
        }
        val dontRepeatSongsTitle = stringResource(R.string.dont_repeat_songs)
        row(dontRepeatSongsTitle, "radio", "suggestions", "autoplay", "history") {
            SettingsRow(
                icon = SfIcons.History,
                title = dontRepeatSongsTitle,
                subtitle = stringResource(R.string.dont_repeat_songs_subtitle),
                trailing = {
                    IosSwitch(
                        checked = dontRepeatSuggestions,
                        onCheckedChange = AppSettings::setDontRepeatSuggestions,
                    )
                },
                onClick = { AppSettings.setDontRepeatSuggestions(!dontRepeatSuggestions) },
            )
        }
        val stopMusicOnCloseTitle = stringResource(R.string.stop_music_on_close)
        row(stopMusicOnCloseTitle, "notification", "background") {
            SettingsRow(
                icon = SfIcons.MusicOff,
                title = stopMusicOnCloseTitle,
                subtitle = stringResource(R.string.stop_music_on_close_subtitle),
                trailing = {
                    IosSwitch(
                        checked = stopOnTaskRemoved,
                        onCheckedChange = AppSettings::setStopOnTaskRemoved,
                    )
                },
                onClick = { AppSettings.setStopOnTaskRemoved(!stopOnTaskRemoved) },
            )
        }
        val showQueueHistoryTitle = stringResource(R.string.show_queue_history)
        row(showQueueHistoryTitle, "player", "queue", "history", "previously played") {
            SettingsRow(
                icon = SfIcons.History,
                title = showQueueHistoryTitle,
                subtitle = stringResource(R.string.show_queue_history_subtitle),
                trailing = {
                    IosSwitch(
                        checked = showQueueHistory,
                        onCheckedChange = AppSettings::setShowQueueHistory,
                    )
                },
                onClick = { AppSettings.setShowQueueHistory(!showQueueHistory) },
            )
        }
        val smartAlignmentTitle = stringResource(R.string.smart_version_alignment)
        row(smartAlignmentTitle, "alignment", "sync", "waveform", "video", "audio", "skit", "intro") {
            SettingsRow(
                icon = SfIcons.GraphicEq,
                title = smartAlignmentTitle,
                subtitle = stringResource(R.string.smart_version_alignment_subtitle),
                trailing = {
                    IosSwitch(
                        checked = smartVersionAlignment,
                        onCheckedChange = AppSettings::setSmartVersionAlignment,
                    )
                },
                onClick = { AppSettings.setSmartVersionAlignment(!smartVersionAlignment) },
            )
        }
        val bestPartTitle = stringResource(R.string.show_best_part)
        row(bestPartTitle, "best part", "chorus", "skip", "replayed", "highlight") {
            SettingsRow(
                icon = SfIcons.MusicNote,
                title = bestPartTitle,
                subtitle = stringResource(R.string.show_best_part_subtitle),
                trailing = {
                    IosSwitch(
                        checked = bestPart,
                        onCheckedChange = AppSettings::setShowBestPart,
                    )
                },
                onClick = { AppSettings.setShowBestPart(!bestPart) },
            )
        }
        val replayTitle = stringResource(R.string.replay)
        row(replayTitle, "stats", "history", "wrapped") {
            SettingsRow(
                icon = SfIcons.BarChart,
                title = replayTitle,
                subtitle = stringResource(R.string.replay_subtitle),
                onClick = onOpenReplay,
            )
        }
        val workOutGenresTitle = stringResource(R.string.work_out_genres)
        row(workOutGenresTitle, "genre", "replay", "history") {
            SettingsRow(
                icon = SfIcons.LocalOffer,
                title = workOutGenresTitle,
                subtitle = if (replayGenres) {
                    stringResource(R.string.replay_genres_enabled_subtitle)
                } else {
                    stringResource(R.string.replay_genres_disabled_subtitle)
                },
                trailing = {
                    IosSwitch(
                        checked = replayGenres,
                        onCheckedChange = AppSettings::setReplayGenres,
                    )
                },
                onClick = { AppSettings.setReplayGenres(!replayGenres) },
            )
        }
    }

    // ---- 2C. Audio output ---------------------------------------------------
    SearchableSettingsGroup(
        search,
        header = stringResource(R.string.settings_audio_output),
        footer = stringResource(R.string.bit_perfect_bypassed_footer).takeIf { bitPerfectReady },
    ) {
        val outputRouteTitle = stringResource(R.string.output_route)
        row(outputRouteTitle, "output", "route", "device", "speaker", "headphone", "bluetooth", "usb", "dac") {
            SettingsRow(
                icon = SfIcons.Waves,
                title = outputRouteTitle,
                subtitle = "${outputStatus.sink} · ${AudioOutputStatus.encodingLabel(outputStatus)}",
                trailing = {
                    Text(
                        text = outputStatus.deviceName,
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                },
            )
        }
        val outputPrecisionTitle = stringResource(R.string.output_precision)
        row(outputPrecisionTitle, "pcm", "bit depth", "sample rate", "dac") {
            SettingsRow(
                icon = SfIcons.GraphicEq,
                title = outputPrecisionTitle,
                subtitle = buildString {
                    append(outputStatus.sink)
                    append(" · ")
                    append(outputStatus.deviceName)
                    (outputStatus.actualSampleRateHz ?: outputStatus.sampleRatesHz.firstOrNull())
                        ?.let { append(" · ${it / 1000.0} kHz") }
                    append(" · ")
                    append(AudioOutputStatus.encodingLabel(outputStatus))
                },
            )
            SegmentedControl(
                options = OutputPcmMode.entries.map(OutputPcmMode::label),
                selectedIndex = OutputPcmMode.entries.indexOf(outputPcmMode),
                onSelect = { AppSettings.setOutputPcmMode(OutputPcmMode.entries[it]) },
                modifier = Modifier.padding(start = TEXT_INSET, end = ROW_INSET, bottom = 14.dp),
            )
        }
        val preferUsbDacTitle = stringResource(R.string.prefer_usb_dac)
        row(preferUsbDacTitle, "headphone", "output", "usb", "dac", divided = false) {
            SettingsSubRow(
                title = preferUsbDacTitle,
                checked = preferUsbDac,
                onCheckedChange = AppSettings::setPreferUsbDac,
                badge = stringResource(R.string.connected).takeIf { outputStatus.isUsb },
            )
        }
        val bitPerfectTitle = stringResource(R.string.bit_perfect_output)
        row(bitPerfectTitle, "usb", "dac", "exclusive", "hi-res", "bitperfect", "bit-perfect") {
            // The mode and the device it names can both be long, so they
            // go under the title rather than beside it, where they left
            // the title and status no room.
            SettingsRow(
                icon = SfIcons.Usb,
                title = bitPerfectTitle,
                subtitleContent = {
                    Column {
                        Text(
                            text = bitPerfectSubtitle(bitPerfectMode, bitPerfectStatus),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Text(
                            text = bitPerfectMode.localizedLabel(),
                            modifier = Modifier.padding(top = 2.dp),
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Medium,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                },
                onClick = { onOpenChoice(SettingsChoiceKind.BIT_PERFECT) },
            )
        }
        // The DAC's own attenuator: the only volume direct USB has, since
        // nothing upstream may scale a sample. It and the row after it
        // belong to Bit-perfect output, so neither is divided from it.
        dacVolume?.let { volume ->
            val dacVolumeTitle = stringResource(R.string.dac_volume)
            row(dacVolumeTitle, "volume", "usb", "dac", divided = false) {
                SliderRow(
                    icon = SfIcons.VolumeUp,
                    title = dacVolumeTitle,
                    subtitle = stringResource(R.string.dac_volume_subtitle),
                    value = "%.1f dB".format(volume.currentDb),
                    sliderValue = volume.currentDb.toFloat(),
                    onSliderValue = { BitPerfectOutput.setHardwareVolume(it.toDouble()) },
                    valueRange = volume.minDb.toFloat()..volume.maxDb.toFloat(),
                    steps = 0,
                )
            }
        }
        if (bitPerfectMode == BitPerfectMode.USB_DIRECT) {
            val fixedVolumeTitle = stringResource(R.string.usb_allow_fixed_volume)
            row(fixedVolumeTitle, "volume", "usb", "dac", divided = false) {
                SettingsSubRow(
                    title = fixedVolumeTitle,
                    subtitle = stringResource(R.string.usb_allow_fixed_volume_subtitle),
                    checked = usbAllowFixedVolume,
                    onCheckedChange = { on ->
                        if (on) onConfirmFixedVolume() else AppSettings.setUsbAllowFixedVolume(false)
                    },
                )
            }
        }
        if (bitPerfectMode != BitPerfectMode.OFF && bitPerfectMode.isSupported) {
            val convertTitle = stringResource(R.string.convert_for_limited_dac)
            row(convertTitle, "convert", "resample", "usb", "dac", "bitperfect", divided = false) {
                SettingsSubRow(
                    title = convertTitle,
                    subtitle = stringResource(R.string.convert_for_limited_dac_subtitle),
                    checked = convertForLimitedDac,
                    onCheckedChange = AppSettings::setConvertForLimitedDac,
                )
            }
        }
        // The system panel is not listed here as well. A device with a
        // Dolby or Dirac panel has something BitChord cannot reproduce and
        // keeps its row — but one level in, at the foot of the equaliser
        // screen, rather than as a second equaliser entry alongside ours.
        val equalizerTitle = stringResource(R.string.equalizer)
        row(equalizerTitle, "eq", "bass", "treble", "equalizer") {
            BypassedByBitPerfect(bitPerfectReady, reason = bypassedReason.takeIf { bitPerfectReady }) {
                SettingsRow(
                    icon = SfIcons.Tune,
                    title = equalizerTitle,
                    subtitle = stringResource(R.string.equalizer_subtitle),
                    onClick = onEqualizer,
                )
            }
        }
    }

    // Deleting also turns Automix and Karaoke off: left on, they would simply
    // download their models again.
    if (confirmDeleteAutomixModel) {
        AlertDialog(
            onDismissRequest = { confirmDeleteAutomixModel = false },
            title = { Text(stringResource(R.string.automix_model_delete_title)) },
            text = {
                Text(
                    stringResource(
                        R.string.automix_model_delete_warning,
                        (AutomixModels.presentBytes / 1_000_000).toInt(),
                    ),
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    confirmDeleteAutomixModel = false
                    AppSettings.setSmartFadeEnabled(false)
                    AppSettings.karaokeEnabled.value = false
                    AutomixModels.delete()
                }) {
                    Text(stringResource(R.string.delete), color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmDeleteAutomixModel = false }) {
                    Text(stringResource(R.string.cancel))
                }
            },
        )
    }
}
