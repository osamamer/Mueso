package com.akshay.musicplayer

import com.akshay.musicplayer.domain.models.TrackEntity
import com.akshay.musicplayer.media.service.RewindGate
import com.akshay.musicplayer.ui.components.matching
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaylistChoicesTest {
    private fun track(id: Long, title: String, path: String = "online:$id") =
        TrackEntity(id, title, "Portishead", "", 0L, 0L, path)

    @Test
    fun `finds the same song by id, stream, or title and artist`() {
        val playlist = listOf(track(1, "Roads"), track(2, "ROADS"), track(3, "Renamed", "online:1"), track(4, "Roads (Live)"))
        assertEquals(listOf(1L, 2L, 3L), playlist.matching(track(1, "Roads")).map { it.id })
    }

    @Test
    fun `previous restarts a song once, then goes back`() {
        RewindGate.onCurrentTrackChanged("first")
        assertFalse(RewindGate.shouldRestartBeforeGoingBack(1_000L))
        assertTrue(RewindGate.shouldRestartBeforeGoingBack(60_000L))
        RewindGate.check(60_000L, 0L)
        assertFalse(RewindGate.shouldRestartBeforeGoingBack(45_000L))
        RewindGate.onCurrentTrackChanged("second")
        assertTrue(RewindGate.shouldRestartBeforeGoingBack(60_000L))
    }
}
