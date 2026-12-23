package app.fujitone.ui.screens

import androidx.appcompat.app.AppCompatDelegate
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.res.stringResource
import app.fujitone.R
import app.fujitone.ui.components.languageDisplayNameRes
import app.fujitone.ui.icons.SfIcons
import java.util.Locale

/** 11. Language: the app's own language, from the same 22-locale picker. */
@Composable
internal fun SettingsLanguageSection(
    search: SettingsSearch,
    onAppLanguage: () -> Unit,
) {
    val selectedLanguage = remember {
        AppCompatDelegate.getApplicationLocales().get(0)?.toLanguageTag()
            ?: Locale.getDefault().toLanguageTag()
    }

    SearchableSettingsGroup(search, header = stringResource(R.string.language)) {
        val appLanguageTitle = stringResource(R.string.app_language)
        row(appLanguageTitle, "locale", "translate", "language", "english", "türkçe") {
            SettingsRow(
                icon = SfIcons.Language,
                title = appLanguageTitle,
                subtitle = stringResource(languageDisplayNameRes(selectedLanguage)),
                onClick = onAppLanguage,
            )
        }
    }
}
