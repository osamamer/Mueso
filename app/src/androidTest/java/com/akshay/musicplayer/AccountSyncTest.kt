package com.akshay.musicplayer

import android.content.Context
import androidx.test.platform.app.InstrumentationRegistry
import com.akshay.musicplayer.data.BlacklistManager
import com.akshay.musicplayer.data.TrackVersionStore
import com.akshay.musicplayer.data.account.AccountRepository
import com.akshay.musicplayer.data.account.SyncApi
import com.akshay.musicplayer.data.account.SyncStatus
import com.akshay.musicplayer.data.account.objects
import com.akshay.musicplayer.data.account.text
import com.akshay.musicplayer.data.db.AppDatabase
import com.akshay.musicplayer.data.db.OnlinePlaylistEntity
import com.akshay.musicplayer.data.db.OnlinePlaylistTrackEntity
import com.akshay.musicplayer.data.db.PlayEntity
import com.akshay.musicplayer.domain.models.BlacklistRule
import com.akshay.musicplayer.domain.models.BlacklistTargetType
import com.akshay.musicplayer.domain.models.TrackEntity
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeNotNull
import org.junit.Test

/**
 * Syncs against a real, empty Nuclear sync server. Wipes this app's playlists, so use an emulator:
 * adb shell am instrument -w -e syncServer http://10.0.2.2:4781 -e inviteCode CODE ...
 */
class AccountSyncTest {
    private val context: Context = InstrumentationRegistry.getInstrumentation().targetContext
    private val arguments = InstrumentationRegistry.getArguments()
    private val db = AppDatabase.getDatabase(context)
    private val prefs = context.getSharedPreferences("mueso_prefs", Context.MODE_PRIVATE)
    private val iso = "2026-01-01T00:00:00.000Z"

    private fun desktopItem(id: String, title: String) = JSONObject()
        .put("id", id)
        .put("addedAtIso", iso)
        .put(
            "track",
            JSONObject()
                .put("title", title)
                .put("artists", JSONArray().put(JSONObject().put("name", "Radiohead").put("roles", JSONArray())))
                .put("source", JSONObject().put("provider", "spotify").put("id", id))
                .put("onlyOnDesktop", true)
        )

    private fun desktopRecord(collection: String, id: String, data: JSONObject, rev: Long = 0L) = JSONObject()
        .put("collection", collection).put("id", id).put("baseRev", rev).put("data", data)

    private fun desktopPlaylist(name: String, vararg items: JSONObject) = JSONObject()
        .put("name", name).put("createdAtIso", iso).put("items", JSONArray(items.toList()))

    private fun SyncApi.pushRecords(vararg records: JSONObject) =
        post("/push", JSONObject().put("records", JSONArray(records.toList())))

    private fun SyncApi.record(id: String) =
        get("/changes?since=0&full=1").getJSONArray("records").objects().last { it.getString("id") == id }

    private fun titles(playlistId: Long) = db.onlinePlaylistDao().getOnlinePlaylistTracksSync(playlistId).map { it.title }

    private fun localPlaylist(name: String) = db.onlinePlaylistDao().getAllOnlinePlaylistsSync().single { it.name == name }

    @Test
    fun syncsWithTheDesktop() = runBlocking {
        val server = arguments.getString("syncServer")
        val inviteCode = arguments.getString("inviteCode")
        assumeNotNull(server, inviteCode)
        val repository = AccountRepository.get(context)
        db.clearAllTables()
        BlacklistManager(prefs).replaceRules(
            listOf(BlacklistRule(targetType = BlacklistTargetType.ARTIST, value = "Nickelback", startMinute = 485, endMinute = 1020))
        )
        TrackVersionStore(prefs).apply(mapOf("creep|radiohead" to "phonevideo1"), emptySet())

        val credentials = JSONObject().put("username", "osama").put("password", "correct horse")
            .put("deviceName", "PC").put("platform", "desktop").put("inviteCode", inviteCode)
        val desktop = SyncApi(server!!, SyncApi(server).post("/auth/register", credentials).getString("token"))
        desktop.pushRecords(
            desktopRecord("playlist", "pc-mix", desktopPlaylist("Mix", desktopItem("a", "Creep"), desktopItem("b", "Lucky"), desktopItem("c", "Creep"))),
            desktopRecord("block", "keyword::karaoke::::-", JSONObject().put("target", "keyword").put("value", "Karaoke")),
            desktopRecord(
                "version", "radiohead::lucky::youtube",
                JSONObject().put("artist", "Radiohead").put("title", "Lucky").put("provider", "youtube").put("streamId", "deskvideo01")
            ),
            desktopRecord(
                "favoriteTrack", "tyler, the creator::see you again",
                JSONObject().put("addedAtIso", iso).put(
                    "ref",
                    JSONObject().put("title", "See You Again")
                        .put("artists", JSONArray().put(JSONObject().put("name", "Tyler, The Creator")))
                        .put("source", JSONObject().put("provider", "spotify").put("id", "x"))
                )
            )
        )

        // The phone has its own "mix" (already matched to YouTube), and a playlist only it knows.
        val mixId = db.onlinePlaylistDao().insertOnlinePlaylist(OnlinePlaylistEntity(name = "mix"))
        db.accountDao().savePlaylistTracks(
            listOf(
                OnlinePlaylistTrackEntity(mixId, 11, "Creep", "Radiohead", null, "online:abcdefghijk", 1000, 0),
                OnlinePlaylistTrackEntity(mixId, 12, "Phone only", "Someone", null, "online:bbbbbbbbbbb", 1000, 1)
            )
        )
        val ownId = db.onlinePlaylistDao().insertOnlinePlaylist(OnlinePlaylistEntity(name = "Road trip"))
        db.accountDao().savePlaylistTracks(
            listOf(OnlinePlaylistTrackEntity(ownId, 12, "Phone only", "Someone", null, "online:bbbbbbbbbbb", 1000, 0))
        )
        db.accountDao().savePlays(
            listOf(PlayEntity("phone-play", "Creep", "Radiohead", null, 1000, null, "youtube", "abcdefghijk", 5, 900, "finished", 900))
        )

        repository.signIn(server, "osama", "correct horse", null)
        while (repository.lastSyncedAt.value == 0L) {
            check(repository.status.value !is SyncStatus.Failed) { repository.status.value.toString() }
            delay(50)
        }

        // Desktop wins, and a song this phone already matched keeps its video. Repeated songs survive.
        assertEquals(listOf("Creep", "Lucky", "Creep"), titles(mixId))
        val rows = db.onlinePlaylistDao().getOnlinePlaylistTracksSync(mixId)
        assertEquals("online:abcdefghijk", rows[0].filePath)
        assertEquals("online:Lucky Radiohead", rows[1].filePath)
        assertEquals(
            setOf("keyword::karaoke::::-", "artist::nickelback::::485-1020"),
            BlacklistManager(prefs).rules.value.map { com.akshay.musicplayer.data.account.SyncText.blockId(it) }.toSet()
        )
        assertEquals(mapOf("creep|radiohead" to "phonevideo1", "lucky|radiohead" to "deskvideo01"), TrackVersionStore(prefs).all())
        val sent = desktop.get("/changes?since=0")
        assertTrue(sent.getJSONArray("records").objects().any { it.optJSONObject("data")?.text("name") == "Road trip" })
        assertTrue(sent.getJSONArray("records").objects().any { it.optJSONObject("data")?.text("streamId") == "phonevideo1" })
        assertEquals("phone-play", sent.getJSONArray("plays").objects().single().getString("id"))

        // A favorite with a comma in the artist name is recognised and can be removed here.
        val tyler = TrackEntity(1, "See You Again", "Tyler, The Creator", "", 0, 0, "online:ccccccccccc")
        assertTrue(TrackVersionStore.keyOf(tyler) in repository.favoriteSongKeys.first())
        repository.toggleFavorite(tyler)
        assertTrue(repository.favoriteTracks.first().isEmpty())

        // Edits on both sides at once are combined, and the desktop keeps its full song details.
        val before = desktop.record("pc-mix")
        desktop.pushRecords(
            desktopRecord(
                "playlist", "pc-mix",
                before.getJSONObject("data").apply { getJSONArray("items").put(desktopItem("d", "From PC")) },
                before.getLong("rev")
            )
        )
        db.onlinePlaylistDao().removeOnlineTrack(mixId, rows[1].trackId)
        db.onlinePlaylistDao().insertOnlineTrack(
            OnlinePlaylistTrackEntity(mixId, 99, "From phone", "Radiohead", null, "online:ddddddddddd", 1000, 5)
        )
        assertTrue(repository.sync())
        assertEquals(setOf("Creep", "From PC", "From phone"), titles(mixId).toSet())
        val merged = desktop.record("pc-mix").getJSONObject("data").getJSONArray("items").objects()
        assertEquals(4, merged.size)
        assertTrue(merged.first().getJSONObject("track").optBoolean("onlyOnDesktop"))

        // Nothing changed, so nothing is sent.
        val rev = desktop.record("pc-mix").getLong("rev")
        assertTrue(repository.sync())
        assertEquals(rev, desktop.record("pc-mix").getLong("rev"))
        assertTrue(db.accountDao().dirtyItems().isEmpty())

        // Deletions travel both ways.
        db.onlinePlaylistDao().deleteOnlinePlaylist(ownId)
        db.onlinePlaylistDao().clearOnlinePlaylistTracks(ownId)
        BlacklistManager(prefs).replaceRules(emptyList())
        desktop.post("/push", JSONObject().put("deletedPlayIds", JSONArray().put("phone-play")))
        assertTrue(repository.sync())
        assertTrue(repository.recentPlays().first().isEmpty())
        assertTrue(desktop.record("keyword::karaoke::::-").isNull("data"))
        assertFalse(
            desktop.get("/changes?since=0").getJSONArray("records").objects()
                .any { it.optJSONObject("data")?.text("name") == "Road trip" }
        )

        // Losing most playlists pauses the sync, and they can be brought back.
        desktop.pushRecords(*(1..12).map { desktopRecord("playlist", "pc-$it", desktopPlaylist("P$it", desktopItem("i$it", "Song $it"))) }.toTypedArray())
        assertTrue(repository.sync())
        db.onlinePlaylistDao().deleteAllOnlinePlaylists()
        db.onlinePlaylistDao().deleteAllOnlinePlaylistTracks()
        assertFalse(repository.sync())
        assertTrue(repository.status.value is SyncStatus.NeedsConfirmation)
        assertTrue(repository.restoreMissing())
        assertEquals(13, db.onlinePlaylistDao().getAllOnlinePlaylistsSync().size)
        assertEquals(listOf("Song 3"), titles(localPlaylist("P3").id))

        repository.signOut()
        assertEquals(null, repository.session.value)
    }
}
