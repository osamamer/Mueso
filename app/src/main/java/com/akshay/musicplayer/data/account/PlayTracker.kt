package com.akshay.musicplayer.data.account

import com.akshay.musicplayer.ui.state.PlaybackState

/**
 * Turns the stream of player states into listens. Pure logic: callers pass the clock in, and get
 * back each listen that has to be saved.
 */
class PlayTracker(private val newId: () -> String) {

    data class Listen(
        val id: String,
        val trackId: Long,
        val startedAt: Long,
        val msPlayed: Long,
        val positionMs: Long,
        val durationMs: Long,
        val endReason: String?
    )

    private var current: Listen? = null
    private var wasPlaying = false
    private var lastTick = 0L
    private var lastSavedMs = 0L

    fun onState(state: PlaybackState, wallClock: Long, tick: Long): List<Listen> {
        val saved = mutableListOf<Listen>()
        val playing = state.isPlaying && !state.isBuffering
        val listen = current

        if (listen != null) {
            if (wasPlaying) {
                current = listen.copy(msPlayed = listen.msPlayed + (tick - lastTick).coerceIn(0L, MAX_TICK_MS))
            }
            val restarted = state.currentTrackId == listen.trackId &&
                isNearEnd(listen) && state.currentPositionMs < RESTART_POSITION_MS
            if (state.currentTrackId != listen.trackId || restarted) {
                saved += listOfNotNull(finish(if (isNearEnd(listen)) FINISHED else SKIPPED))
            }
        }

        val trackId = state.currentTrackId
        if (current == null && playing && trackId != null) {
            current = Listen(newId(), trackId, wallClock, 0L, state.currentPositionMs, state.durationMs, null)
            lastSavedMs = 0L
        }
        current?.let { active ->
            val updated = active.copy(
                positionMs = state.currentPositionMs,
                durationMs = state.durationMs.takeIf { it > 0L } ?: active.durationMs
            )
            current = updated
            val justPaused = wasPlaying && !playing && !state.isBuffering
            val isDue = updated.msPlayed - lastSavedMs >= SAVE_EVERY_MS
            if (updated.msPlayed >= MIN_LISTEN_MS && updated.msPlayed != lastSavedMs && (justPaused || isDue)) {
                lastSavedMs = updated.msPlayed
                saved += updated
            }
        }
        wasPlaying = playing && current != null
        lastTick = tick
        return saved
    }

    fun onTrackEnded(): Listen? = finish(FINISHED)

    private fun finish(reason: String): Listen? {
        val ended = current?.copy(endReason = reason)
        current = null
        wasPlaying = false
        return ended?.takeIf { it.msPlayed >= MIN_LISTEN_MS }
    }

    private fun isNearEnd(listen: Listen): Boolean =
        listen.durationMs > 0L && listen.durationMs - listen.positionMs <= NEAR_END_MS

    private companion object {
        const val FINISHED = "finished"
        const val SKIPPED = "skipped"
        const val MIN_LISTEN_MS = 2_000L
        const val SAVE_EVERY_MS = 30_000L
        const val NEAR_END_MS = 5_000L
        const val RESTART_POSITION_MS = 3_000L
        /** A longer gap means the phone slept; it isn't counted as listening. */
        const val MAX_TICK_MS = 15_000L
    }
}
