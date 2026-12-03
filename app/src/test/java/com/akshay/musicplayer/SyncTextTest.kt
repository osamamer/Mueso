package com.akshay.musicplayer

import com.akshay.musicplayer.data.account.SyncText
import com.akshay.musicplayer.domain.models.BlacklistRule
import com.akshay.musicplayer.domain.models.BlacklistTargetType
import com.akshay.musicplayer.domain.models.TrackEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The ids must match what Nuclear on the desktop builds (packages/player/src/services/sync). */
class SyncTextTest {
    private fun track(title: String, artist: String) = TrackEntity(1, title, artist, "", 0, 0, "online:x")

    @Test
    fun `names are compared without case or extra spaces`() {
        assertEquals("radiohead::karma police", SyncText.songId("  Radiohead ", "Karma  Police"))
    }

    @Test
    fun `blacklist ids match the desktop`() {
        val rule = BlacklistRule(targetType = BlacklistTargetType.TRACK, value = "Hello", artistFilter = "Adele")
        assertEquals("track::hello::adele::-", SyncText.blockId(rule))
        assertEquals("track::hello::adele::485-1020", SyncText.blockId(rule.copy(startMinute = 485, endMinute = 1020)))
    }

    @Test
    fun `only real videos count as resolved`() {
        assertEquals("TCd6PfxOy0Y", SyncText.videoId("online:TCd6PfxOy0Y"))
        assertNull(SyncText.videoId("online:Creep Radiohead"))
        assertNull(SyncText.videoId("/storage/song.mp3"))
    }

    @Test
    fun `artist rules also match one of several artists`() {
        val rule = BlacklistRule(targetType = BlacklistTargetType.ARTIST, value = "frank ocean")
        assertTrue(rule.matches(track("Biking", "Calvin Harris, Frank Ocean & Migos"), 0))
        assertFalse(rule.matches(track("Biking", "Frank Ocean Tribute"), 0))
        val whole = BlacklistRule(targetType = BlacklistTargetType.ARTIST, value = "Tyler, The Creator")
        assertTrue(whole.matches(track("Earfquake", "Tyler, The Creator"), 0))
    }

    @Test
    fun `keyword rules look at title and artist`() {
        val rule = BlacklistRule(targetType = BlacklistTargetType.KEYWORD, value = "remix")
        assertTrue(rule.matches(track("Creep (Remix)", "Radiohead"), 0))
        assertFalse(rule.matches(track("Creep", "Radiohead"), 0))
    }
}
