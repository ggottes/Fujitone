package app.fujitone.playback

import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import app.fujitone.data.AppleIds
import app.fujitone.data.AppleRepository
import app.fujitone.data.PlayActivityContainer
import app.fujitone.data.PlayActivityEvent
import app.fujitone.data.model.PlaybackSourceType
import app.fujitone.data.model.Song
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch

/**
 * Feeds the player's transport events to Apple Music's play-activity service,
 * but only while the listener has opted in ([app.fujitone.data.settings.AppSettings.activityReporting]).
 *
 * Events are queued on one unbounded channel and delivered, in order, by a
 * single IO coroutine: the core's reporter is stateful (start/resume/pause/
 * end/seek must arrive in the order they happened), and a slow or failing
 * network call must never stall the player's main thread. Every failure is
 * swallowed - reporting is a courtesy to Apple's history, not part of playback.
 */
internal class PlaybackActivityReporter {
    private val channel = Channel<PlayActivityEvent>(Channel.UNLIMITED)
    private val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Volatile
    private var enabled = false

    private var currentId: String? = null
    private var currentSong: Song? = null
    private var started = false
    private var playing = false
    private var lastPositionMs = 0L
    private var lastDurationMs = 0L
    private var container: PlayActivityContainer? = null
    private var shuffle = false
    private var repeat = 0

    init {
        ioScope.launch {
            for (event in channel) {
                try {
                    when (event.action) {
                        "on" -> AppleRepository.enableActivity()
                        "off" -> AppleRepository.disableActivity()
                        else -> AppleRepository.reportActivity(event)
                    }
                } catch (_: Throwable) {
                    // Reporting must never escape into the player.
                }
            }
        }
    }

    fun setEnabled(on: Boolean) {
        if (enabled == on) return
        enabled = on
        if (on) {
            currentId = null
            currentSong = null
            started = false
            playing = false
            send(PlayActivityEvent(action = "on"))
        } else {
            send(PlayActivityEvent(action = "off"))
            currentId = null
            currentSong = null
            started = false
            playing = false
        }
    }

    /**
     * A different account signed in. The core keys its reporter per account,
     * so a fresh consent context is needed; when a song is already underway
     * its start is replayed so Apple history does not lose the track.
     */
    fun onAccountChanged() {
        if (!enabled) return
        send(PlayActivityEvent(action = "on"))
        val song = currentSong ?: return
        if (started) {
            val id = activityId(song)
            if (id.isNotEmpty()) {
                send(
                    event(
                        action = "start",
                        trackId = id,
                        positionMs = lastPositionMs,
                        durationMs = lastDurationMs,
                    ),
                )
            }
        }
    }

    fun onTrackBecameCurrent(
        mediaItem: MediaItem?,
        player: Player,
        previousEnded: Boolean,
        skipped: Boolean,
        isPlaying: Boolean,
    ) {
        if (!enabled) return
        val song = mediaItem?.toSong() ?: return
        val id = activityId(song)
        if (id.isNotEmpty() && id == currentId && !previousEnded && !skipped) {
            // Same song under a new rendition (quality/version swap): keep the
            // play going and just refresh what Apple's container/mode fields say.
            currentSong = song
            container = containerOf(song)
            readMode(player)
            player.duration.orZero().takeIf { it > 0 }?.let { lastDurationMs = it }
            return
        }
        closeCurrent(if (previousEnded) END_NATURAL else if (skipped) END_SKIPPED_FORWARD else END_CHANGED_ITEM)
        currentId = id
        currentSong = song
        container = containerOf(song)
        readMode(player)
        waitUntilStarted()
        lastPositionMs = player.currentPosition.coerceAtLeast(0L)
        lastDurationMs = player.duration.orZero()
        if (isPlaying && id.isNotEmpty()) startCurrent(song, lastPositionMs, lastDurationMs, resumed = false)
    }

    fun onPlaying(player: Player) {
        if (!enabled) return
        val song = player.currentMediaItem?.toSong() ?: return
        val id = activityId(song)
        readMode(player)
        if (id != currentId) {
            closeCurrent(END_CHANGED_ITEM)
            currentId = id
            currentSong = song
            container = containerOf(song)
            waitUntilStarted()
        }
        lastPositionMs = player.currentPosition.coerceAtLeast(0L)
        lastDurationMs = player.duration.orZero()
        when {
            !started && id.isNotEmpty() -> startCurrent(song, lastPositionMs, lastDurationMs, resumed = false)
            started && !playing && id.isNotEmpty() -> {
                send(
                    event(
                        action = "resume",
                        trackId = id,
                        positionMs = lastPositionMs,
                        durationMs = lastDurationMs,
                    ),
                )
                playing = true
            }
            else -> Unit
        }
    }

    fun onPaused(player: Player) {
        if (!enabled || !started) return
        val id = currentId ?: return
        val position = player.currentPosition.coerceAtLeast(0L)
        val duration = player.duration.orZero().takeIf { it > 0 } ?: lastDurationMs
        if (playing) {
            readMode(player)
            send(event("pause", id, positionMs = position, durationMs = duration))
            playing = false
        }
        lastPositionMs = position
    }

    fun onSeek(player: Player, fromMs: Long, toMs: Long) {
        if (!enabled || !started) return
        val id = currentId ?: return
        val duration = player.duration.orZero().takeIf { it > 0 } ?: lastDurationMs
        readMode(player)
        send(
            event(
                action = "seek",
                trackId = id,
                positionMs = toMs,
                fromMs = fromMs,
                durationMs = duration,
            ),
        )
        lastPositionMs = toMs
    }

    fun onEnded(player: Player) {
        if (!enabled || !started) return
        val duration = player.duration.orZero().takeIf { it > 0 } ?: lastDurationMs
        closeCurrent(END_NATURAL, positionMs = duration)
    }

    fun onExit(player: Player?) {
        if (enabled && started) {
            val id = currentId
            if (id != null) {
                val position = player?.currentPosition?.coerceAtLeast(0L) ?: lastPositionMs
                val duration = player?.duration?.orZero()?.takeIf { it > 0 } ?: lastDurationMs
                send(event("exit", id, positionMs = position, durationMs = duration))
            }
            started = false
            playing = false
        }
        if (enabled) send(PlayActivityEvent(action = "off"))
        channel.close()
    }

    private fun startCurrent(song: Song, positionMs: Long, durationMs: Long, resumed: Boolean) {
        val id = currentId ?: return
        send(
            event(
                action = "start",
                trackId = id,
                positionMs = positionMs,
                durationMs = durationMs,
                resumed = resumed,
            ),
        )
        started = true
        playing = true
    }

    private fun waitUntilStarted() {
        started = false
        playing = false
    }

    private fun closeCurrent(reason: Int, positionMs: Long = lastPositionMs) {
        val id = currentId
        if (id != null && started) {
            send(
                event(
                    action = "end",
                    trackId = id,
                    positionMs = positionMs,
                    durationMs = lastDurationMs,
                    reason = reason,
                ),
            )
        }
        started = false
        playing = false
    }

    private fun readMode(player: Player) {
        shuffle = player.shuffleModeEnabled
        repeat = when (player.repeatMode) {
            Player.REPEAT_MODE_ONE -> 2
            Player.REPEAT_MODE_ALL -> 1
            else -> 0
        }
    }

    private fun event(
        action: String,
        trackId: String,
        positionMs: Long = 0L,
        fromMs: Long = 0L,
        durationMs: Long = 0L,
        reason: Int = 0,
        resumed: Boolean = false,
    ): PlayActivityEvent = PlayActivityEvent(
        action = action,
        trackId = trackId,
        durationMs = durationMs,
        positionMs = positionMs,
        fromMs = fromMs,
        reason = reason,
        resumed = resumed,
        autoplay = false,
        shuffle = shuffle,
        repeat = repeat,
        container = container,
    )

    private fun send(event: PlayActivityEvent) {
        channel.trySend(event)
    }

    private fun activityId(song: Song): String {
        val raw = song.videoId.removePrefix("mv:").trim()
        if (raw.isEmpty()) return ""
        return AppleIds.idOf(raw).ifBlank { raw }
    }

    private fun containerOf(song: Song): PlayActivityContainer? {
        val candidates = listOfNotNull(song.playbackSourceId, song.albumId)
        for (raw in candidates) {
            val kind = AppleIds.kindOf(raw) ?: continue
            val id = AppleIds.idOf(raw)
            when (kind) {
                "album" -> if (id.isNotBlank()) return PlayActivityContainer(kind = "album", id = id)
                "playlist" -> if (id.isNotBlank()) return PlayActivityContainer(kind = "playlist", id = id)
                "station" -> if (id.isNotBlank()) return PlayActivityContainer(kind = "station", id = id)
                "artist" -> return PlayActivityContainer(kind = "artist")
            }
        }
        if (song.playbackSourceType == PlaybackSourceType.STATION) {
            val id = song.playbackSourceId?.takeIf { it.isNotBlank() } ?: return null
            return PlayActivityContainer(kind = "station", id = id)
        }
        return null
    }

    private fun Long?.orZero(): Long = this?.takeIf { it > 0 } ?: 0L

    private companion object {
        const val END_CHANGED_ITEM = 5
        const val END_NATURAL = 7
        const val END_SKIPPED_FORWARD = 2
    }
}
