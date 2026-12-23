package app.fujitone.ui.screens

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.fujitone.R
import app.fujitone.data.listentogether.ListenTogether
import app.fujitone.data.model.Account
import app.fujitone.ui.components.AccountAvatar
import app.fujitone.ui.icons.SfIcons

/**
 * 1. Account and integrations: the signed-in account, subscription and
 * storefront (on the account page), multi-account management, scrobbling
 * (Last.fm, ListenBrainz, Discord, Resonance), Listen Together, and the
 * reminder that credentials never travel in a backup.
 */
@Composable
internal fun SettingsAccountSection(
    search: SettingsSearch,
    signedIn: Boolean,
    account: Account?,
    onSignIn: () -> Unit,
    onAccountScrobbling: () -> Unit,
    onListenTogether: () -> Unit,
) {
    val party by ListenTogether.state.collectAsStateWithLifecycle()

    if (search.inPage) {
        AccountCard(
            signedIn = signedIn,
            account = account,
            onSignIn = onSignIn,
            onClick = onAccountScrobbling,
        )
    }

    SearchableSettingsGroup(
        search,
        header = stringResource(R.string.account_integrations),
        footer = stringResource(R.string.settings_secrets_not_backed_up),
    ) {
        val accountTitle = stringResource(R.string.account_integrations)
        row(
            accountTitle,
            "account", "subscription", "country", "storefront", "multi account",
            "scrobbling", "last.fm", "listenbrainz", "discord", "resonance", "sign in",
        ) {
            val shownAccount = account?.takeIf { signedIn }
            SettingsRow(
                icon = SfIcons.Person,
                iconContent = shownAccount?.let { acc ->
                    {
                        AccountAvatar(
                            name = acc.name,
                            avatarUrl = acc.thumbnailUrl,
                            size = ICON_SIZE,
                        )
                    }
                },
                title = accountTitle,
                subtitle = shownAccount?.name?.takeIf { it.isNotBlank() }
                    ?: stringResource(if (signedIn) R.string.signed_in else R.string.not_signed_in),
                onClick = onAccountScrobbling,
            )
        }
        val listenTogetherTitle = stringResource(R.string.listen_together)
        row(listenTogetherTitle, "jam", "party", "sync", "friends") {
            SettingsRow(
                icon = SfIcons.Groups,
                title = listenTogetherTitle,
                subtitle = party.code?.let {
                    stringResource(R.string.listen_together_in_party, it)
                } ?: stringResource(R.string.listen_together_subtitle),
                badge = party.members.size.takeIf { party.inParty && it > 1 }?.toString(),
                onClick = onListenTogether,
            )
        }
    }
}
