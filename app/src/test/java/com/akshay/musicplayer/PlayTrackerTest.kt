package com.akshay.musicplayer

import com.akshay.musicplayer.data.account.PlayTracker
import com.akshay.musicplayer.ui.state.PlaybackState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlayTrackerTest {
    private var nextId = 0
    private val tracker = PlayTracker { "play-${nextId++}" }
    private var clock = 0L

    private fun state(trackId: Long?, position: Long, playing: Boolean = true, buffering: Boolean = false) =
        tracker.onState(PlaybackState(playing, trackId, position, 200_000L, buffering), 1_000_000L + clock, clock)

    /** Plays [seconds] seconds, one state a second, and returns every listen that had to be saved. */
    private fun play(trackId: Long, from: Long, seconds: Int) = (1..seconds).flatMap {
        clock += 1_000L
        state(trackId, from + it * 1_000L)
    }

    @Test
    fun `a skipped song counts only the time it really played`() {
        state(1, 0)
        play(1, 0, 10)
        state(1, 10_000, playing = false)
        clock += 60_000
        state(1, 10_000)
        play(1, 10_000, 5)
        clock += 100
        val ended = state(2, 0).single()
        assertEquals(1L, ended.trackId)
        assertEquals("skipped", ended.endReason)
        assertEquals(15_100L, ended.msPlayed)
    }

    @Test
    fun `reaching the end is a finished play`() {
        state(1, 0)
        play(1, 0, 198)
        val ended = state(2, 0).single()
        assertEquals("finished", ended.endReason)
    }

    @Test
    fun `repeating a song makes a new play`() {
        state(1, 190_000)
        play(1, 190_000, 8)
        clock += 1_000
        val first = state(1, 0).single()
        assertEquals("finished", first.endReason)
        play(1, 0, 5)
        val second = state(null, 0, playing = false).single()
        assertTrue(first.id != second.id)
    }

    @Test
    fun `the ended event finishes a play once`() {
        state(1, 0)
        play(1, 0, 20)
        assertEquals("finished", tracker.onTrackEnded()?.endReason)
        assertNull(tracker.onTrackEnded())
        assertTrue(state(2, 0).isEmpty())
    }

    @Test
    fun `pausing saves progress without ending the play`() {
        state(1, 0)
        play(1, 0, 12)
        val saved = state(1, 12_000, playing = false).single()
        assertNull(saved.endReason)
        assertEquals(12_000L, saved.msPlayed)
    }

    @Test
    fun `buffering, sleeping and very short taps are not listening`() {
        state(1, 0, buffering = true)
        clock += 10_000
        state(1, 0)
        clock += 1_000
        assertTrue(state(2, 0).isEmpty())
        play(2, 0, 3)
        clock += 3_600_000
        val ended = state(3, 0).single()
        assertTrue(ended.msPlayed <= 18_000L)
    }
}
