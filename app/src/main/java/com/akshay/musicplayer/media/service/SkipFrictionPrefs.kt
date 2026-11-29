package com.akshay.musicplayer.media.service

import android.content.Context

/**
 * User-adjustable values for [SkipAttemptGate] and [RewindGate], kept in "mueso_prefs".
 *
 *  - [waitSeconds]: how long a skip / fast-forward is held back (minimum [MIN_WAIT_SECONDS]).
 *  - [freeSkipPercent]: how much of a song must really be played before it can be skipped
 *    without any wait (minimum [MIN_FREE_SKIP_PERCENT]).
 *
 * Loaded once at app start; the settings screen updates it through [setWaitSeconds] and
 * [setFreeSkipPercent], so the gates always read the current values.
 */
object SkipFrictionPrefs {
    const val PREFS = "mueso_prefs"
    const val KEY_WAIT_SECONDS = "skip_wait_seconds"
    const val KEY_FREE_SKIP_PERCENT = "free_skip_percent"

    const val MIN_WAIT_SECONDS = 5
    const val MAX_WAIT_SECONDS = 60
    const val DEFAULT_WAIT_SECONDS = 10

    const val MIN_FREE_SKIP_PERCENT = 50
    const val MAX_FREE_SKIP_PERCENT = 100
    const val DEFAULT_FREE_SKIP_PERCENT = 50

    @Volatile
    var waitSeconds: Int = DEFAULT_WAIT_SECONDS
        private set

    @Volatile
    var freeSkipPercent: Int = DEFAULT_FREE_SKIP_PERCENT
        private set

    val waitMs: Long get() = waitSeconds * 1_000L
    val freeSkipFraction: Double get() = freeSkipPercent / 100.0

    fun clampWait(seconds: Int): Int = seconds.coerceIn(MIN_WAIT_SECONDS, MAX_WAIT_SECONDS)
    fun clampPercent(percent: Int): Int = percent.coerceIn(MIN_FREE_SKIP_PERCENT, MAX_FREE_SKIP_PERCENT)

    fun load(context: Context) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        waitSeconds = clampWait(prefs.getInt(KEY_WAIT_SECONDS, DEFAULT_WAIT_SECONDS))
        freeSkipPercent = clampPercent(prefs.getInt(KEY_FREE_SKIP_PERCENT, DEFAULT_FREE_SKIP_PERCENT))
    }

    fun setWaitSeconds(seconds: Int) {
        waitSeconds = clampWait(seconds)
    }

    fun setFreeSkipPercent(percent: Int) {
        freeSkipPercent = clampPercent(percent)
    }
}
