// Fujitone — an Apple Music client for Android.
// Copyright (C) 2026 the Fujitone contributors
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.fujitone.ui.components

import androidx.compose.runtime.Composable
import app.fujitone.data.model.Song

/**
 * A drawable art URL for [song]: its own thumbnail when it has one.
 *
 * Remote file servers (WebDAV, SMB) were removed with the source-layer cut;
 * artwork embedded inside a remote file is no longer extracted here, so every
 * caller gets the track's own thumbnail.
 */
@Composable
fun rememberRemoteArtworkUrl(song: Song?): String? = song?.thumbnailUrl
