package com.akshay.musicplayer.data.account

import android.content.Context
import android.os.Build
import android.os.Environment
import android.util.Log
import com.akshay.musicplayer.BuildConfig
import com.akshay.musicplayer.data.BlacklistManager
import com.akshay.musicplayer.data.TrackVersionStore
import com.akshay.musicplayer.data.db.AppDatabase
import com.akshay.musicplayer.data.db.PlayEntity
import com.akshay.musicplayer.data.db.SyncItemEntity
import com.akshay.musicplayer.data.remote.OnlineMusicRepository
import com.akshay.musicplayer.domain.models.BlacklistRule
import com.akshay.musicplayer.domain.models.BlacklistTargetType
import com.akshay.musicplayer.domain.models.TrackEntity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.Locale

data class AccountSession(
    val serverUrl: String,
    val token: String,
    val userId: String,
    val username: String
)

sealed interface SyncStatus {
    data object Idle : SyncStatus
    data object Syncing : SyncStatus
    data class Failed(val code: String, val message: String) : SyncStatus
    /** The sync would delete most of one kind of thing from the account, so the user has to decide. */
    data class NeedsConfirmation(val collection: String, val count: Int) : SyncStatus
}

/** The Nuclear account: signing in, syncing, favorites, taste and suggestions. */
class AccountRepository private constructor(private val context: Context) {
    private val prefs = context.getSharedPreferences("nuclear_account", Context.MODE_PRIVATE)
    private val appPrefs = context.getSharedPreferences("mueso_prefs", Context.MODE_PRIVATE)
    private val db by lazy { AppDatabase.getDatabase(context) }
    private val dao get() = db.accountDao()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val syncLock = Mutex()
    private var pendingSync: Job? = null

    private val _session = MutableStateFlow(readSession())
    val session: StateFlow<AccountSession?> = _session.asStateFlow()

    private val _status = MutableStateFlow<SyncStatus>(SyncStatus.Idle)
    val status: StateFlow<SyncStatus> = _status.asStateFlow()

    private val _lastSyncedAt = MutableStateFlow(prefs.getLong(KEY_LAST_SYNC, 0L))
    val lastSyncedAt: StateFlow<Long> = _lastSyncedAt.asStateFlow()

    private val _suggestions = MutableStateFlow(readSuggestions())
    val suggestions: StateFlow<Suggestions?> = _suggestions.asStateFlow()

    val savedServerUrl: String get() = prefs.getString(KEY_SERVER, "").orEmpty()

    // ── Account ──

    suspend fun signIn(serverUrl: String, username: String, password: String, inviteCode: String?) = withContext(Dispatchers.IO) {
        val url = SyncApi.normalizeUrl(serverUrl)
        val body = JSONObject()
            .put("username", username.trim())
            .put("password", password)
            .put("deviceName", "${Build.MANUFACTURER.replaceFirstChar { it.uppercase() }} ${Build.MODEL}".take(100))
            .put("platform", "mobile")
        val answer = if (inviteCode != null) {
            SyncApi(url).post("/auth/register", body.put("inviteCode", inviteCode.trim()))
        } else {
            SyncApi(url).post("/auth/login", body)
        }
        val session = AccountSession(url, answer.getString("token"), answer.getString("userId"), answer.getString("username"))
        syncLock.withLock {
            if (prefs.getString(KEY_LINKED_USER, null) != session.userId) forgetSyncState()
            prefs.edit()
                .putString(KEY_SERVER, session.serverUrl)
                .putString(KEY_TOKEN, session.token)
                .putString(KEY_USER_ID, session.userId)
                .putString(KEY_USERNAME, session.username)
                .apply()
            _session.value = session
            _status.value = SyncStatus.Idle
        }
        SyncWorker.schedule(context)
        scope.launch { sync() }
    }

    suspend fun signOut() = withContext(Dispatchers.IO) {
        runCatching { api().post("/auth/logout") }
        clearSession()
    }

    /** The server can get a new address, for example after a router restart. */
    suspend fun changeServer(serverUrl: String) = withContext(Dispatchers.IO) {
        val current = _session.value ?: return@withContext
        val updated = current.copy(serverUrl = SyncApi.normalizeUrl(serverUrl))
        SyncApi(updated.serverUrl, updated.token).get("/account")
        prefs.edit().putString(KEY_SERVER, updated.serverUrl).apply()
        _session.value = updated
        scope.launch { sync() }
    }

    suspend fun accountDetails(): JSONObject = withContext(Dispatchers.IO) { api().get("/account") }

    suspend fun removeDevice(deviceId: String) = withContext(Dispatchers.IO) { api().delete("/devices/$deviceId") }

    suspend fun taste(): List<TasteArtist> = withContext(Dispatchers.IO) {
        api().get("/taste").getJSONArray("artists").objects().map {
            TasteArtist(
                name = it.getString("name"),
                weight = it.getDouble("weight").toFloat(),
                plays = it.getInt("plays"),
                sources = it.getJSONArray("sources").strings()
            )
        }
    }

    private fun api(): SyncApi {
        val session = _session.value ?: throw SyncException("signed_out", "Not signed in")
        return SyncApi(session.serverUrl, session.token)
    }

    private fun readSession(): AccountSession? {
        val token = prefs.getString(KEY_TOKEN, null) ?: return null
        return AccountSession(
            prefs.getString(KEY_SERVER, "").orEmpty(),
            token,
            prefs.getString(KEY_USER_ID, "").orEmpty(),
            prefs.getString(KEY_USERNAME, "").orEmpty()
        )
    }

    private fun clearSession() {
        prefs.edit().remove(KEY_TOKEN).remove(KEY_SUGGESTIONS).apply()
        _session.value = null
        _suggestions.value = null
        _status.value = SyncStatus.Idle
        SyncWorker.cancel(context)
    }

    /** Signing in to another account starts over: everything on this phone is offered to it. */
    private fun forgetSyncState() {
        db.runInTransaction {
            dao.dropAllPlaylistLinks()
            dao.dropAllPlaylistItems()
            dao.dropDeletedItems()
            dao.markAllItemsDirty()
            dao.markAllPlaysUnsynced()
        }
        prefs.edit()
            .remove(KEY_LINKED_USER)
            .remove(KEY_CURSOR)
            .remove(KEY_LAST_SYNC)
            .putBoolean(KEY_FULL, true)
            .apply()
        _lastSyncedAt.value = 0L
    }

    // ── Sync ──

    /** Syncs a few seconds from now, so a burst of changes becomes one sync. */
    fun syncSoon() {
        if (_session.value == null || BuildConfig.LIGHT_PROFILE.isNotBlank()) return
        pendingSync?.cancel()
        pendingSync = scope.launch {
            delay(CHANGE_DELAY_MS)
            scope.launch { syncAutomatically() }
        }
    }

    suspend fun syncAutomatically(): Boolean =
        if (_status.value is SyncStatus.NeedsConfirmation) true else sync()

    suspend fun sync(confirmMassDelete: Boolean = false): Boolean =
        runExclusively { runSync(it, confirmMassDelete) }

    /** Answers "no" to a mass deletion: puts back what is missing on this phone. */
    suspend fun restoreMissing(): Boolean = runExclusively { api ->
        val playlists = PlaylistSync(db)
        playlists.forgetMissing()
        dao.dropDeletedItems()
        prefs.edit().putLong(KEY_CURSOR, 0L).putBoolean(KEY_FULL, true).apply()
        pull(api, playlists, isFirstSync = false)
    }

    private suspend fun runExclusively(work: (SyncApi) -> Unit): Boolean = withContext(Dispatchers.IO) {
        syncLock.withLock {
            val session = _session.value
            if (session == null || BuildConfig.LIGHT_PROFILE.isNotBlank()) return@withLock false
            _status.value = SyncStatus.Syncing
            try {
                work(api())
                val now = System.currentTimeMillis()
                prefs.edit().putLong(KEY_LAST_SYNC, now).apply()
                _lastSyncedAt.value = now
                _status.value = SyncStatus.Idle
                if (_suggestions.value.let { it == null || now - it.generatedAt > SUGGESTIONS_MAX_AGE_MS }) {
                    scope.launch { refreshSuggestions(force = false) }
                }
                true
            } catch (e: Exception) {
                Log.w("MUESO_ACCOUNT", "Sync failed", e)
                val code = (e as? SyncException)?.code ?: "internal"
                if (code == "signed_out") clearSession()
                val details = (e as? SyncException)?.details
                _status.value = if (code == "mass_delete" && details != null) {
                    SyncStatus.NeedsConfirmation(details.optString("collection"), details.optInt("count"))
                } else {
                    SyncStatus.Failed(code, e.message.orEmpty())
                }
                false
            }
        }
    }

    private fun runSync(api: SyncApi, confirmMassDelete: Boolean) {
        val playlists = PlaylistSync(db)
        val userId = _session.value?.userId
        val isFirstSync = prefs.getString(KEY_LINKED_USER, null) != userId
        if (isFirstSync) {
            savePlaylistBackup()
            pull(api, playlists, isFirstSync = true)
            prefs.edit().putString(KEY_LINKED_USER, userId).apply()
        }
        noteStoreChanges()
        pushItems(api, confirmMassDelete)
        pushPlaylists(api, playlists, confirmMassDelete)
        pushPlays(api)
        pull(api, playlists, isFirstSync = false)
    }

    private fun push(api: SyncApi, key: String, entries: List<Any>, confirmMassDelete: Boolean = false): List<JSONObject> =
        api.post(
            "/push",
            JSONObject().put(key, JSONArray(entries)).put("confirmMassDelete", confirmMassDelete)
        ).getJSONArray("results").objects()

    private fun recordJson(collection: String, id: String, rev: Long, data: JSONObject?) = JSONObject()
        .put("collection", collection)
        .put("id", id)
        .put("baseRev", rev)
        .put("data", data ?: JSONObject.NULL)

    private fun pushItems(api: SyncApi, confirmMassDelete: Boolean) {
        val (deleted, changed) = dao.dirtyItems().partition { it.isDeleted }
        (listOf(deleted) + changed.chunked(RECORDS_PER_PUSH)).filter { it.isNotEmpty() }.forEach { batch ->
            val results = push(
                api,
                "records",
                batch.map { recordJson(it.collection, it.id, it.rev, if (it.isDeleted) null else JSONObject(it.data)) },
                confirmMassDelete
            )
            updateStores { batch.zip(results).forEach { (item, result) -> settleItem(item, result) } }
        }
    }

    private fun settleItem(sent: SyncItemEntity, result: JSONObject) = db.runInTransaction {
        val now = dao.item(sent.collection, sent.id)
        val rev = result.getLong("rev")
        val answer = result.optJSONObject("data")
        when {
            now != sent -> now?.let { dao.saveItems(listOf(it.copy(rev = rev))) }
            answer != null -> dao.saveItems(listOf(sent.copy(data = answer.toString(), rev = rev, isDirty = false, isDeleted = false)))
            sent.isDeleted -> dao.dropItem(sent.collection, sent.id)
            else -> dao.saveItems(listOf(sent.copy(rev = rev, isDirty = false)))
        }
    }

    private fun pushPlaylists(api: SyncApi, playlists: PlaylistSync, confirmMassDelete: Boolean) {
        val (deleted, changed) = playlists.localChanges().partition { it.data == null }
        val resolved by lazy { playlists.resolved() }
        (listOf(deleted) + batchBySize(changed)).filter { it.isNotEmpty() }.forEach { batch ->
            val results = push(
                api,
                "records",
                batch.map { recordJson(PLAYLIST, it.link.remoteId, it.link.rev, it.data) },
                confirmMassDelete
            )
            batch.zip(results).forEach { (change, result) ->
                val rev = result.getLong("rev")
                val answer = result.optJSONObject("data")
                if (answer != null) playlists.applyAnswer(change, rev, answer, resolved) else playlists.markSent(change, rev)
            }
        }
    }

    private fun batchBySize(changes: List<PlaylistSync.LocalChange>): List<List<PlaylistSync.LocalChange>> {
        val batches = mutableListOf<MutableList<PlaylistSync.LocalChange>>()
        var songs = 0
        changes.forEach { change ->
            val count = change.data?.getJSONArray("items")?.length() ?: 0
            if (batches.isEmpty() || songs + count > SONGS_PER_PUSH) {
                batches += mutableListOf<PlaylistSync.LocalChange>()
                songs = 0
            }
            batches.last() += change
            songs += count
        }
        return batches
    }

    private fun pushPlays(api: SyncApi) {
        while (true) {
            val batch = dao.unsyncedPlays(PLAYS_PER_PUSH)
            if (batch.isEmpty()) return
            val (deleted, kept) = batch.partition { it.isDeleted }
            api.post(
                "/push",
                JSONObject()
                    .put("plays", JSONArray(kept.map(::playJson)))
                    .put("deletedPlayIds", JSONArray(deleted.map { it.id }))
            )
            db.runInTransaction {
                kept.forEach { dao.markPlaySynced(it.id, it.msPlayed, it.endReason, false) }
                dao.dropPlays(deleted.map { it.id })
            }
        }
    }

    private fun playJson(play: PlayEntity) = JSONObject()
        .put("id", play.id)
        .put("title", play.title)
        .put("artists", JSONArray().put(play.artist))
        .put("albumTitle", play.album ?: JSONObject.NULL)
        .put("durationMs", play.durationMs.takeIf { it > 0L } ?: JSONObject.NULL)
        .put("artworkUrl", play.artworkUrl ?: JSONObject.NULL)
        .put("provider", play.provider ?: JSONObject.NULL)
        .put("providerId", play.providerId ?: JSONObject.NULL)
        .put("startedAt", play.startedAt)
        .put("msPlayed", play.msPlayed)
        .put("endReason", play.endReason ?: JSONObject.NULL)
        .put("endPositionMs", play.endPositionMs)

    private fun pull(api: SyncApi, playlists: PlaylistSync, isFirstSync: Boolean) {
        val resolved by lazy { playlists.resolved() }
        do {
            val full = if (prefs.getBoolean(KEY_FULL, true)) "&full=1" else ""
            val page = api.get("/changes?since=${prefs.getLong(KEY_CURSOR, 0L)}$full")
            updateStores {
                page.getJSONArray("records").objects().forEach { record ->
                    val collection = record.getString("collection")
                    val id = record.getString("id")
                    val rev = record.getLong("rev")
                    val data = record.optJSONObject("data")
                    if (collection == PLAYLIST) {
                        val isLinked = isFirstSync && data != null &&
                            playlists.linkByName(id, rev, data, record.getString("originPlatform") == "desktop", resolved)
                        if (!isLinked) playlists.applyRemote(id, rev, data, resolved)
                    } else {
                        applyItem(collection, id, rev, data)
                    }
                }
            }
            applyPlays(page.getJSONArray("plays").objects())
            val hasMore = page.getBoolean("hasMore")
            prefs.edit()
                .putLong(KEY_CURSOR, page.getLong("cursor"))
                .putBoolean(KEY_FULL, full.isNotEmpty() && hasMore)
                .apply()
        } while (hasMore)
    }

    private fun applyItem(collection: String, id: String, rev: Long, data: JSONObject?) = db.runInTransaction {
        val current = dao.item(collection, id)
        when {
            current != null && (current.rev == rev || (current.isDirty && current.rev > 0L)) -> Unit
            data == null -> if (current != null && !current.isDirty) dao.dropItem(collection, id)
            else -> dao.saveItems(listOf(SyncItemEntity(collection, id, data.toString(), rev, isDirty = false)))
        }
    }

    private fun applyPlays(entries: List<JSONObject>) {
        val unsent = dao.unsyncedPlays(Int.MAX_VALUE).map { it.id }.toSet()
        val (kept, deleted) = entries.partition { !it.isNull("play") }
        db.runInTransaction {
            deleted.map { it.getString("id") }.chunked(500).forEach(dao::dropPlays)
            dao.savePlays(
                kept.map { it.getJSONObject("play") }.filter { it.getString("id") !in unsent }.map { play ->
                    PlayEntity(
                        id = play.getString("id"),
                        title = play.getString("title"),
                        artist = play.getJSONArray("artists").strings().joinToString(", "),
                        album = play.text("albumTitle"),
                        durationMs = play.number("durationMs") ?: 0L,
                        artworkUrl = play.text("artworkUrl"),
                        provider = play.text("provider"),
                        providerId = play.text("providerId"),
                        startedAt = play.getLong("startedAt"),
                        msPlayed = play.getLong("msPlayed"),
                        endReason = play.text("endReason"),
                        endPositionMs = play.number("endPositionMs") ?: 0L,
                        isSynced = true
                    )
                }
            )
        }
    }

    // ── Blacklist rules and chosen versions, which keep living in their own stores ──

    private fun noteStoreChanges() {
        mirrorBlocks()
        mirrorVersions()
    }

    /** Takes in what the user changed while a request was running before account data is written back. */
    private fun updateStores(change: () -> Unit) {
        noteStoreChanges()
        change()
        applyBlocks()
        applyVersions()
    }

    /** Notes what was added or removed in a store since the last sync. */
    private fun mirror(collection: String, local: Map<String, JSONObject>) = db.runInTransaction {
        val known = dao.items(collection).associateBy { it.id }
        val changed = local.filter { (id, data) -> known[id]?.let { sameContent(it.data, data) } != true }
            .map { (id, data) -> SyncItemEntity(collection, id, data.toString(), known[id]?.rev ?: 0L) }
        val removed = known.filterKeys { it !in local }.values.map { it.copy(isDirty = true, isDeleted = true) }
        dao.saveItems(changed + removed)
    }

    private fun sameContent(stored: String, data: JSONObject): Boolean {
        val known = JSONObject(stored)
        val keys = known.keys().asSequence().toSet() + data.keys().asSequence().toSet()
        return keys.all { known.opt(it)?.toString() == data.opt(it)?.toString() }
    }

    private fun blockJson(rule: BlacklistRule) = JSONObject()
        .put("target", rule.targetType.name.lowercase(Locale.ROOT))
        .put("value", rule.value)
        .putOpt("artist", rule.artistFilter.takeIf { it.isNotBlank() })
        .putOpt("startMinute", rule.startMinute.takeIf { rule.endMinute != null })
        .putOpt("endMinute", rule.endMinute.takeIf { rule.startMinute != null })
        .putOpt("trackId", rule.trackId?.toString())
        .putOpt("trackDurationMs", rule.trackDurationMs)

    private fun mirrorBlocks() =
        mirror(BLOCK, BlacklistManager(appPrefs).rules.value.associate { SyncText.blockId(it) to blockJson(it) })

    private fun applyBlocks() {
        val manager = BlacklistManager(appPrefs)
        val current = manager.rules.value.associateBy { SyncText.blockId(it) }
        val wanted = dao.items(BLOCK)
        if (wanted.map { it.id }.toSet() == current.keys) return
        manager.replaceRules(
            wanted.mapNotNull { item ->
                current[item.id] ?: JSONObject(item.data).let { data ->
                    val target = runCatching { BlacklistTargetType.valueOf(data.getString("target").uppercase(Locale.ROOT)) }
                        .getOrNull() ?: return@mapNotNull null
                    BlacklistRule(
                        id = item.id,
                        targetType = target,
                        value = data.getString("value"),
                        artistFilter = data.text("artist").orEmpty(),
                        trackId = data.text("trackId")?.toLongOrNull(),
                        trackDurationMs = data.number("trackDurationMs"),
                        startMinute = data.number("startMinute")?.toInt(),
                        endMinute = data.number("endMinute")?.toInt()
                    )
                }
            }
        )
    }

    /** YouTube versions in the account, by the key [TrackVersionStore] uses on this phone. */
    private fun versionsBySong(): Map<String, Pair<SyncItemEntity, JSONObject>> = dao.items(VERSION)
        .map { it to JSONObject(it.data) }
        .filter { (_, data) -> data.optString("provider") == "youtube" }
        .associateBy { (_, data) -> TrackVersionStore.keyOf(data.optString("title"), data.optString("artist")) }

    private fun newVersion(song: String): Pair<SyncItemEntity, JSONObject> {
        val title = song.substringBefore('|')
        val artist = song.substringAfter('|')
        return SyncItemEntity(VERSION, SyncText.songId(artist, title, "youtube"), "") to
            JSONObject().put("artist", artist).put("title", title).put("provider", "youtube")
    }

    private fun mirrorVersions() = db.runInTransaction {
        val local = TrackVersionStore(appPrefs).all()
        val known = versionsBySong()
        val changed = local.mapNotNull { (song, videoId) ->
            val (item, data) = known[song] ?: newVersion(song)
            if (data.optString("streamId") == videoId) return@mapNotNull null
            item.copy(data = data.put("streamId", videoId).toString(), isDirty = true, isDeleted = false)
        }
        val removed = known.filterKeys { it !in local }.values.map { (item, _) -> item.copy(isDirty = true, isDeleted = true) }
        dao.saveItems(changed + removed)
    }

    private fun applyVersions() {
        val store = TrackVersionStore(appPrefs)
        val local = store.all()
        val wanted = versionsBySong().mapValues { (_, entry) -> entry.second.optString("streamId") }
        if (wanted != local) store.apply(wanted, local.keys - wanted.keys)
    }

    // ── Favorites and taste ──

    private fun <T> items(collection: String, read: (SyncItemEntity, JSONObject) -> T): Flow<List<T>> =
        dao.itemsFlow(collection).map { items -> items.map { read(it, JSONObject(it.data)) } }

    val favoriteTracks: Flow<List<FavoriteTrack>> by lazy {
        items(FAVORITE_TRACK) { item, data -> item to data }.map { entries ->
            val resolved = PlaylistSync(db).resolved()
            entries
                .map { (item, data) -> FavoriteTrack(item.id, data.toTrack(resolved), data.optString("addedAtIso")) }
                .sortedByDescending { it.addedAtIso }
        }.flowOn(Dispatchers.IO)
    }

    /** [TrackVersionStore.keyOf] of every favorite, because other devices can spell the artists differently. */
    val favoriteSongKeys: Flow<Set<String>> by lazy {
        items(FAVORITE_TRACK) { _, data -> songKey(data) }.map { it.toSet() }
    }

    private fun songKey(data: JSONObject): String = TrackVersionStore.keyOf(data.toTrack())

    val favoriteArtists: Flow<List<FavoriteLink>> by lazy { items(FAVORITE_ARTIST) { item, data -> favoriteLink(item, data) } }

    val favoriteAlbums: Flow<List<FavoriteLink>> by lazy { items(FAVORITE_ALBUM) { item, data -> favoriteLink(item, data) } }

    private fun favoriteLink(item: SyncItemEntity, data: JSONObject) = FavoriteLink(
        collection = item.collection,
        id = item.id,
        title = data.optString("title"),
        artist = data.optJSONArray("artists")?.strings()?.joinToString(", ").orEmpty(),
        artworkUrl = data.text("artworkUrl")
    )

    suspend fun toggleFavorite(track: TrackEntity) = withContext(Dispatchers.IO) {
        val key = TrackVersionStore.keyOf(track)
        val existing = dao.items(FAVORITE_TRACK).filter { songKey(JSONObject(it.data)) == key }
        if (existing.isNotEmpty()) {
            existing.forEach(::remove)
        } else {
            val data = track.toAccountJson().put("addedAtIso", PlaylistSync.toIso(System.currentTimeMillis()))
            put(FAVORITE_TRACK, SyncText.favoriteTrackId(track.title, track.artist), data)
        }
    }

    suspend fun removeFavorite(favorite: FavoriteTrack) = removeItem(FAVORITE_TRACK, favorite.id)

    suspend fun removeFavorite(favorite: FavoriteLink) = removeItem(favorite.collection, favorite.id)

    private suspend fun removeItem(collection: String, id: String) = withContext(Dispatchers.IO) {
        dao.item(collection, id)?.let(::remove)
    }

    val preferences: Flow<List<TasteChoice>> by lazy {
        items(TASTE) { item, data ->
            TasteChoice(item.id, data.optString("artist"), data.text("title"), data.optString("preference"))
        }
    }

    /** [preference] is "more", "less", "never", or null to go back to neutral. */
    suspend fun preferArtist(artist: String, preference: String?) = withContext(Dispatchers.IO) {
        val id = "artist:${SyncText.songId(artist)}"
        if (preference == null) {
            dao.item(TASTE, id)?.let(::remove)
        } else {
            put(TASTE, id, JSONObject().put("kind", "artist").put("artist", artist).put("preference", preference))
        }
    }

    suspend fun toggleNotInterested(track: TrackEntity) = withContext(Dispatchers.IO) {
        val key = TrackVersionStore.keyOf(track)
        val existing = dao.items(TASTE).filter { item ->
            val data = JSONObject(item.data)
            data.text("title")?.let { TrackVersionStore.keyOf(it, data.optString("artist")) } == key
        }
        if (existing.isNotEmpty()) {
            existing.forEach(::remove)
        } else {
            val artist = OnlineMusicRepository.getPrimaryArtist(track.artist).ifBlank { track.artist }
            put(
                TASTE,
                "track:${SyncText.songId(artist, track.title)}",
                JSONObject().put("kind", "track").put("artist", artist).put("title", track.title).put("preference", "never")
            )
        }
    }

    suspend fun removePreference(id: String) = removeItem(TASTE, id)

    private fun put(collection: String, id: String, data: JSONObject) {
        dao.saveItems(listOf(SyncItemEntity(collection, id, data.toString(), dao.item(collection, id)?.rev ?: 0L)))
        syncSoon()
    }

    private fun remove(item: SyncItemEntity) {
        if (item.rev == 0L) dao.dropItem(item.collection, item.id)
        else dao.saveItems(listOf(item.copy(isDirty = true, isDeleted = true)))
        syncSoon()
    }

    // ── History and suggestions ──

    fun recentPlays(limit: Int = 300): Flow<List<PlayEntity>> = dao.recentPlays(limit)

    suspend fun deletePlay(play: PlayEntity) = withContext(Dispatchers.IO) {
        dao.deletePlay(play.id)
        syncSoon()
    }

    suspend fun refreshSuggestions(force: Boolean): Boolean = withContext(Dispatchers.IO) {
        try {
            val json = api().get(if (force) "/suggestions?refresh=1" else "/suggestions")
            prefs.edit().putString(KEY_SUGGESTIONS, json.toString()).apply()
            _suggestions.value = Suggestions.parse(json)
            true
        } catch (e: Exception) {
            Log.w("MUESO_ACCOUNT", "Could not load suggestions", e)
            false
        }
    }

    private fun readSuggestions(): Suggestions? =
        prefs.getString(KEY_SUGGESTIONS, null)?.let { runCatching { Suggestions.parse(JSONObject(it)) }.getOrNull() }

    // ── Backup ──

    /** Saved before the first sync changes anything. Can be brought back with "Import playlists". */
    private fun savePlaylistBackup() {
        val array = JSONArray()
        db.onlinePlaylistDao().getAllOnlinePlaylistsSync().forEach { playlist ->
            val tracks = JSONArray()
            db.onlinePlaylistDao().getOnlinePlaylistTracksSync(playlist.id).forEach { track ->
                tracks.put(
                    JSONObject()
                        .put("trackId", track.trackId)
                        .put("title", track.title)
                        .put("artist", track.artist)
                        .put("artworkUrl", track.artworkUrl.orEmpty())
                        .put("filePath", track.filePath)
                        .put("duration", track.duration)
                        .put("orderIndex", track.orderIndex)
                )
            }
            array.put(
                JSONObject()
                    .put("name", playlist.name)
                    .put("description", playlist.description.orEmpty())
                    .put("artworkUrl", playlist.artworkUrl.orEmpty())
                    .put("dateCreated", playlist.dateCreated)
                    .put("spotifyUrl", playlist.spotifyUrl.orEmpty())
                    .put("isPinned", playlist.isPinned)
                    .put("sortOrder", playlist.sortOrder)
                    .put("tracks", tracks)
            )
        }
        if (array.length() == 0) return
        val name = "nuclear-playlists-before-sync-${System.currentTimeMillis()}.json"
        val publicFile = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), name)
        runCatching { publicFile.writeText(array.toString()) }
            .recoverCatching { File(context.getExternalFilesDir(null) ?: context.filesDir, name).writeText(array.toString()) }
            .getOrThrow()
    }

    companion object {
        private const val PLAYLIST = "playlist"
        private const val BLOCK = "block"
        private const val VERSION = "version"
        private const val TASTE = "taste"
        private const val FAVORITE_TRACK = "favoriteTrack"
        private const val FAVORITE_ALBUM = "favoriteAlbum"
        private const val FAVORITE_ARTIST = "favoriteArtist"

        private const val KEY_SERVER = "server_url"
        private const val KEY_TOKEN = "token"
        private const val KEY_USER_ID = "user_id"
        private const val KEY_USERNAME = "username"
        private const val KEY_LINKED_USER = "linked_user_id"
        private const val KEY_CURSOR = "cursor"
        private const val KEY_FULL = "pull_everything"
        private const val KEY_LAST_SYNC = "last_synced_at"
        private const val KEY_SUGGESTIONS = "suggestions"

        private const val CHANGE_DELAY_MS = 5_000L
        private const val SUGGESTIONS_MAX_AGE_MS = 24 * 60 * 60_000L
        private const val PLAYS_PER_PUSH = 500
        private const val RECORDS_PER_PUSH = 500
        private const val SONGS_PER_PUSH = 5_000

        @android.annotation.SuppressLint("StaticFieldLeak")
        @Volatile
        private var instance: AccountRepository? = null

        fun get(context: Context): AccountRepository = instance ?: synchronized(this) {
            instance ?: AccountRepository(context.applicationContext).also { instance = it }
        }
    }
}
