// Fujitone — an Apple Music client for Android.
// Copyright (C) 2026 the Fujitone contributors
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.fujitone.ui.player

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier

/**
 * Where a playing music video would show, fitted into or cropped to the
 * caller's bounds.
 *
 * The YouTube video pipeline was removed with the source-layer cut; Apple
 * Music video playback will plug into this seam, so for now nothing is drawn
 * and the caller keeps its still artwork underneath.
 */
@Suppress("UNUSED_PARAMETER")
@Composable
internal fun AndroidMusicVideo(
    videoId: String,
    fit: Boolean,
    onRenderedChanged: (Boolean) -> Unit,
    modifier: Modifier,
    priority: Int = 1,
) = Unit
