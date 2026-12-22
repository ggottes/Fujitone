// Fujitone - an Apple Music client for Android.
// Copyright (C) 2026 the Fujitone contributors
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.fujitone.ui.player

import android.graphics.Matrix
import android.view.TextureView
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.session.MediaController
import app.fujitone.playback.rememberMediaController
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * The playing music video's picture shape, kept where the player screen's
 * layout can follow it without reaching into the SurfaceView.
 */
internal object MusicVideoAspect {
    private val _aspect = MutableStateFlow(16f / 9f)
    val aspect: StateFlow<Float> = _aspect

    fun report(video: VideoSize) {
        if (video.width <= 0 || video.height <= 0) return
        val par = video.pixelWidthHeightRatio.takeIf { it > 0f && it.isFinite() } ?: 1f
        val wide = video.width * par
        val tall = video.height.toFloat()
        val ratio = when (video.unappliedRotationDegrees) {
            90, 270 -> tall / wide
            else -> wide / tall
        }
        if (ratio.isFinite() && ratio > 0f) _aspect.value = ratio.coerceIn(0.4f, 3.2f)
    }

    fun reset() {
        _aspect.value = 16f / 9f
    }
}

/**
 * One screen can hold two or three [AndroidMusicVideo]s at once - the mini
 * player, the portrait card, the fullscreen player - and only one of them may
 * own the player's picture output. The one with the highest priority (and,
 * among equals, the newest) wins; when it leaves, the next takes over.
 */
private class VideoSurfaceEndpoint(val priority: Int, val order: Long) {
    var controller: MediaController? = null
    var view: TextureView? = null
    private var attachedController: MediaController? = null
    private var attachedView: TextureView? = null

    fun attach() {
        val c = controller ?: return
        val v = view ?: return
        if (attachedController === c && attachedView === v) return
        detach()
        c.setVideoTextureView(v)
        attachedController = c
        attachedView = v
    }

    fun detach() {
        attachedController?.let { c -> attachedView?.let { v -> c.clearVideoTextureView(v) } }
        attachedController = null
        attachedView = null
    }

    fun update(controller: MediaController?, view: TextureView?, active: Boolean) {
        if (this.controller === controller && this.view === view) return
        if (active) detach()
        this.controller = controller
        this.view = view
        if (active) attach()
    }
}

private object VideoSurfaceBroker {
    private val endpoints = mutableListOf<VideoSurfaceEndpoint>()
    private var active: VideoSurfaceEndpoint? = null
    private var sequence = 0L

    fun register(priority: Int): VideoSurfaceEndpoint {
        val endpoint = VideoSurfaceEndpoint(priority, sequence++)
        endpoints += endpoint
        settle()
        return endpoint
    }

    fun unregister(endpoint: VideoSurfaceEndpoint) {
        endpoints.remove(endpoint)
        if (active === endpoint) {
            active?.detach()
            active = null
        }
        settle()
    }

    fun update(endpoint: VideoSurfaceEndpoint, controller: MediaController?, view: TextureView?) {
        endpoint.update(controller, view, active === endpoint)
    }

    fun isActive(endpoint: VideoSurfaceEndpoint): Boolean = active === endpoint

    private fun settle() {
        val best = endpoints.maxWithOrNull(
            compareBy<VideoSurfaceEndpoint> { it.priority }.thenBy { it.order },
        )
        if (best === active) return
        active?.detach()
        active = best
        active?.attach()
    }
}

/**
 * Where a playing music video shows, fitted into ([fit]) or cropped to the
 * caller's bounds. The picture is a [TextureView] driven by a
 * [MediaController] bound to [app.fujitone.playback.PlaybackService]; each
 * mounted surface registers with [VideoSurfaceBroker] so only one owns the
 * output at a time. Draws nothing until a frame of [videoId] has landed.
 */
@Composable
internal fun AndroidMusicVideo(
    videoId: String,
    fit: Boolean,
    onRenderedChanged: (Boolean) -> Unit,
    modifier: Modifier,
    priority: Int = 1,
) {
    val controller = rememberMediaController()
    val endpoint = remember(priority) { VideoSurfaceBroker.register(priority) }
    DisposableEffect(endpoint) {
        onDispose { VideoSurfaceBroker.unregister(endpoint) }
    }

    var view by remember { mutableStateOf<TextureView?>(null) }
    var aspect by remember { mutableFloatStateOf(16f / 9f) }
    val renderedCallback = rememberUpdatedState(onRenderedChanged)

    LaunchedEffect(videoId) {
        renderedCallback.value(false)
        MusicVideoAspect.reset()
    }

    DisposableEffect(controller) {
        val c = controller ?: return@DisposableEffect onDispose {}
        val listener = object : Player.Listener {
            override fun onRenderedFirstFrame() {
                if (VideoSurfaceBroker.isActive(endpoint)) {
                    renderedCallback.value(true)
                }
            }

            override fun onVideoSizeChanged(videoSize: VideoSize) {
                val ratio = ratioOf(videoSize)
                if (ratio != null) {
                    aspect = ratio
                    MusicVideoAspect.report(videoSize)
                }
            }
        }
        c.addListener(listener)
        onDispose { c.removeListener(listener) }
    }

    SideEffect {
        VideoSurfaceBroker.update(endpoint, controller, view)
    }

    BoxWithConstraints(modifier.clipToBounds(), contentAlignment = Alignment.Center) {
        AndroidView(
            factory = { context ->
                TextureView(context).apply {
                    addOnLayoutChangeListener { v, _, _, _, _, _, _, _, _ ->
                        if (v is TextureView) applyVideoTransform(v, aspect, fit)
                    }
                    view = this
                }
            },
            update = { texture ->
                if (view !== texture) view = texture
                applyVideoTransform(texture, aspect, fit)
            },
            onRelease = { texture ->
                if (view === texture) view = null
            },
            modifier = Modifier.fillMaxSize(),
        )
    }
}

private fun ratioOf(size: VideoSize): Float? {
    if (size.width <= 0 || size.height <= 0) return null
    val par = size.pixelWidthHeightRatio.takeIf { it > 0f && it.isFinite() } ?: 1f
    val wide = size.width * par
    val tall = size.height.toFloat()
    val raw = when (size.unappliedRotationDegrees) {
        90, 270 -> tall / wide
        else -> wide / tall
    }
    return raw.takeIf { it.isFinite() && it > 0f }?.coerceIn(0.4f, 3.2f)
}

/**
 * A TextureView stretches its buffer to its own bounds by default. The matrix
 * puts the video back at its own shape: letterboxed inside the bounds when
 * [fit], or scaled up to cover and cropped when not.
 */
private fun applyVideoTransform(view: TextureView, aspect: Float, fit: Boolean) {
    val w = view.width.toFloat()
    val h = view.height.toFloat()
    if (w <= 0f || h <= 0f) return
    val viewAspect = w / h
    val a = aspect.coerceIn(0.1f, 10f)
    val sx: Float
    val sy: Float
    if (fit) {
        if (a > viewAspect) {
            sx = 1f
            sy = viewAspect / a
        } else {
            sx = a / viewAspect
            sy = 1f
        }
    } else {
        if (a > viewAspect) {
            sx = a / viewAspect
            sy = 1f
        } else {
            sx = 1f
            sy = viewAspect / a
        }
    }
    val matrix = Matrix()
    matrix.setScale(sx, sy, w / 2f, h / 2f)
    view.setTransform(matrix)
}
