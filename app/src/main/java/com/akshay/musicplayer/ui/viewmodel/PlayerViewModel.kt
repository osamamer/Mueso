package com.akshay.musicplayer.ui.viewmodel

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.media3.common.Player
import com.akshay.musicplayer.domain.models.TrackEntity
import com.akshay.musicplayer.domain.models.BlacklistRule
import com.akshay.musicplayer.data.BlacklistManager
import com.akshay.musicplayer.media.service.SkipAttemptGate
import com.akshay.musicplayer.media.service.SkipRefusalFeedback
import com.akshay.musicplayer.domain.usecase.GetLocalTracksUseCase
import com.akshay.musicplayer.media.player.MediaPlayerController
import com.akshay.musicplayer.media.player.PlayerEvent
import com.akshay.musicplayer.ui.components.SleepTimerMode
import com.akshay.musicplayer.ui.state.PlaybackState
import com.akshay.musicplayer.ui.state.PlayerUiState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.akshay.musicplayer.data.remote.OnlineMusicRepository
import com.akshay.musicplayer.domain.models.LyricsData

import com.akshay.musicplayer.ui.viewmodel.managers.SettingsManager
import com.akshay.musicplayer.ui.viewmodel.managers.BackupManager
import com.akshay.musicplayer.ui.viewmodel.managers.SearchManager
import com.akshay.musicplayer.ui.viewmodel.managers.DownloadManager
import com.akshay.musicplayer.ui.viewmodel.managers.PlaylistManager
import com.akshay.musicplayer.ui.viewmodel.managers.SpotifyImportManager
import com.akshay.musicplayer.data.remote.SpotifyImportRepository
import com.akshay.musicplayer.media.notification.NotificationHelper
import com.akshay.musicplayer.ui.screens.SelectedOnlinePlaylist

enum class LyricsFetchStatus {
    IDLE,
    FETCHING,
    FOUND,
    NOT_FOUND
}

data class DownloadProgress(
    val isDownloading: Boolean = false,
    val progress: Float = 0f,
    val isDownloaded: Boolean = false,
    val error: String? = null
)

private const val MIN_TRACKS_FOR_REPEAT_ALL = 3

class PlayerViewModel(
    private val getLocalTracksUseCase: GetLocalTracksUseCase,
    val mediaPlayerController: MediaPlayerController,
    private val playlistDao: com.akshay.musicplayer.data.db.PlaylistDao,
    private val onlinePlaylistDao: com.akshay.musicplayer.data.db.OnlinePlaylistDao,
    private val sharedPreferences: android.content.SharedPreferences
) : ViewModel() {

    private val onlineRepository = OnlineMusicRepository()
    private val blacklistManager = BlacklistManager(sharedPreferences)
    private val trackVersionStore = com.akshay.musicplayer.data.TrackVersionStore(sharedPreferences)
    private val _versionPickerTrack = MutableStateFlow<TrackEntity?>(null)
    val versionPickerTrack: StateFlow<TrackEntity?> = _versionPickerTrack.asStateFlow()
    val blacklistRules: StateFlow<List<BlacklistRule>> = blacklistManager.rules
    private val skipAttemptGate = SkipAttemptGate
    val skipCountdown: StateFlow<com.akshay.musicplayer.media.service.SkipCountdown?> = SkipAttemptGate.countdown
    val forwardCountdown: StateFlow<com.akshay.musicplayer.media.service.SkipCountdown?> = com.akshay.musicplayer.media.service.RewindGate.forwardCountdown
    private val _skipRefusalEvents = MutableStateFlow(0L)
    val skipRefusalEvents: StateFlow<Long> = _skipRefusalEvents.asStateFlow()

    private val _allLocalTracks = MutableStateFlow<List<TrackEntity>>(emptyList())
    val allLocalTracks: StateFlow<List<TrackEntity>> = _allLocalTracks.asStateFlow()

    suspend fun getOrFetchLocalTracks(): List<TrackEntity> {
        val cached = _allLocalTracks.value.ifEmpty {
            val state = _uiState.value
            if (state is PlayerUiState.Success) state.tracks else emptyList()
        }
        if (cached.isNotEmpty()) {
            if (_allLocalTracks.value.isEmpty()) {
                _allLocalTracks.value = cached
            }
            return cached
        }
        return getLocalTracksUseCase().getOrDefault(emptyList()).also {
            if (it.isNotEmpty()) {
                _allLocalTracks.value = it
            }
        }
    }

    val settingsManager = SettingsManager(sharedPreferences)
    val backupManager = BackupManager(sharedPreferences, playlistDao, onlinePlaylistDao, viewModelScope, settingsManager)
    val searchManager = SearchManager(onlineRepository, viewModelScope) {
        val cached = _allLocalTracks.value
        if (cached.isNotEmpty()) cached
        else {
            val state = _uiState.value
            if (state is PlayerUiState.Success) state.tracks else emptyList()
        }
    }
    val downloadManager = DownloadManager(
        onlineRepository = onlineRepository,
        getDownloadFolder = { settingsManager.downloadFolder.value },
        getCurrentTrack = {
            val id = _playbackState.value.currentTrackId
            if (id != null) currentTracks.firstOrNull { it.id == id } else null
        },
        getSavedLyrics = { trackId -> getSavedCustomLyrics(trackId) },
        coroutineScope = viewModelScope
    )
    val playlistManager = PlaylistManager(
        playlistDao = playlistDao,
        onlinePlaylistDao = onlinePlaylistDao,
        onlineRepository = onlineRepository,
        sharedPreferences = sharedPreferences,
        coroutineScope = viewModelScope,
        markDirty = { backupManager.markDirty() },
        localTracksFlow = allLocalTracks,
        getLocalTracks = { getOrFetchLocalTracks() }
    )
    val youtubeAuthManager = com.akshay.musicplayer.ui.viewmodel.managers.YouTubeAuthManager(
        context = com.akshay.musicplayer.AppContainer.getContext(),
        onlineRepo = onlineRepository,
        coroutineScope = viewModelScope
    )
    val spotifyImportManager = SpotifyImportManager(
        spotifyRepo = SpotifyImportRepository(),
        onlineRepo = onlineRepository,
        onlinePlaylistDao = onlinePlaylistDao,
        coroutineScope = viewModelScope,
        markDirty = { backupManager.markDirty() },
        prefs = sharedPreferences,
        onYouTubeRefresh = { youtubeAuthManager.refreshLibrary() }
    )
    val updateManager = com.akshay.musicplayer.ui.viewmodel.managers.UpdateManager(viewModelScope)

    val isYouTubeLoggedIn = youtubeAuthManager.isLoggedIn
    val youtubeUserName = youtubeAuthManager.userName
    val youtubeUserHandle = youtubeAuthManager.userHandle
    val youtubeUserAvatar = youtubeAuthManager.userAvatar
    val youtubeSavedAccounts = youtubeAuthManager.savedAccounts
    val youtubeLikedSongs = youtubeAuthManager.likedSongs
    val youtubeUserPlaylists = youtubeAuthManager.userPlaylists
    val isLoadingYouTubeLibrary = youtubeAuthManager.isLoadingLibrary

    fun saveYouTubeCookies(cookieString: String, name: String? = null, avatar: String? = null) = youtubeAuthManager.saveCookies(cookieString, name, avatar)
    fun switchYouTubeAccount(accountId: String) = youtubeAuthManager.switchAccount(accountId)
    fun removeYouTubeAccount(accountId: String) = youtubeAuthManager.removeAccount(accountId)
    fun logoutYouTube() = youtubeAuthManager.logout()
    fun refreshYouTubeLibrary() = youtubeAuthManager.refreshLibrary()
    fun toggleYouTubeLike(track: TrackEntity, isLiked: Boolean) = youtubeAuthManager.toggleLikeSong(track, isLiked)

    private val _exploreShelves = kotlinx.coroutines.flow.MutableStateFlow<List<com.akshay.musicplayer.data.remote.innertube.InnerTubeShelf>>(emptyList())
    val exploreShelves: kotlinx.coroutines.flow.StateFlow<List<com.akshay.musicplayer.data.remote.innertube.InnerTubeShelf>> = _exploreShelves

    private val _chartsShelves = kotlinx.coroutines.flow.MutableStateFlow<List<com.akshay.musicplayer.data.remote.innertube.InnerTubeShelf>>(emptyList())
    val chartsShelves: kotlinx.coroutines.flow.StateFlow<List<com.akshay.musicplayer.data.remote.innertube.InnerTubeShelf>> = _chartsShelves

    private val _selectedMoodCategory = kotlinx.coroutines.flow.MutableStateFlow<String>("All")
    val selectedMoodCategory: kotlinx.coroutines.flow.StateFlow<String> = _selectedMoodCategory

    private val _isExploreLoading = kotlinx.coroutines.flow.MutableStateFlow<Boolean>(false)
    val isExploreLoading: kotlinx.coroutines.flow.StateFlow<Boolean> = _isExploreLoading

    fun selectMoodCategory(mood: String) {
        if (_selectedMoodCategory.value == mood) return
        _selectedMoodCategory.value = mood
        loadExploreAndCharts(mood = mood, force = true)
    }

    fun loadExploreAndCharts(mood: String = _selectedMoodCategory.value, force: Boolean = false) {
        if (!force && _exploreShelves.value.isNotEmpty() && _selectedMoodCategory.value == mood) {
            Log.d("MUESO_EXPLORE", "loadExploreAndCharts skipped (already loaded for $mood)")
            return
        }
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            _isExploreLoading.value = true
            try {
                val isAuthed = youtubeAuthManager.isLoggedIn.value
                Log.d("MUESO_EXPLORE", "loadExploreAndCharts called (mood: $mood, isAuthed: $isAuthed, force: $force)")
                val explore = if (mood == "All") {
                    if (isAuthed) {
                        onlineRepository.innerTube.getHomeFeedShelves()
                    } else {
                        onlineRepository.fetchExploreShelves()
                    }
                } else {
                    onlineRepository.fetchMoodShelves(mood)
                }
                _exploreShelves.value = explore
                if (mood == "All") {
                    val charts = onlineRepository.fetchChartsShelves()
                    _chartsShelves.value = charts
                } else {
                    _chartsShelves.value = emptyList()
                }
                Log.d("MUESO_EXPLORE", "Loaded explore shelves (${explore.size}): ${explore.map { it.title }}")
            } catch (e: Exception) {
                Log.e("MUESO_EXPLORE", "Failed to load explore and charts", e)
            } finally {
                _isExploreLoading.value = false
            }
        }
    }

    val isCheckingUpdate = updateManager.isChecking
    val updateInfo = updateManager.updateInfo
    val updateDownloadProgress = updateManager.downloadProgress
    val updateStatusMessage = updateManager.statusMessage
    val isUpdateDownloaded = updateManager.isUpdateDownloaded

    val isCheckingPreBuild = updateManager.isCheckingPreBuild
    val preBuildUpdateInfo = updateManager.preBuildUpdateInfo
    val preBuildDownloadProgress = updateManager.preBuildDownloadProgress
    val preBuildStatusMessage = updateManager.preBuildStatusMessage
    val isPreBuildDownloaded = updateManager.isPreBuildDownloaded

    fun checkForUpdates(context: android.content.Context, showToast: Boolean = false) = updateManager.checkForUpdates(context, showToast)
    fun downloadUpdate(context: android.content.Context) = updateManager.downloadApk(context)
    fun installDownloadedUpdate(context: android.content.Context) = updateManager.installDownloadedApk(context)
    fun downloadAndInstallUpdate(context: android.content.Context) = updateManager.downloadAndInstallApk(context)
    fun handleUpdateAction(context: android.content.Context) = updateManager.handleUpdateAction(context)

    fun checkPreBuildRelease(context: android.content.Context, showToast: Boolean = false) = updateManager.checkPreBuildRelease(context, showToast)
    fun downloadPreBuildRelease(context: android.content.Context) = updateManager.downloadPreBuildRelease(context)
    fun installPreBuildApk(context: android.content.Context) = updateManager.installPreBuildApk(context)
    fun handlePreBuildAction(context: android.content.Context) = updateManager.handlePreBuildAction(context)
    fun installPreBuildRelease(context: android.content.Context) = updateManager.installPreBuildRelease(context)
    fun resetUpdateState() = updateManager.resetUpdateState()
    fun checkAndResumePendingInstall(context: android.content.Context) = updateManager.checkAndResumePendingInstall(context)

    val isDarkMode = settingsManager.isDarkMode
    val themeMode = settingsManager.themeMode
    val usePureBlack = settingsManager.usePureBlack
    val accentColorId = settingsManager.accentColorId
    val fontScaleOption = settingsManager.fontScaleOption
    val cornerRadiusOption = settingsManager.cornerRadiusOption
    val lyricsFontSizeOption = settingsManager.lyricsFontSizeOption
    val heroPlaylistId = settingsManager.heroPlaylistId
    val showOnLockscreen = settingsManager.showOnLockscreen
    val highRefreshRate = settingsManager.highRefreshRate
    val audioQuality = settingsManager.audioQuality
    val thumbnailQuality = settingsManager.thumbnailQuality
    val downloadQuality = settingsManager.downloadQuality
    val downloadFolder = settingsManager.downloadFolder
    val enableLyrics = settingsManager.enableLyrics
    val embedLyricsInDownload = settingsManager.embedLyricsInDownload
    val preferredLanguage = settingsManager.preferredLanguage
    val enableSponsorBlock = settingsManager.enableSponsorBlock
    val skipSponsor = settingsManager.skipSponsor
    val skipSelfPromo = settingsManager.skipSelfPromo
    val skipInteraction = settingsManager.skipInteraction
    val skipIntroOutro = settingsManager.skipIntroOutro
    val skipNonMusicOffTopic = settingsManager.skipNonMusicOffTopic

    // Audiophile & Lossless Settings
    val activeAudioFormat = mediaPlayerController.activeAudioFormat()
    val losslessStreamingEnabled = settingsManager.losslessStreamingEnabled
    val losslessServerUrl = settingsManager.losslessServerUrl
    val isStudioMasterClarityEnabled = settingsManager.isStudioMasterClarityEnabled
    val isBitPerfectEnabled = settingsManager.isBitPerfectEnabled
    val crossfadeEnabled = settingsManager.crossfadeEnabled
    val crossfadeSeconds = settingsManager.crossfadeSeconds
    val skipWaitSeconds = settingsManager.skipWaitSeconds
    val freeSkipPercent = settingsManager.freeSkipPercent

    fun setDarkMode(enabled: Boolean) = settingsManager.setDarkMode(enabled)
    fun setThemeMode(mode: String) = settingsManager.setThemeMode(mode)
    fun setUsePureBlack(enabled: Boolean) = settingsManager.setUsePureBlack(enabled)
    fun setAccentColorId(id: String) = settingsManager.setAccentColorId(id)
    fun setFontScaleOption(option: String) = settingsManager.setFontScaleOption(option)
    fun setCornerRadiusOption(option: String) = settingsManager.setCornerRadiusOption(option)
    fun setLyricsFontSizeOption(option: String) = settingsManager.setLyricsFontSizeOption(option)
    fun setHeroPlaylistId(id: String) = settingsManager.setHeroPlaylistId(id)
    fun setShowOnLockscreen(enabled: Boolean) = settingsManager.setShowOnLockscreen(enabled)
    fun setHighRefreshRate(enabled: Boolean) = settingsManager.setHighRefreshRate(enabled)
    fun setAudioQuality(quality: String) = settingsManager.setAudioQuality(quality)
    fun setThumbnailQuality(quality: String) = settingsManager.setThumbnailQuality(quality)
    fun setDownloadQuality(quality: String) = settingsManager.setDownloadQuality(quality)
    fun setDownloadFolder(folder: String) {
        settingsManager.setDownloadFolder(folder)
        loadLocalTracks(forceReload = true)
    }
    fun setEnableLyrics(enabled: Boolean) = settingsManager.setEnableLyrics(enabled)
    fun setEmbedLyricsInDownload(enabled: Boolean) = settingsManager.setEmbedLyricsInDownload(enabled)
    fun setPreferredLanguage(language: String) {
        settingsManager.setPreferredLanguage(language)
        playlistManager.clearCuratedCache()
    }
    fun setEnableSponsorBlock(enabled: Boolean) = settingsManager.setEnableSponsorBlock(enabled)
    fun setSkipSponsor(enabled: Boolean) = settingsManager.setSkipSponsor(enabled)
    fun setSkipSelfPromo(enabled: Boolean) = settingsManager.setSkipSelfPromo(enabled)
    fun setSkipInteraction(enabled: Boolean) = settingsManager.setSkipInteraction(enabled)
    fun setSkipIntroOutro(enabled: Boolean) = settingsManager.setSkipIntroOutro(enabled)
    fun setSkipNonMusicOffTopic(enabled: Boolean) = settingsManager.setSkipNonMusicOffTopic(enabled)
    private fun syncAccountSoon() =
        com.akshay.musicplayer.data.account.AccountRepository.get(com.akshay.musicplayer.AppContainer.getContext()).syncSoon()

    fun addBlacklistRule(rule: BlacklistRule) {
        blacklistManager.addRule(rule)
        syncAccountSoon()
    }
    fun removeBlacklistRule(ruleId: String) {
        blacklistManager.removeRule(ruleId)
        syncAccountSoon()
    }
    suspend fun searchBlacklistSongs(query: String): List<TrackEntity> {
        val cleanedQuery = query.trim()
        if (cleanedQuery.length < 2) return emptyList()
        return onlineRepository.searchOnlineTracks(cleanedQuery)
            .let { OnlineMusicRepository.rankTracks(it, cleanedQuery) }
            .distinctBy { it.id }
            .take(12)
    }

    val audioEffectsController = com.akshay.musicplayer.media.player.AudioEffectsController.getInstance(com.akshay.musicplayer.AppContainer.getContext())

    fun setLosslessStreamingEnabled(enabled: Boolean) = settingsManager.setLosslessStreamingEnabled(enabled)
    fun setLosslessServerUrl(url: String) = settingsManager.setLosslessServerUrl(url)
    fun setStudioMasterClarityEnabled(enabled: Boolean) {
        settingsManager.setStudioMasterClarityEnabled(enabled)
        audioEffectsController.setClarityEnabled(enabled)
    }
    fun setBitPerfectEnabled(enabled: Boolean) {
        settingsManager.setBitPerfectEnabled(enabled)
        audioEffectsController.setBitPerfectEnabled(enabled)
    }
    fun setCrossfadeEnabled(enabled: Boolean) = settingsManager.setCrossfadeEnabled(enabled)
    fun setCrossfadeSeconds(seconds: Int) = settingsManager.setCrossfadeSeconds(seconds)
    fun setSkipWaitSeconds(seconds: Int) = settingsManager.setSkipWaitSeconds(seconds)
    fun setFreeSkipPercent(percent: Int) = settingsManager.setFreeSkipPercent(percent)

    val searchQuery = searchManager.searchQuery
    val searchCategory = searchManager.searchCategory
    val isSearchingOnline = searchManager.isSearchingOnline
    val searchResults = searchManager.searchResults
    val artistResults = searchManager.artistResults
    val playlistResults = searchManager.playlistResults
    fun setSearchQuery(query: String) = searchManager.setSearchQuery(query)
    fun setSearchCategory(category: String) = searchManager.setSearchCategory(category)
    fun getSearchResults() = searchManager.getSearchResults()

    private val _selectedArtistPage = MutableStateFlow<com.akshay.musicplayer.data.remote.innertube.InnerTubeArtistPage?>(null)
    val selectedArtistPage: StateFlow<com.akshay.musicplayer.data.remote.innertube.InnerTubeArtistPage?> = _selectedArtistPage.asStateFlow()

    private val _isLoadingArtistPage = MutableStateFlow(false)
    val isLoadingArtistPage: StateFlow<Boolean> = _isLoadingArtistPage.asStateFlow()

    private var loadArtistJob: Job? = null

    fun openArtist(browseId: String, initialName: String? = null, initialThumb: String? = null) {
        loadArtistJob?.cancel()
        _isLoadingArtistPage.value = true
        _selectedArtistPage.value = com.akshay.musicplayer.data.remote.innertube.InnerTubeArtistPage(
            id = browseId,
            name = initialName ?: "Loading...",
            thumbnailUrl = initialThumb,
            bannerUrl = initialThumb
        )
        loadArtistJob = viewModelScope.launch {
            try {
                val page = onlineRepository.fetchArtistPage(browseId)
                if (page != null) {
                    _selectedArtistPage.value = page
                }
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                Log.e("PlayerViewModel", "Error loading artist $browseId", e)
            } finally {
                _isLoadingArtistPage.value = false
            }
        }
    }

    fun openArtistByName(artistName: String) {
        val cleanName = artistName.trim().removeSuffix(" - Topic")
        if (cleanName.isBlank()) return
        loadArtistJob?.cancel()
        _isLoadingArtistPage.value = true
        _selectedArtistPage.value = null
        loadArtistJob = viewModelScope.launch {
            try {
                // 1. Search online artists by cleanName
                var artists = onlineRepository.searchArtists(cleanName)
                var matchedArtist = artists.firstOrNull { it.name.equals(cleanName, ignoreCase = true) }
                    ?: artists.firstOrNull { it.name.contains(cleanName, ignoreCase = true) }
                    ?: artists.firstOrNull()

                // 2. If not found, try extracting primary artist before comma, &, feat, ft
                val primaryArtist = cleanName.split(Regex("[,&]|\\bfeat\\.?\\b|\\bft\\.?\\b", RegexOption.IGNORE_CASE)).firstOrNull()?.trim() ?: cleanName
                if (matchedArtist == null && primaryArtist.isNotBlank() && !primaryArtist.equals(cleanName, ignoreCase = true)) {
                    artists = onlineRepository.searchArtists(primaryArtist)
                    matchedArtist = artists.firstOrNull { it.name.equals(primaryArtist, ignoreCase = true) }
                        ?: artists.firstOrNull { it.name.contains(primaryArtist, ignoreCase = true) }
                        ?: artists.firstOrNull()
                }

                if (matchedArtist != null && matchedArtist.id.isNotBlank()) {
                    val page = onlineRepository.fetchArtistPage(matchedArtist.id)
                    if (page != null) {
                        _selectedArtistPage.value = page
                    } else {
                        _selectedArtistPage.value = com.akshay.musicplayer.data.remote.innertube.InnerTubeArtistPage(
                            id = matchedArtist.id,
                            name = matchedArtist.name,
                            thumbnailUrl = matchedArtist.thumbnailUrl,
                            bannerUrl = matchedArtist.thumbnailUrl
                        )
                    }
                } else {
                    val targetQuery = if (primaryArtist.isNotBlank()) primaryArtist else cleanName
                    val tracks = onlineRepository.searchOnlineTracks(targetQuery)
                    val firstTrack = tracks.firstOrNull()
                    _selectedArtistPage.value = com.akshay.musicplayer.data.remote.innertube.InnerTubeArtistPage(
                        id = "",
                        name = targetQuery,
                        thumbnailUrl = firstTrack?.artworkUrl,
                        bannerUrl = firstTrack?.artworkUrl,
                        topSongs = tracks.map { track ->
                            com.akshay.musicplayer.data.remote.innertube.InnerTubeTrack(
                                videoId = onlineRepository.extractVideoId(track),
                                title = track.title,
                                artist = track.artist,
                                durationSec = (track.duration / 1000).toInt(),
                                artworkUrl = track.artworkUrl ?: ""
                            )
                        }
                    )
                }
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                Log.e("PlayerViewModel", "Error resolving artist '$cleanName'", e)
                val targetQuery = cleanName.split(Regex("[,&]|\\bfeat\\.?\\b|\\bft\\.?\\b", RegexOption.IGNORE_CASE)).firstOrNull()?.trim() ?: cleanName
                val fallbackTracks = try {
                    onlineRepository.searchOnlineTracks(targetQuery)
                } catch (ce: CancellationException) {
                    throw ce
                } catch (_: Exception) {
                    emptyList()
                }
                if (!isActive) return@launch
                _selectedArtistPage.value = com.akshay.musicplayer.data.remote.innertube.InnerTubeArtistPage(
                    id = "",
                    name = targetQuery,
                    thumbnailUrl = fallbackTracks.firstOrNull()?.artworkUrl,
                    bannerUrl = fallbackTracks.firstOrNull()?.artworkUrl,
                    topSongs = fallbackTracks.map { track ->
                        com.akshay.musicplayer.data.remote.innertube.InnerTubeTrack(
                            videoId = onlineRepository.extractVideoId(track),
                            title = track.title,
                            artist = track.artist,
                            durationSec = (track.duration / 1000).toInt(),
                            artworkUrl = track.artworkUrl ?: ""
                        )
                    }
                )
            } finally {
                _isLoadingArtistPage.value = false
            }
        }
    }

    fun closeArtist() {
        loadArtistJob?.cancel()
        _selectedArtistPage.value = null
        _isLoadingArtistPage.value = false
    }

    fun playArtistRadio(artistPage: com.akshay.musicplayer.data.remote.innertube.InnerTubeArtistPage) {
        viewModelScope.launch {
            if (!artistPage.radioVideoId.isNullOrBlank()) {
                val track = com.akshay.musicplayer.data.remote.innertube.InnerTubeTrack(
                    videoId = artistPage.radioVideoId,
                    title = "${artistPage.name} Radio",
                    artist = artistPage.name,
                    album = "YouTube Music",
                    durationSec = 0,
                    artworkUrl = artistPage.thumbnailUrl
                ).toTrackEntity()
                playTrack(track)
            } else if (artistPage.topSongs.isNotEmpty()) {
                playOnlinePlaylist(artistPage.topSongs.map { it.toTrackEntity() }.shuffled(), 0)
            }
        }
    }

    fun playArtistTopSongs(songs: List<com.akshay.musicplayer.data.remote.innertube.InnerTubeTrack>, startIndex: Int = 0, shuffle: Boolean = false) {
        val entities = songs.map { it.toTrackEntity() }
        if (entities.isNotEmpty()) {
            if (shuffle) {
                playOnlinePlaylist(entities.shuffled(), 0)
            } else {
                playOnlinePlaylist(entities, startIndex.coerceIn(0, entities.size - 1))
            }
        }
    }


    val hasUnbackedUpChanges = backupManager.hasUnbackedUpChanges
    val lastBackupTimestamp = backupManager.lastBackupTimestamp
    val lastBackupSizeBytes = backupManager.lastBackupSizeBytes
    val isBackupInProgress = backupManager.isBackupInProgress
    val isRestoreInProgress = backupManager.isRestoreInProgress
    val googleAccountEmail = backupManager.googleAccountEmail
    val googleAccount = backupManager.googleAccount
    fun markDirty() = backupManager.markDirty()
    fun initGoogleDriveAccount(context: android.content.Context) = backupManager.initGoogleDriveAccount(context)
    fun setGoogleAccount(account: com.google.android.gms.auth.api.signin.GoogleSignInAccount?) = backupManager.setGoogleAccount(account)
    fun connectAndBackupGoogleAccount(context: android.content.Context, email: String, onResult: (Boolean, String) -> Unit) = backupManager.connectAndBackupGoogleAccount(context, email, onResult)
    fun performDriveBackup(context: android.content.Context, onResult: (Boolean, String) -> Unit = { _, _ -> }) = backupManager.performDriveBackup(context, onResult)
    fun performDriveRestore(context: android.content.Context, onResult: (Boolean, String) -> Unit = { _, _ -> }) = backupManager.performDriveRestore(context, onResult)
    fun signOutGoogle(context: android.content.Context) = backupManager.signOutGoogle(context)

    val downloadStates = downloadManager.downloadStates
    fun downloadOnlineTrack(context: android.content.Context, track: com.akshay.musicplayer.domain.models.TrackEntity) = downloadManager.downloadOnlineTrack(context, track)
    fun cancelDownload(trackId: Long) = downloadManager.cancelDownload(trackId)

    val playlists = playlistManager.playlists
    val onlinePlaylists = playlistManager.onlinePlaylists
    fun createPlaylist(name: String, onCreated: ((Long) -> Unit)? = null) = playlistManager.createPlaylist(name, onCreated)
    fun deletePlaylist(playlistId: Long) = playlistManager.deletePlaylist(playlistId)
    fun renamePlaylist(playlistId: Long, newName: String) = playlistManager.renamePlaylist(playlistId, newName)
    fun setPlaylistPinned(playlistId: Long, isPinned: Boolean) = playlistManager.setPlaylistPinned(playlistId, isPinned)
    fun reorderPlaylists(orderedIds: List<Long>) = playlistManager.reorderPlaylists(orderedIds)
    fun reorderOnlinePlaylists(orderedIds: List<Long>) = playlistManager.reorderOnlinePlaylists(orderedIds)
    fun addTrackToPlaylist(playlistId: Long, trackId: Long) = playlistManager.addTrackToPlaylist(playlistId, trackId)
    fun addTracksToPlaylist(playlistId: Long, trackIds: List<Long>) = playlistManager.addTracksToPlaylist(playlistId, trackIds)
    fun removeTrackFromPlaylist(playlistId: Long, trackId: Long) = playlistManager.removeTrackFromPlaylist(playlistId, trackId)
    fun moveTrackInPlaylist(playlistId: Long, fromIndex: Int, toIndex: Int) = playlistManager.moveTrackInPlaylist(playlistId, fromIndex, toIndex)
    fun getPlaylistTracks(playlistId: Long) = playlistManager.getPlaylistTracks(playlistId)
    fun getPlaylistTrackAddedDates(playlistId: Long) = playlistManager.getPlaylistTrackAddedDates(playlistId)
    fun getOnlinePlaylistTrackAddedDates(playlistId: Long) = playlistManager.getOnlinePlaylistTrackAddedDates(playlistId)
    fun touchPlaylist(playlistId: Long) = playlistManager.touchPlaylist(playlistId)
    fun touchOnlinePlaylist(playlistId: Long) = playlistManager.touchOnlinePlaylist(playlistId)
    fun createOnlinePlaylist(name: String, description: String? = null, onCreated: ((Long) -> Unit)? = null) = playlistManager.createOnlinePlaylist(name, description, onCreated)
    fun deleteOnlinePlaylist(playlistId: Long) = playlistManager.deleteOnlinePlaylist(playlistId)
    fun renameOnlinePlaylist(playlistId: Long, newName: String) = playlistManager.renameOnlinePlaylist(playlistId, newName)
    fun setOnlinePlaylistPinned(playlistId: Long, isPinned: Boolean) = playlistManager.setOnlinePlaylistPinned(playlistId, isPinned)
    fun addTrackToOnlinePlaylist(playlistId: Long, track: com.akshay.musicplayer.domain.models.TrackEntity) = playlistManager.addTrackToOnlinePlaylist(playlistId, track)
    fun addTracksToOnlinePlaylist(playlistId: Long, tracks: List<com.akshay.musicplayer.domain.models.TrackEntity>) = playlistManager.addTracksToOnlinePlaylist(playlistId, tracks)
    fun removeTrackFromOnlinePlaylist(playlistId: Long, trackId: Long) = playlistManager.removeTrackFromOnlinePlaylist(playlistId, trackId)
    fun moveTrackInOnlinePlaylist(playlistId: Long, fromIndex: Int, toIndex: Int) = playlistManager.moveTrackInOnlinePlaylist(playlistId, fromIndex, toIndex)
    fun getOnlinePlaylistTracks(playlistId: Long) = playlistManager.getOnlinePlaylistTracks(playlistId)
    fun forgetYouTubePlaylistTracks(playlistId: String) = playlistManager.forgetYouTubePlaylistTracks(playlistId)
    suspend fun getCuratedPlaylistTracks(query: String) = playlistManager.getCuratedPlaylistTracks(query)
    fun getPlaylistDescription(playlistId: String): String? = onlineRepository.getPlaylistDescription(playlistId)
    suspend fun fetchPlaylistDescription(playlistId: String): String? = onlineRepository.fetchPlaylistDescription(playlistId)
    fun updateOnlinePlaylistDetails(playlistId: Long, name: String, description: String) = playlistManager.updateOnlinePlaylistDetails(playlistId, name, description)
    fun refreshAllPlaylistArtworks() = playlistManager.refreshAllPlaylistArtworks()
    suspend fun exportPlaylistsToJson(context: android.content.Context) = playlistManager.exportPlaylistsToJson(context)
    suspend fun importPlaylistsFromJson(context: android.content.Context, jsonString: String) = playlistManager.importPlaylistsFromJson(context, jsonString)
    fun addTrackToYouTubePlaylist(playlist: com.akshay.musicplayer.data.remote.innertube.InnerTubePlaylist, track: com.akshay.musicplayer.domain.models.TrackEntity, onResult: (Boolean) -> Unit = {}) =
        youtubeAuthManager.addTrackToYouTubePlaylist(playlist, track, onResult)
    fun createYouTubePlaylist(title: String, description: String = "", onResult: (String?) -> Unit = {}) =
        youtubeAuthManager.createYouTubePlaylist(title, description, onResult)
    fun editYouTubePlaylistDetails(playlistId: String, newName: String, newDescription: String = "", onResult: (Boolean) -> Unit = {}) =
        youtubeAuthManager.editYouTubePlaylistDetails(playlistId, newName, newDescription, onResult)
    fun renameYouTubePlaylist(playlistId: String, newName: String, onResult: (Boolean) -> Unit = {}) =
        youtubeAuthManager.renameYouTubePlaylist(playlistId, newName, onResult)
    fun deleteYouTubePlaylist(playlistId: String, onResult: (Boolean) -> Unit = {}) =
        youtubeAuthManager.deleteYouTubePlaylist(playlistId, onResult)
    fun removeTrackFromYouTubePlaylist(playlistId: String, videoId: String, onResult: (Boolean) -> Unit = {}) =
        youtubeAuthManager.removeTrackFromYouTubePlaylist(playlistId, videoId, onResult)

    // Spotify Import delegates

    val spotifyImportState = spotifyImportManager.importState
    val spotifyPlaylistData = spotifyImportManager.spotifyPlaylistData
    val spotifyMatchResults = spotifyImportManager.matchResults
    val spotifyMatchProgress = spotifyImportManager.matchProgress
    val spotifyErrorMessage = spotifyImportManager.errorMessage
    val spotifyCreatedDestination = spotifyImportManager.createdDestination
    val spotifyBulkImportProgress = spotifyImportManager.bulkImportProgress
    val spotifySyncTargetPlaylistName = spotifyImportManager.syncTargetPlaylistName
    val spotifyIsSyncMode: Boolean get() = spotifyImportManager.isSyncMode

    fun fetchSpotifyPlaylist(context: android.content.Context, url: String) = spotifyImportManager.fetchAndMatch(context, url)
    fun importSpotifyPlaylistsFromJson(context: android.content.Context, uri: android.net.Uri) =
        spotifyImportManager.importPlaylistsFromJson(context, uri)
    fun cancelSpotifyBulkImport() = spotifyImportManager.cancelBulkImport()
    val spotifyMetadataRefresh = spotifyImportManager.metadataRefresh
    fun refreshSpotifyPlaylistsFromJson(context: android.content.Context, uri: android.net.Uri) =
        spotifyImportManager.refreshImportedPlaylistsFromJson(context, uri)
    fun clearSpotifyMetadataRefreshMessage() = spotifyImportManager.clearMetadataRefreshMessage()
    val spotifyClientId = spotifyImportManager.spotifyClientId
    fun startSpotifyLogin(context: android.content.Context, clientId: String) = spotifyImportManager.startSpotifyLogin(context, clientId)
    fun handleSpotifyLoginCallback(context: android.content.Context, uri: android.net.Uri) = spotifyImportManager.handleSpotifyLoginCallback(context, uri)
    fun syncSpotifyPlaylist(
        context: android.content.Context,
        playlistId: Long,
        playlistName: String,
        spotifyUrl: String,
        onChecking: () -> Unit = {},
        onNoNewTracks: () -> Unit = {},
        onNewTracksFound: (Int) -> Unit = {},
        onError: (String) -> Unit = {}
    ) = spotifyImportManager.syncPlaylist(
        context = context,
        playlistId = playlistId,
        playlistName = playlistName,
        spotifyUrl = spotifyUrl,
        onChecking = onChecking,
        onNoNewTracks = onNoNewTracks,
        onNewTracksFound = onNewTracksFound,
        onError = onError
    )
    fun appendSpotifySyncTracks(onComplete: (Int) -> Unit = {}) = spotifyImportManager.appendSyncTracksToPlaylist(onComplete)
    fun updateOnlinePlaylistSpotifyUrl(playlistId: Long, spotifyUrl: String?) =
        playlistManager.updateOnlinePlaylistSpotifyUrl(playlistId, spotifyUrl)

    fun retrySpotifyMatch(index: Int, query: String) = spotifyImportManager.retryMatch(index, query)
    fun selectSpotifyMatch(index: Int, track: com.akshay.musicplayer.domain.models.TrackEntity) = spotifyImportManager.selectMatch(index, track)
    fun toggleSpotifyAlternatives(index: Int) = spotifyImportManager.toggleAlternatives(index)
    fun toggleSpotifyTrackSelection(index: Int) = spotifyImportManager.toggleTrackSelection(index)
    fun selectAllSpotifyTracks(selected: Boolean) = spotifyImportManager.selectAllTracks(selected)
    fun createSpotifyPlaylist() = spotifyImportManager.createPlaylist()
    fun createSpotifyYouTubePlaylist(onComplete: (Boolean) -> Unit = {}) = spotifyImportManager.createYouTubePlaylist(onComplete)
    fun resetSpotifyImport() {
        stopSpotifyPreview()
        spotifyImportManager.reset()
    }

    private var previewPlayer: com.akshay.musicplayer.ui.viewmodel.managers.SpotifyPreviewPlayer? = null

    private val _previewingTrackId = MutableStateFlow<Long?>(null)
    val previewingTrackId: StateFlow<Long?> = _previewingTrackId.asStateFlow()

    private val _isPreviewLoading = MutableStateFlow(false)
    val isPreviewLoading: StateFlow<Boolean> = _isPreviewLoading.asStateFlow()

    private val _isPreviewPlaying = MutableStateFlow(false)
    val isPreviewPlaying: StateFlow<Boolean> = _isPreviewPlaying.asStateFlow()

    private var previewJobs: List<Job> = emptyList()

    fun toggleSpotifyPreview(context: android.content.Context, track: TrackEntity) {
        val player = previewPlayer ?: com.akshay.musicplayer.ui.viewmodel.managers.SpotifyPreviewPlayer(
            context.applicationContext,
            onlineRepository,
            viewModelScope
        ).also {
            previewPlayer = it
            previewJobs.forEach { j -> j.cancel() }
            previewJobs = listOf(
                viewModelScope.launch { it.previewTrackId.collect { id -> _previewingTrackId.value = id } },
                viewModelScope.launch { it.isLoading.collect { loading -> _isPreviewLoading.value = loading } },
                viewModelScope.launch { it.isPlaying.collect { playing -> _isPreviewPlaying.value = playing } }
            )
        }
        player.togglePreview(track)
    }

    fun stopSpotifyPreview() {
        previewPlayer?.stop()
        _previewingTrackId.value = null
        _isPreviewLoading.value = false
        _isPreviewPlaying.value = false
    }

    override fun onCleared() {
        super.onCleared()
        com.akshay.musicplayer.media.service.MediaSessionBridge.onUserNextRequested = null
        com.akshay.musicplayer.media.service.MediaSessionBridge.onUserPreviousRequested = null
        com.akshay.musicplayer.media.service.MediaSessionBridge.onSkipRefused = null
        previewJobs.forEach { j -> j.cancel() }
        previewPlayer?.release()
        previewPlayer = null
    }


    private val _uiState = MutableStateFlow<PlayerUiState>(PlayerUiState.Loading)
    val uiState: StateFlow<PlayerUiState> = _uiState.asStateFlow()

    private val _onlineUiState = MutableStateFlow<PlayerUiState>(PlayerUiState.Loading)
    val onlineUiState: StateFlow<PlayerUiState> = _onlineUiState.asStateFlow()

    private val _playbackState = MutableStateFlow(PlaybackState())
    val playbackState: StateFlow<PlaybackState> = _playbackState.asStateFlow()

    private val _offlineLibraryTab = MutableStateFlow(sharedPreferences.getInt("offline_library_tab", 0))
    val offlineLibraryTab: StateFlow<Int> = _offlineLibraryTab.asStateFlow()

    // Repeat mode: 0 = off, 1 = all, 2 = one
    private val _repeatMode = MutableStateFlow(Player.REPEAT_MODE_OFF)
    val repeatMode: StateFlow<Int> = _repeatMode.asStateFlow()

    // Shuffle mode state
    // Remembered across playlists and app restarts until the user turns it off.
    private val _isShuffleModeEnabled = MutableStateFlow(sharedPreferences.getBoolean(KEY_SHUFFLE_ENABLED, false))
    val isShuffleModeEnabled: StateFlow<Boolean> = _isShuffleModeEnabled.asStateFlow()

    // Sleep timer state
    private val _activeSleepMode = MutableStateFlow<SleepTimerMode?>(null)
    val activeSleepMode: StateFlow<SleepTimerMode?> = _activeSleepMode.asStateFlow()

    private val _sleepTimerMinutesLeft = MutableStateFlow<Int?>(null)
    val sleepTimerMinutesLeft: StateFlow<Int?> = _sleepTimerMinutesLeft.asStateFlow()

    private val _sleepAfterSongId = MutableStateFlow<Long?>(null)
    val sleepAfterSongId: StateFlow<Long?> = _sleepAfterSongId.asStateFlow()

    private var sleepTimerJob: Job? = null
    private var previousTrackId: Long? = null

    // Sleep timer sheet visibility
    private val _showSleepTimerSheet = MutableStateFlow(false)
    val showSleepTimerSheet: StateFlow<Boolean> = _showSleepTimerSheet.asStateFlow()

    // Queue sheet visibility
    private val _showQueueSheet = MutableStateFlow(false)
    val showQueueSheet: StateFlow<Boolean> = _showQueueSheet.asStateFlow()

    private val _activeQueue = MutableStateFlow<List<TrackEntity>>(emptyList())
    val activeQueue: StateFlow<List<TrackEntity>> = _activeQueue.asStateFlow()

    private val lyricsCache = java.util.concurrent.ConcurrentHashMap<Long, LyricsData>()

    private var currentTracks: List<TrackEntity> = emptyList()
        set(value) {
            val preserved = value.map { track ->
                val cached = lyricsCache[track.id] ?: getLyricsFromCache(track.id)?.also { lyricsCache[track.id] = it }
                if (track.lyrics == null && cached != null) {
                    track.copy(lyrics = cached)
                } else {
                    if (track.lyrics != null) {
                        lyricsCache[track.id] = track.lyrics
                    }
                    track
                }
            }
            field = preserved
            _activeQueue.value = preserved
        }

    val currentTrackIndexState: StateFlow<Int> = combine(_playbackState, _activeQueue) { state, queue ->
        // Prioritize pending requested track during async track handover to prevent UI snapback
        val requestedId = lastRequestedTrackId
        if (requestedId != null) {
            val pendingIndex = queue.indexOfFirst { it.id == requestedId }.takeIf { it >= 0 }
            if (pendingIndex != null) {
                return@combine pendingIndex
            }
        }
        val currentTrackId = state.currentTrackId
        if (currentTrackId != null) {
            val index = queue.indexOfFirst { it.id == currentTrackId }.takeIf { it >= 0 }
            if (index != null) {
                return@combine index
            }
        }
        getRestoredTrackIndex()
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), getRestoredTrackIndex())

    val upcomingTrackCountState: StateFlow<Int> = combine(_playbackState, _activeQueue) { state, queue ->
        val currentId = state.currentTrackId
        if (currentId != null) {
            val currentIndex = queue.indexOfFirst { it.id == currentId }
            if (currentIndex >= 0) (queue.size - currentIndex - 1).coerceAtLeast(0) else 0
        } else {
            0
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 0)

    // Guard against re-entrant play calls during async IPC transitions
    var lastRequestedTrackId: Long? = null
        private set

    // Search

    private val _isPlaylistContext = MutableStateFlow(false)
    val isPlaylistContext: StateFlow<Boolean> = _isPlaylistContext.asStateFlow()

    private val _playlistTrackCount = MutableStateFlow(0)
    val playlistTrackCount: StateFlow<Int> = _playlistTrackCount.asStateFlow()

    /** "mueso_<id>" / "local_<id>" of the playlist the current queue was started from. */
    private val _activePlaylistKey = MutableStateFlow<String?>(null)
    val activePlaylistKey: StateFlow<String?> = _activePlaylistKey.asStateFlow()

    private val _currentPlayingPlaylist = MutableStateFlow<SelectedOnlinePlaylist?>(null)
    val currentPlayingPlaylist: StateFlow<SelectedOnlinePlaylist?> = _currentPlayingPlaylist.asStateFlow()

    private val _selectedOnlinePlaylist = MutableStateFlow<SelectedOnlinePlaylist?>(null)
    val selectedOnlinePlaylist: StateFlow<SelectedOnlinePlaylist?> = _selectedOnlinePlaylist.asStateFlow()

    private val _lyricsFetchStatus = MutableStateFlow<Map<Long, LyricsFetchStatus>>(emptyMap())
    val lyricsFetchStatus: StateFlow<Map<Long, LyricsFetchStatus>> = _lyricsFetchStatus.asStateFlow()

    private val _lyricsOffsetMs = MutableStateFlow(0L)
    val lyricsOffsetMs: StateFlow<Long> = _lyricsOffsetMs.asStateFlow()

    private val _isResolvingTrack = MutableStateFlow(false)
    val isResolvingTrack: StateFlow<Boolean> = _isResolvingTrack.asStateFlow()

    private val _resolvingTrackTitle = MutableStateFlow<String?>(null)
    val resolvingTrackTitle: StateFlow<String?> = _resolvingTrackTitle.asStateFlow()

    fun setSelectedOnlinePlaylist(pl: SelectedOnlinePlaylist?) {
        _selectedOnlinePlaylist.value = pl
    }

    fun closeSelectedOnlinePlaylist() {
        _selectedOnlinePlaylist.value = null
    }

    fun openAlbumForCurrentTrack(track: TrackEntity, onOpened: () -> Unit = {}) {
        val directAlbumId = track.albumBrowseId?.takeIf { it.isNotBlank() }
        if (directAlbumId != null) {
            val albumTitle = track.album.takeIf {
                !it.isNullOrBlank() && it != "<unknown>" && it != "YouTube Music" && it != "Music Video" && it != "Curated Playlist"
            } ?: "Album"
            _selectedOnlinePlaylist.value = SelectedOnlinePlaylist(
                id = directAlbumId,
                title = albumTitle,
                subtitle = track.artist,
                artworkUrl = track.artworkUrl
            )
            onOpened()
            return
        }

        val activePl = _currentPlayingPlaylist.value
        if (activePl != null) {
            _selectedOnlinePlaylist.value = activePl
            onOpened()
            return
        }

        val albumName = track.album.takeIf {
            !it.isNullOrBlank() && it != "<unknown>" && it != "YouTube Music" && it != "Music Video" && it != "Curated Playlist"
        } ?: return

        viewModelScope.launch {
            try {
                val query = "$albumName ${track.artist}".trim()
                val albums = onlineRepository.searchPlaylists(query, "EgWKAQIYAWoSEAQQCRADEAUQEBAKEBUQERAO")
                val matched = albums.firstOrNull { it.title.equals(albumName, ignoreCase = true) }
                    ?: albums.firstOrNull { it.title.contains(albumName, ignoreCase = true) }

                if (matched != null) {
                    _selectedOnlinePlaylist.value = SelectedOnlinePlaylist(
                        id = matched.id,
                        title = matched.title,
                        subtitle = matched.subtitle,
                        artworkUrl = matched.artworkUrl
                    )
                    onOpened()
                } else {
                    Log.w("MUESO_ALBUM", "No matching album found for query '$query' (album '$albumName')")
                }
            } catch (e: Exception) {
                Log.e("MUESO_ALBUM", "Failed to open album for track '${track.title}': ${e.message}")
            }
        }
    }

    /** Read the restored track index synchronously — used for initial pager page */
    fun getRestoredTrackIndex(): Int {
        val lastTrackId = sharedPreferences.getLong("last_track_id", -1L)
        if (lastTrackId == -1L) return 0
        
        val tracks = currentTracks ?: emptyList()
        if (tracks.isNotEmpty()) {
            return tracks.indexOfFirst { it.id == lastTrackId }.takeIf { it >= 0 } ?: 0
        }

        val isPlaylist = sharedPreferences.getBoolean("last_is_playlist_context", false)
        val queueJson = sharedPreferences.getString("last_playlist_queue_json", null)
        if (isPlaylist && !queueJson.isNullOrBlank()) {
            try {
                val jsonArr = org.json.JSONArray(queueJson)
                for (i in 0 until jsonArr.length()) {
                    val obj = jsonArr.getJSONObject(i)
                    if (obj.optLong("id", -1L) == lastTrackId) {
                        return i
                    }
                }
            } catch (_: Exception) {}
        }
        return 0
    }








    private fun initRestoredTrackPreview() {
        val lastTrackId = sharedPreferences.getLong("last_track_id", -1L)
        val isOnline = sharedPreferences.getBoolean("last_track_is_online", false)
        val lastPosition = sharedPreferences.getLong("last_position", 0L)
        Log.d("MUESO_RESTORE", "initRestoredTrackPreview: lastTrackId=$lastTrackId, isOnline=$isOnline, lastPosition=${lastPosition}ms")
        if (lastTrackId == -1L) return

        val isPlaylist = sharedPreferences.getBoolean("last_is_playlist_context", false)
        val savedCount = sharedPreferences.getInt("last_playlist_track_count", 0)
        val queueJson = sharedPreferences.getString("last_playlist_queue_json", null)

        if (isPlaylist && !queueJson.isNullOrBlank()) {
            try {
                val jsonArr = org.json.JSONArray(queueJson)
                val restoredPlaylistTracks = mutableListOf<TrackEntity>()
                for (i in 0 until jsonArr.length()) {
                    val obj = jsonArr.getJSONObject(i)
                    restoredPlaylistTracks.add(
                        TrackEntity(
                            id = obj.getLong("id"),
                            title = obj.getString("title"),
                            artist = obj.getString("artist"),
                            album = "Online Playlist Track",
                            duration = obj.getLong("duration"),
                            albumId = 0L,
                            filePath = obj.getString("filePath"),
                            artworkUrl = obj.optString("artworkUrl", "").takeIf { it.isNotBlank() }
                        )
                    )
                }

                if (restoredPlaylistTracks.isNotEmpty()) {
                    _isPlaylistContext.value = true
                    _playlistTrackCount.value = savedCount.coerceAtLeast(restoredPlaylistTracks.size)
                    val startIndex = restoredPlaylistTracks.indexOfFirst { it.id == lastTrackId }.coerceAtLeast(0)
                    val startTrack = restoredPlaylistTracks[startIndex]
                    val cachedLyrics = lyricsCache[startTrack.id] ?: getLyricsFromCache(startTrack.id) ?: getSavedCustomLyrics(startTrack.id)
                    if (cachedLyrics != null) {
                        lyricsCache[startTrack.id] = cachedLyrics
                        _lyricsFetchStatus.value = _lyricsFetchStatus.value + (startTrack.id to LyricsFetchStatus.FOUND)
                    }
                    currentTracks = restoredPlaylistTracks
                    _playbackState.value = PlaybackState(
                        isPlaying = false,
                        currentTrackId = startTrack.id,
                        currentPositionMs = lastPosition,
                        durationMs = startTrack.duration.coerceAtLeast(0L)
                    )
                    mediaPlayerController.restoreQueue(restoredPlaylistTracks, startIndex, lastPosition)
                    Log.d("MUESO_RESTORE", "initRestoredTrackPreview: Restored online playlist preview with ${restoredPlaylistTracks.size} tracks (hasLyrics=${cachedLyrics != null})")
                    return
                }
            } catch (e: Exception) {
                Log.w("MUESO_RESTORE", "Failed to synchronously restore preview queue from JSON cache", e)
            }
        }

        val title = sharedPreferences.getString("last_track_title", "") ?: ""
        val artist = sharedPreferences.getString("last_track_artist", "") ?: ""
        val album = sharedPreferences.getString("last_track_album", "Last Played") ?: "Last Played"
        var filePath = sharedPreferences.getString("last_track_filepath", "") ?: ""
        val artworkUrl = sharedPreferences.getString("last_track_artwork_url", null)
        val duration = sharedPreferences.getLong("last_track_duration", 0L)
        val albumId = sharedPreferences.getLong("last_track_album_id", 0L)

        // Sanitize stale googlevideo / direct http stream URLs from previous versions
        if (filePath.contains("googlevideo") || (filePath.startsWith("http") && !filePath.endsWith(".mp3"))) {
            val vid = if (!artworkUrl.isNullOrBlank() && artworkUrl.contains("/vi/")) {
                artworkUrl.substringAfter("/vi/").substringBefore("/")
            } else ""
            filePath = if (vid.isNotBlank()) "online:$vid" else "online:$title $artist"
            sharedPreferences.edit().putString("last_track_filepath", filePath).apply()
        }
        Log.d("MUESO_RESTORE", "initRestoredTrackPreview: Restoring single preview track: title='$title', artist='$artist', album='$album', albumId=$albumId, filePath='$filePath', artworkUrl='$artworkUrl', duration=${duration}ms")
        if (title.isNotBlank()) {
            val cachedLyrics = lyricsCache[lastTrackId] ?: getLyricsFromCache(lastTrackId) ?: getSavedCustomLyrics(lastTrackId)
            if (cachedLyrics != null) {
                lyricsCache[lastTrackId] = cachedLyrics
                _lyricsFetchStatus.value = _lyricsFetchStatus.value + (lastTrackId to LyricsFetchStatus.FOUND)
            }
            val previewTrack = TrackEntity(
                id = lastTrackId,
                title = title,
                artist = artist,
                album = album,
                duration = duration,
                albumId = albumId,
                filePath = filePath,
                artworkUrl = artworkUrl,
                lyrics = cachedLyrics
            )
            currentTracks = listOf(previewTrack)
            _playbackState.value = PlaybackState(
                isPlaying = false,
                currentTrackId = previewTrack.id,
                currentPositionMs = lastPosition,
                durationMs = duration.coerceAtLeast(0L)
            )
            mediaPlayerController.restoreQueue(listOf(previewTrack), 0, lastPosition)
            Log.d("MUESO_RESTORE", "initRestoredTrackPreview: currentTracks initialized with 1 preview track [${previewTrack.title}] (hasLyrics=${cachedLyrics != null})")
        }
    }
    

    init {
        initRestoredTrackPreview()
        loadLocalTracks()
        observePlaybackState()
        observeMediaEvents()
        observePlaylistRecency()
        com.akshay.musicplayer.media.service.MediaSessionBridge.onUserNextRequested = { playNextTrack() }
        com.akshay.musicplayer.media.service.MediaSessionBridge.onUserPreviousRequested = { playPreviousTrack() }
        com.akshay.musicplayer.media.service.MediaSessionBridge.onSkipRefused = { publishSkipRefusal() }
        youtubeAuthManager.onSessionChanged = {
            loadExploreAndCharts()
        }
        loadExploreAndCharts()
        NotificationHelper.onPlayDownloadedTrackRequested = { filePath ->
            playLocalTrackByPath(filePath)
        }
        com.akshay.musicplayer.data.remote.NetworkMonitor.addOnNetworkRestoredListener {
            viewModelScope.launch {
                handleNetworkRestored()
            }
        }
    }

    private suspend fun handleNetworkRestored() {
        Log.i("MUESO_NET", "PlayerViewModel: Network restored event received!")
        val curTrackId = _playbackState.value.currentTrackId
        val curIdx = if (curTrackId != null) currentTracks.indexOfFirst { it.id == curTrackId } else -1
        if (curIdx in currentTracks.indices) {
            val curTrack = currentTracks[curIdx]
            val isUnresolved = curTrack.filePath.startsWith("online:") &&
                    (curTrack.filePath.removePrefix("online:").contains(" ") || curTrack.filePath.removePrefix("online:").length != 11)
            if (isUnresolved) {
                Log.i("MUESO_NET", "Resolving current track '${curTrack.title}' following network recovery...")
                val resolved = resolveTrack(curTrack)
                withContext(Dispatchers.Main) {
                    val list = currentTracks.toMutableList()
                    if (curIdx in list.indices && list[curIdx].id == curTrack.id) {
                        list[curIdx] = resolved
                        currentTracks = list
                        mediaPlayerController.updateTrackInQueue(curIdx, resolved)
                        mediaPlayerController.retryPendingNetworkTrack()
                    }
                }
            } else if (mediaPlayerController.isWaitingForNetwork()) {
                withContext(Dispatchers.Main) {
                    mediaPlayerController.retryPendingNetworkTrack()
                }
            }
            // Also pre-resolve next track if needed
            val nextIdx = curIdx + 1
            if (nextIdx in currentTracks.indices) {
                warmNextTrack(nextIdx)
            }
        } else if (mediaPlayerController.isWaitingForNetwork()) {
            withContext(Dispatchers.Main) {
                mediaPlayerController.retryPendingNetworkTrack()
            }
        }
    }

    fun playLocalTrackByPath(filePath: String) {
        viewModelScope.launch {
            loadLocalTracks(forceReload = true)
            val currentState = _uiState.value
            if (currentState is PlayerUiState.Success) {
                val match = currentState.tracks.find { it.filePath == filePath }
                if (match != null) {
                    playTrack(match)
                }
            }
        }
    }













    fun playOnlinePlaylist(
        tracks: List<TrackEntity>,
        startIndex: Int = 0,
        playlistInfo: SelectedOnlinePlaylist? = null
    ): Boolean {
        if (tracks.isEmpty()) return false
        if (!playQueue(tracks, startIndex)) return false
        _currentPlayingPlaylist.value = playlistInfo
        return true
    }

    private suspend fun resolveTrack(original: TrackEntity): TrackEntity {
        val track = withPreferredVersion(original)
        val isOnline = track.filePath.startsWith("online:") || track.filePath.contains("googlevideo") || track.filePath.contains("youtube")
        if (!isOnline) {
            return track
        }

        var videoId = onlineRepository.extractVideoId(track)
        if (videoId.isBlank()) {
            val queryOrId = track.filePath.removePrefix("online:")
            videoId = if (queryOrId.length == 11 && !queryOrId.contains(" ") && !queryOrId.contains("/")) {
                queryOrId
            } else {
                val q = if (queryOrId.isBlank() || queryOrId.contains("googlevideo")) {
                    OnlineMusicRepository.cleanSearchQuery(track.title, track.artist)
                } else queryOrId
                val searchResults = try {
                    if (com.akshay.musicplayer.data.remote.NetworkMonitor.isConnected()) {
                        onlineRepository.searchOnlineTracks(q)
                    } else emptyList()
                } catch (e: Exception) {
                    Log.w("MUESO_SYNC", "resolveTrack search failed for '$q': ${e.message}")
                    emptyList()
                }
                val ranked = OnlineMusicRepository.rankTracks(searchResults, q)
                val best = OnlineMusicRepository.findBestTrackMatch(
                    candidates = ranked,
                    targetTitle = track.title,
                    targetArtist = track.artist,
                    targetDurationMs = track.duration
                ) ?: ranked.firstOrNull()
                best?.let { onlineRepository.extractVideoId(it) } ?: ""
            }
        }

        if (videoId.isNotBlank()) {
            onlineRepository.recordVideoId(track.id, videoId)
            val artwork = (onlineRepository.getHighResArtworkUrl(track.artworkUrl) ?: track.artworkUrl)
                ?.takeIf { it.isNotBlank() } ?: "https://i.ytimg.com/vi/$videoId/hq720.jpg"
            Log.d("MUESO_SYNC", "resolveTrack: setting clean online track path 'online:$videoId' for '${track.title}'")
            return track.copy(filePath = "online:$videoId", artworkUrl = artwork)
        }
        return track
    }

    private suspend fun reResolveTrackStream(track: TrackEntity): TrackEntity {
        var videoId = onlineRepository.extractVideoId(track)
        if (videoId.isBlank()) {
            val query = OnlineMusicRepository.cleanSearchQuery(track.title, track.artist)
            val searchResults = try {
                if (com.akshay.musicplayer.data.remote.NetworkMonitor.isConnected()) {
                    onlineRepository.searchOnlineTracks(query)
                } else emptyList()
            } catch (e: Exception) {
                Log.w("MUESO_SYNC", "reResolveTrackStream search failed for '$query': ${e.message}")
                emptyList()
            }
            val ranked = OnlineMusicRepository.rankTracks(searchResults, query)
            val best = OnlineMusicRepository.findBestTrackMatch(
                candidates = ranked,
                targetTitle = track.title,
                targetArtist = track.artist,
                targetDurationMs = track.duration
            ) ?: ranked.firstOrNull()
            videoId = best?.let { onlineRepository.extractVideoId(it) } ?: ""
        }
        if (videoId.isNotBlank()) {
            onlineRepository.recordVideoId(track.id, videoId)
            val artwork = (onlineRepository.getHighResArtworkUrl(track.artworkUrl) ?: track.artworkUrl)
                ?: "https://i.ytimg.com/vi/$videoId/hq720.jpg"
            return track.copy(filePath = "online:$videoId", artworkUrl = artwork)
        }
        return track
    }
    








    // ==========================================
    // CHOOSE VERSION
    // ==========================================

    private fun isOnlineTrack(track: TrackEntity): Boolean =
        track.filePath.startsWith("online:") || track.filePath.contains("googlevideo") || track.filePath.contains("youtube")

    /** Swaps an online track to the version the user remembered for that song, if any. */
    private fun withPreferredVersion(track: TrackEntity): TrackEntity {
        if (!isOnlineTrack(track)) return track
        val preferred = trackVersionStore.preferredVideoId(track) ?: return track
        if (track.filePath == "online:$preferred") return track
        val artwork = track.artworkUrl?.takeIf { it.isNotBlank() && !it.contains("/vi/") }
            ?: "https://i.ytimg.com/vi/$preferred/hq720.jpg"
        onlineRepository.recordVideoId(track.id, preferred)
        return track.copy(filePath = "online:$preferred", artworkUrl = artwork)
    }

    fun openVersionPicker(track: TrackEntity) {
        _versionPickerTrack.value = track
    }

    fun closeVersionPicker() {
        _versionPickerTrack.value = null
    }

    fun preferredVersionId(track: TrackEntity): String? = trackVersionStore.preferredVideoId(track)

    fun forgetPreferredVersion(track: TrackEntity) = trackVersionStore.forget(track)

    fun versionVideoId(candidate: TrackEntity): String = onlineRepository.extractVideoId(candidate)

    fun currentVersionVideoId(track: TrackEntity): String? {
        val live = currentTracks.firstOrNull { it.id == track.id } ?: track
        return if (live.filePath.startsWith("online:")) {
            live.filePath.removePrefix("online:").takeIf { it.length == 11 && !it.contains(" ") }
        } else null
    }

    /** Song + video search results for this track (optionally a live/acoustic/... variant), deduped by video. */
    suspend fun findTrackVersions(
        track: TrackEntity,
        variant: com.akshay.musicplayer.data.VersionVariant
    ): List<TrackEntity> = withContext(Dispatchers.IO) {
        val base = OnlineMusicRepository.cleanSearchQuery(track.title, track.artist)
        val query = listOf(base, variant.searchSuffix).filter { it.isNotBlank() }.joinToString(" ")
        val songs = async {
            runCatching { onlineRepository.searchOnlineTracks(query, "Songs") }.getOrDefault(emptyList())
        }
        val videos = async {
            runCatching { onlineRepository.searchOnlineTracks(query, "Videos") }.getOrDefault(emptyList())
        }
        val merged = OnlineMusicRepository.rankTracks(songs.await(), query) + videos.await()
        val seen = HashSet<String>()
        merged.filter { candidate ->
            val vid = onlineRepository.extractVideoId(candidate)
            vid.length == 11 && seen.add(vid)
        }
    }

    suspend fun resolveVersionPreviewUrl(videoId: String): String? = withContext(Dispatchers.IO) {
        runCatching {
            onlineRepository.resolveStreamUrl(videoId, com.akshay.musicplayer.AppContainer.getContext())
        }.getOrNull()?.takeIf { it.startsWith("http") }
    }

    private var resumeAfterVersionPreview = false

    fun pauseForVersionPreview() {
        if (_playbackState.value.isPlaying) {
            resumeAfterVersionPreview = true
            mediaPlayerController.pause()
        }
    }

    fun endVersionPreview(resumeMain: Boolean) {
        if (resumeMain && resumeAfterVersionPreview && !_playbackState.value.isPlaying) {
            mediaPlayerController.togglePlayPause()
        }
        resumeAfterVersionPreview = false
    }

    /** Plays [track] using the chosen [candidate] video; optionally remembers it for this song. */
    fun applyTrackVersion(track: TrackEntity, candidate: TrackEntity, remember: Boolean) {
        val videoId = onlineRepository.extractVideoId(candidate)
        if (videoId.isBlank()) return
        if (remember) trackVersionStore.save(track, videoId)
        resumeAfterVersionPreview = false

        val artwork = track.artworkUrl?.takeIf { it.isNotBlank() && !it.contains("/vi/") }
            ?: candidate.artworkUrl?.takeIf { it.isNotBlank() }
            ?: "https://i.ytimg.com/vi/$videoId/hq720.jpg"
        val swapped = track.copy(filePath = "online:$videoId", artworkUrl = artwork)
        onlineRepository.recordVideoId(track.id, videoId)

        val index = currentTracks.indexOfFirst { it.id == track.id }
        if (index >= 0) {
            val list = currentTracks.toMutableList()
            list[index] = swapped
            currentTracks = list
            mediaPlayerController.updateTrackInQueue(index, swapped)
            if (track.id == _playbackState.value.currentTrackId) {
                lastRequestedTrackId = track.id
                mediaPlayerController.seekToIndex(index)
            } else {
                requestPlayTrackAtIndex(index)
            }
        } else {
            playTrack(swapped, usePreferredVersion = false)
        }
    }

    private var isLoaded = false

    fun loadLocalTracks(forceReload: Boolean = false) {
        if (isLoaded && !forceReload) return
        isLoaded = true
        
        viewModelScope.launch {
            _uiState.value = PlayerUiState.Loading
            getLocalTracksUseCase().onSuccess { tracks ->
                _allLocalTracks.value = tracks
                val isOnline = sharedPreferences.getBoolean("last_track_is_online", false)
                Log.d("MUESO_RESTORE", "loadLocalTracks: Loaded ${tracks.size} local tracks. isOnline=$isOnline, isPlaylistContext=${_isPlaylistContext.value}, currentTracksSize=${currentTracks.size}")
                if (!isOnline && tracks.isNotEmpty() && (!_isPlaylistContext.value || currentTracks.isEmpty() || currentTracks.size <= 1)) {
                    currentTracks = tracks
                    Log.d("MUESO_RESTORE", "loadLocalTracks: currentTracks updated with ${tracks.size} local tracks")
                }

                if (tracks.isEmpty()) {
                    _uiState.value = PlayerUiState.Empty
                } else {
                    _uiState.value = PlayerUiState.Success(tracks)

                    if (!isOnline) {
                        val lastTrackId = sharedPreferences.getLong("last_track_id", -1L)
                        val lastPosition = sharedPreferences.getLong("last_position", 0L)
                        val index = if (lastTrackId != -1L) {
                            tracks.indexOfFirst { it.id == lastTrackId }.takeIf { it >= 0 } ?: 0
                        } else {
                            0
                        }
                        val pos = if (lastTrackId != -1L) lastPosition else 0L
                        val restoredTrack = tracks[index]
                        Log.d("MUESO_RESTORE", "loadLocalTracks: Restoring offline playback -> lastTrackId=$lastTrackId, index=$index, lastPosition=${pos}ms: '${restoredTrack.title}' (id=${restoredTrack.id}, albumId=${restoredTrack.albumId}, path=${restoredTrack.filePath})")
                        mediaPlayerController.restoreQueue(tracks, index, pos)
                    }
                }
            }.onFailure { exception ->
                Log.e("MUESO_RESTORE", "loadLocalTracks: Failed to load local tracks", exception)
                _uiState.value = PlayerUiState.Error(exception.message ?: "Unknown error")
            }
        }
    }

    val pendingDeleteIntent = MutableStateFlow<android.content.IntentSender?>(null)
    val pendingWriteIntent = MutableStateFlow<android.content.IntentSender?>(null)

    fun clearPendingDeleteIntent() {
        pendingDeleteIntent.value = null
    }

    fun clearPendingWriteIntent() {
        pendingWriteIntent.value = null
    }

    fun renameTrack(context: android.content.Context, trackId: Long, newTitle: String) {
        Log.d("MUESO_FILE_OP", "=== RENAME TRACK STARTED ===")
        Log.d("MUESO_FILE_OP", "Track ID: $trackId -> New Title: \"$newTitle\"")

        viewModelScope.launch(Dispatchers.IO) {
            val currentState = _uiState.value
            val targetTrack = (currentState as? PlayerUiState.Success)?.tracks?.find { it.id == trackId }
            var updatedPath: String? = null

            if (targetTrack != null && targetTrack.filePath.isNotBlank()) {
                val contentUri = android.content.ContentUris.withAppendedId(
                    android.provider.MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
                    trackId
                )
                val oldFile = java.io.File(targetTrack.filePath)
                Log.d("MUESO_FILE_OP", "[1/4] Old file path: ${oldFile.absolutePath}, exists: ${oldFile.exists()}")
                var renamedDisk = false
                if (oldFile.exists()) {
                    val sanitizedTitle = newTitle.replace(Regex("[\\\\/:*?\"<>|]"), "_")
                    val ext = oldFile.extension.ifBlank { "mp3" }
                    val newFile = java.io.File(oldFile.parentFile, "$sanitizedTitle.$ext")
                    renamedDisk = oldFile.renameTo(newFile)
                    if (renamedDisk) {
                        updatedPath = newFile.absolutePath
                        Log.d("MUESO_FILE_OP", "[1/4] File successfully renamed on disk to: $updatedPath")
                    } else {
                        Log.e("MUESO_FILE_OP", "[1/4] File.renameTo() returned false for target: ${newFile.absolutePath}")
                    }
                }
                val pathToUse = updatedPath ?: targetTrack.filePath

                if (!renamedDisk && android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R) {
                    try {
                        val pi = android.provider.MediaStore.createWriteRequest(context.contentResolver, listOf(contentUri))
                        pendingWriteIntent.value = pi.intentSender
                        Log.d("MUESO_FILE_OP", "[1/4] MediaStore.createWriteRequest created IntentSender")
                    } catch (e: Exception) {
                        Log.e("MUESO_FILE_OP", "[1/4] createWriteRequest error: ${e.message}")
                    }
                }

                // Update Android MediaStore
                try {
                    val values = android.content.ContentValues().apply {
                        put(android.provider.MediaStore.Audio.Media.TITLE, newTitle)
                        if (updatedPath != null) {
                            put(android.provider.MediaStore.Audio.Media.DATA, updatedPath)
                        }
                    }
                    val updatedRows = context.contentResolver.update(contentUri, values, null, null)
                    Log.d("MUESO_FILE_OP", "[3/4] MediaStore updated rows: $updatedRows")
                } catch (e: SecurityException) {
                    if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q && e is android.app.RecoverableSecurityException) {
                        Log.w("MUESO_FILE_OP", "[3/4] RecoverableSecurityException caught! Requesting user permission intent...")
                        pendingWriteIntent.value = e.userAction.actionIntent.intentSender
                    } else {
                        Log.e("MUESO_FILE_OP", "[3/4] SecurityException during rename: ${e.message}", e)
                    }
                } catch (e: Exception) {
                    Log.e("MUESO_FILE_OP", "[3/4] MediaStore update error: ${e.message}", e)
                }

                // Trigger MediaScanner
                android.media.MediaScannerConnection.scanFile(context, arrayOf(pathToUse), null) { path, uri ->
                    Log.d("MUESO_FILE_OP", "[4/4] MediaScanner scan completed for path=$path, uri=$uri")
                }
            } else {
                Log.e("MUESO_FILE_OP", "Target track not found in state or filePath empty!")
            }

            withContext(Dispatchers.Main) {
                if (currentState is PlayerUiState.Success) {
                    val updatedTracks = currentState.tracks.map { track ->
                        if (track.id == trackId) track.copy(title = newTitle, filePath = updatedPath ?: track.filePath) else track
                    }
                    _allLocalTracks.value = updatedTracks
                    _uiState.value = PlayerUiState.Success(updatedTracks)
                    if (currentTracks.isNotEmpty()) {
                        currentTracks = currentTracks.map { if (it.id == trackId) it.copy(title = newTitle, filePath = updatedPath ?: it.filePath) else it }
                    }
                    Log.d("MUESO_FILE_OP", "=== RENAME TRACK FINISHED (UI Updated) ===")
                }
            }
        }
    }

    fun deleteTrack(context: android.content.Context, track: TrackEntity) {
        Log.d("MUESO_FILE_OP", "=== DELETE TRACK STARTED ===")
        Log.d("MUESO_FILE_OP", "Track ID: ${track.id}, Title: \"${track.title}\", FilePath: ${track.filePath}")

        viewModelScope.launch(Dispatchers.IO) {
            val contentUri = android.content.ContentUris.withAppendedId(
                android.provider.MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
                track.id
            )

            // 1. Try direct File.delete() first
            var directDeleted = false
            if (track.filePath.isNotBlank()) {
                val file = java.io.File(track.filePath)
                val existsBefore = file.exists()
                Log.d("MUESO_FILE_OP", "[1/4] Direct file exists before delete: $existsBefore (${file.absolutePath})")
                if (existsBefore) {
                    directDeleted = file.delete()
                    Log.d("MUESO_FILE_OP", "[1/4] Direct file.delete() returned: $directDeleted")
                }
            }

            if (!directDeleted) {
                // 2. Perform ContentResolver delete or catch RecoverableSecurityException for system consent dialog
                try {
                    val rows = context.contentResolver.delete(contentUri, null, null)
                    Log.d("MUESO_FILE_OP", "[2/4] ContentResolver delete returned rows: $rows")
                    if (rows == 0 && track.filePath.isNotBlank()) {
                        val rowsData = context.contentResolver.delete(
                            android.provider.MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
                            "${android.provider.MediaStore.Audio.Media.DATA} = ?",
                            arrayOf(track.filePath)
                        )
                        Log.d("MUESO_FILE_OP", "[2/4] ContentResolver delete by DATA column rows: $rowsData")
                    }
                } catch (e: SecurityException) {
                    if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q && e is android.app.RecoverableSecurityException) {
                        Log.w("MUESO_FILE_OP", "[2/4] RecoverableSecurityException caught! Requesting user permission intent...")
                        pendingDeleteIntent.value = e.userAction.actionIntent.intentSender
                    } else {
                        Log.w("MUESO_FILE_OP", "[2/4] SecurityException: ${e.message}")
                        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R) {
                            try {
                                val pi = android.provider.MediaStore.createDeleteRequest(context.contentResolver, listOf(contentUri))
                                pendingDeleteIntent.value = pi.intentSender
                                Log.d("MUESO_FILE_OP", "[2/4] MediaStore.createDeleteRequest created IntentSender successfully!")
                            } catch (ex: Exception) {
                                Log.e("MUESO_FILE_OP", "[2/4] createDeleteRequest failed: ${ex.message}", ex)
                            }
                        }
                    }
                } catch (e: Exception) {
                    Log.e("MUESO_FILE_OP", "[2/4] Delete error: ${e.message}", e)
                }
            }

            // 3. Trigger MediaScanner to rescan file path
            if (track.filePath.isNotBlank()) {
                android.media.MediaScannerConnection.scanFile(
                    context,
                    arrayOf(track.filePath),
                    null
                ) { path, uri ->
                    Log.d("MUESO_FILE_OP", "[3/4] MediaScanner scan completed for path=$path, uri=$uri")
                }
            }

            withContext(Dispatchers.Main) {
                val currentState = _uiState.value
                if (currentState is PlayerUiState.Success) {
                    val updatedTracks = currentState.tracks.filter { it.id != track.id }
                    _allLocalTracks.value = updatedTracks
                    _uiState.value = if (updatedTracks.isEmpty()) PlayerUiState.Empty else PlayerUiState.Success(updatedTracks)
                    if (currentTracks.isNotEmpty()) {
                        currentTracks = currentTracks.filter { it.id != track.id }
                    }
                }
                Log.d("MUESO_FILE_OP", "=== DELETE TRACK FINISHED (UI Updated) ===")
            }
        }
    }

    private fun isNetworkAvailable(context: android.content.Context): Boolean {
        val cm = context.getSystemService(android.content.Context.CONNECTIVITY_SERVICE) as? android.net.ConnectivityManager ?: return false
        val activeNetwork = cm.activeNetwork ?: return false
        val capabilities = cm.getNetworkCapabilities(activeNetwork) ?: return false
        return capabilities.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }

    private var restorationJob: Job? = null

    private fun cancelRestoration() {
        if (restorationJob?.isActive == true) {
            Log.d("MUESO_RESTORE", "Cancelling background restoration because user initiated playback")
            restorationJob?.cancel()
            restorationJob = null
        }
    }

    fun restoreLastPlaybackStateOrOffline(context: android.content.Context? = null) {
        val isOnline = sharedPreferences.getBoolean("last_track_is_online", false)
        val lastTrackId = sharedPreferences.getLong("last_track_id", -1L)
        val lastPosition = sharedPreferences.getLong("last_position", 0L)
        val hasNet = context?.let { isNetworkAvailable(it) } ?: true
        Log.d("MUESO_RESTORE", "restoreLastPlaybackStateOrOffline called: isOnline=$isOnline, lastTrackId=$lastTrackId, lastPosition=${lastPosition}ms, hasNet=$hasNet")

        // Always load local device tracks into _uiState (Offline Library Tab)
        loadLocalTracks(forceReload = true)

        // If last played track was online and network is available, restore online playback state & queue
        if (isOnline && lastTrackId != -1L && hasNet) {
            val isPlaylist = sharedPreferences.getBoolean("last_is_playlist_context", false)
            val savedCount = sharedPreferences.getInt("last_playlist_track_count", 0)
            val queueJson = sharedPreferences.getString("last_playlist_queue_json", null)

            if (isPlaylist && !queueJson.isNullOrBlank()) {
                try {
                    val jsonArr = org.json.JSONArray(queueJson)
                    val restoredPlaylistTracks = mutableListOf<TrackEntity>()
                    for (i in 0 until jsonArr.length()) {
                        val obj = jsonArr.getJSONObject(i)
                        restoredPlaylistTracks.add(
                            TrackEntity(
                                id = obj.getLong("id"),
                                title = obj.getString("title"),
                                artist = obj.getString("artist"),
                                album = "Online Playlist Track",
                                duration = obj.getLong("duration"),
                                albumId = 0L,
                                filePath = obj.getString("filePath"),
                                artworkUrl = obj.optString("artworkUrl", "").takeIf { it.isNotBlank() }
                            )
                        )
                    }

                    if (restoredPlaylistTracks.isNotEmpty()) {
                        val startIndex = restoredPlaylistTracks.indexOfFirst { it.id == lastTrackId }.coerceAtLeast(0)
                        restorationJob = viewModelScope.launch(Dispatchers.IO) {
                            val mutableList = restoredPlaylistTracks.toMutableList()
                            if (startIndex in mutableList.indices) {
                                mutableList[startIndex] = resolveTrack(mutableList[startIndex])
                            }

                            val lastPlaylistTrack = mutableList.last()
                            val recs = onlineRepository.getRelatedRecommendations(lastPlaylistTrack)
                            val existingIds = mutableList.map { it.id }.toSet()
                            val uniqueRecs = recs.filter { it.id !in existingIds }
                            val fullQueue = mutableList + uniqueRecs

                            if (!coroutineContext.isActive) return@launch

                            withContext(Dispatchers.Main) {
                                _isPlaylistContext.value = true
                                _playlistTrackCount.value = savedCount.coerceAtLeast(restoredPlaylistTracks.size)
                                currentTracks = fullQueue
                                mediaPlayerController.restoreQueue(fullQueue, startIndex, lastPosition)
                                prefetchAndKeepQueueAlive(startIndex)
                            }
                        }
                        return
                    }
                } catch (e: Exception) {
                    Log.w("MUESO_RESTORE", "Failed to restore playlist queue from JSON cache", e)
                }
            }

            val title = sharedPreferences.getString("last_track_title", "") ?: ""
            val artist = sharedPreferences.getString("last_track_artist", "") ?: ""
            var filePath = sharedPreferences.getString("last_track_filepath", "") ?: ""
            val artworkUrl = sharedPreferences.getString("last_track_artwork_url", null)
            val duration = sharedPreferences.getLong("last_track_duration", 0L)

            // Sanitize stale googlevideo / direct http stream URLs from previous versions
            if (filePath.contains("googlevideo") || (filePath.startsWith("http") && !filePath.endsWith(".mp3"))) {
                val vid = if (!artworkUrl.isNullOrBlank() && artworkUrl.contains("/vi/")) {
                    artworkUrl.substringAfter("/vi/").substringBefore("/")
                } else ""
                filePath = if (vid.isNotBlank()) "online:$vid" else "online:$title $artist"
                sharedPreferences.edit().putString("last_track_filepath", filePath).apply()
            }

            val restoredTrack = TrackEntity(
                id = lastTrackId,
                title = title,
                artist = artist,
                album = "Online Track",
                duration = duration,
                albumId = 0L,
                filePath = filePath,
                artworkUrl = artworkUrl
            )

            restorationJob = viewModelScope.launch(Dispatchers.IO) {
                val resolved = resolveTrack(restoredTrack)
                val recommendations = onlineRepository.getRelatedRecommendations(restoredTrack)
                val existingIds = setOf(resolved.id)
                val uniqueRecs = recommendations.filter { it.id !in existingIds }
                val fullQueue = listOf(resolved) + uniqueRecs

                if (!coroutineContext.isActive) return@launch

                withContext(Dispatchers.Main) {
                    currentTracks = fullQueue
                    mediaPlayerController.restoreQueue(fullQueue, 0, lastPosition)
                    prefetchAndKeepQueueAlive(0)
                }
            }
        }
    }

    fun loadOnlineTrendingTracks() {
        viewModelScope.launch {
            _onlineUiState.value = PlayerUiState.Loading
            val tracks = onlineRepository.getTrendingTracks()
            if (tracks.isNotEmpty()) {
                _onlineUiState.value = PlayerUiState.Success(tracks)
            } else {
                _onlineUiState.value = PlayerUiState.Error("Failed to load trending tracks")
            }
        }
    }

    private fun observePlaybackState() {
        viewModelScope.launch {
            mediaPlayerController.playbackState().collect { state ->
                val oldTrackId = _playbackState.value.currentTrackId
                val wasPlaying = _playbackState.value.isPlaying
                _playbackState.value = state
                if (oldTrackId != state.currentTrackId) {
                    skipAttemptGate.onCurrentTrackChanged(state.currentTrackId?.toString())
                    com.akshay.musicplayer.media.service.RewindGate.onCurrentTrackChanged(state.currentTrackId?.toString())
                }
                if (state.isPlaying && state.currentTrackId != null) {
                    skipAttemptGate.onTrackPlaying(state.currentTrackId.toString())
                } else if (wasPlaying && state.durationMs > 0L &&
                    state.currentPositionMs >= state.durationMs - 1_000L
                ) {
                    // Track ran to completion and stopped: nothing left to protect.
                    skipAttemptGate.release()
                } else if (!state.isPlaying && state.currentTrackId != null) {
                    // Paused: the 5-second clock runs from the pause, not from the next tap.
                    skipAttemptGate.onTrackPaused(state.currentTrackId.toString())
                }

                if (oldTrackId != state.currentTrackId) {
                    Log.d("MUESO_SYNC", "ViewModel observePlaybackState: oldTrackId=$oldTrackId, newTrackId=${state.currentTrackId}, lastRequested=$lastRequestedTrackId")
                }

                // Clear the async guard when ExoPlayer confirms the requested track
                if (state.currentTrackId == lastRequestedTrackId) {
                    Log.d("MUESO_SYNC", "ViewModel: Clearing lastRequestedTrackId")
                    lastRequestedTrackId = null
                }

                if (state.currentTrackId != null) {
                    val currentTrackIdx = currentTracks.indexOfFirst { it.id == state.currentTrackId }
                    if (currentTrackIdx >= 0) {
                        val currentTrack = currentTracks[currentTrackIdx]
                        // Check if player stepped past the end of an active playlist
                        if (_isPlaylistContext.value && _playlistTrackCount.value > 0) {
                            val count = _playlistTrackCount.value
                            if (currentTrackIdx >= count) {
                                Log.d("MUESO_PLAYLIST", "Player reached end of playlist ($currentTrackIdx >= $count)")
                                if (_activeSleepMode.value == SleepTimerMode.END_OF_PLAYLIST) {
                                    Log.d("MUESO_PLAYLIST", "Sleep timer END_OF_PLAYLIST active. Stopping playback.")
                                    mediaPlayerController.pause()
                                    clearSleepTimer()
                                    return@collect
                                } else if (_repeatMode.value == Player.REPEAT_MODE_ALL) {
                                    Log.d("MUESO_PLAYLIST", "Repeat REPEAT_MODE_ALL active. Looping back to index 0.")
                                    playTrackAtIndex(0)
                                    return@collect
                                }
                            }
                        }

                        val curTrack = currentTracks[currentTrackIdx]
                        if (oldTrackId != state.currentTrackId) {
                            val isOnline = curTrack.filePath.startsWith("online:") || curTrack.filePath.startsWith("http")
                            val videoId = if (curTrack.filePath.startsWith("online:")) {
                                curTrack.filePath.removePrefix("online:")
                            } else if (curTrack.artworkUrl != null && curTrack.artworkUrl.contains("/vi/")) {
                                curTrack.artworkUrl.substringAfter("/vi/").substringBefore("/")
                            } else ""

                            val persistentFilePath = if (isOnline && videoId.isNotBlank()) "online:$videoId" else curTrack.filePath

                            sharedPreferences.edit()
                                .putLong("last_track_id", curTrack.id)
                                .putString("last_track_title", curTrack.title)
                                .putString("last_track_artist", curTrack.artist)
                                .putString("last_track_album", curTrack.album)
                                .putLong("last_track_album_id", curTrack.albumId)
                                .putString("last_track_filepath", persistentFilePath)
                                .putString("last_track_artwork_url", curTrack.artworkUrl)
                                .putLong("last_track_duration", if (curTrack.duration > 0L) curTrack.duration else state.durationMs)
                                .putBoolean("last_track_is_online", isOnline)
                                .putLong("last_position", state.currentPositionMs)
                                .apply()

                            saveQueueToPreferences()
                        }
                        // Only fetch lyrics and prefetch on actual track transitions or initial start
                        if (oldTrackId != state.currentTrackId || _lyricsFetchStatus.value[curTrack.id] == null) {
                            val newTrackId = state.currentTrackId
                            _lyricsOffsetMs.value = sharedPreferences.getLong("lyrics_offset_$newTrackId", 0L)
                            lastPrefetchedNextIndex = -1
                            fetchLyricsForTrack(curTrack)
                            prefetchAndKeepQueueAlive(currentTrackIdx)
                        }
                        checkNearEndPrefetch(currentTrackIdx, state.currentPositionMs, state.durationMs)
                        checkAndApplySponsorBlock(curTrack, state.currentPositionMs, state.isPlaying)
                    }
                }

                // Check "after song" sleep mode on track transition
                if (oldTrackId != null && state.currentTrackId != null && oldTrackId != state.currentTrackId) {
                    checkSleepAfterSong(oldTrackId)
                }
                previousTrackId = state.currentTrackId
            }
        }
    }

    fun saveCurrentPlaybackPosition() {
        val state = _playbackState.value
        val curTrack = currentTracks.firstOrNull { it.id == state.currentTrackId }
        if (state.currentTrackId != null && curTrack != null) {
            val isOnline = curTrack.filePath.startsWith("online:") || curTrack.filePath.startsWith("http")
            val videoId = if (curTrack.filePath.startsWith("online:")) {
                curTrack.filePath.removePrefix("online:")
            } else if (curTrack.artworkUrl != null && curTrack.artworkUrl.contains("/vi/")) {
                curTrack.artworkUrl.substringAfter("/vi/").substringBefore("/")
            } else ""

            val persistentFilePath = if (isOnline && videoId.isNotBlank()) "online:$videoId" else curTrack.filePath

            sharedPreferences.edit()
                .putLong("last_track_id", curTrack.id)
                .putString("last_track_title", curTrack.title)
                .putString("last_track_artist", curTrack.artist)
                .putString("last_track_album", curTrack.album)
                .putLong("last_track_album_id", curTrack.albumId)
                .putString("last_track_filepath", persistentFilePath)
                .putString("last_track_artwork_url", curTrack.artworkUrl)
                .putLong("last_track_duration", if (curTrack.duration > 0L) curTrack.duration else state.durationMs)
                .putBoolean("last_track_is_online", isOnline)
                .putLong("last_position", state.currentPositionMs)
                .apply()
            Log.d("MUESO_RESTORE", "Persisted track '${curTrack.title}' at position: ${state.currentPositionMs}ms")
        }
    }

    private fun isStreamUrlExpired(url: String): Boolean {
        if (!url.startsWith("http")) return false
        val expireParam = url.substringAfter("expire=", "").substringBefore("&")
        val expireSec = expireParam.toLongOrNull() ?: return false
        val currentSec = System.currentTimeMillis() / 1000
        return currentSec >= (expireSec - 60)
    }

    private fun saveQueueToPreferences() {
        val editor = sharedPreferences.edit()
        val isPlaylist = _isPlaylistContext.value
        val count = _playlistTrackCount.value
        editor.putBoolean("last_is_playlist_context", isPlaylist)
        editor.putInt("last_playlist_track_count", count)

        if (isPlaylist && count > 0 && currentTracks.isNotEmpty()) {
            val jsonArr = org.json.JSONArray()
            val playlistTracks = currentTracks.take(count)
            for (t in playlistTracks) {
                val obj = org.json.JSONObject()
                obj.put("id", t.id)
                obj.put("title", t.title)
                obj.put("artist", t.artist)

                val isOnline = t.filePath.startsWith("online:") || t.filePath.startsWith("http")
                val videoId = if (t.filePath.startsWith("online:")) {
                    t.filePath.removePrefix("online:")
                } else if (t.artworkUrl != null && t.artworkUrl.contains("/vi/")) {
                    t.artworkUrl.substringAfter("/vi/").substringBefore("/")
                } else ""
                val persistentPath = if (isOnline && videoId.isNotBlank()) "online:$videoId" else t.filePath

                obj.put("filePath", persistentPath)
                obj.put("artworkUrl", t.artworkUrl ?: "")
                obj.put("duration", t.duration)
                jsonArr.put(obj)
            }
            editor.putString("last_playlist_queue_json", jsonArr.toString())
        } else {
            editor.remove("last_playlist_queue_json")
        }
        editor.apply()
    }

    private var activeSponsorSegments: List<com.akshay.musicplayer.data.remote.SponsorSegment> = emptyList()
    private var activeSponsorTrackId: Long? = null
    private var isFetchingSponsorSegments = false
    private var lastSkippedSegmentEndMs: Long = -1L
    private var lastSponsorActionTime: Long = 0L

    private fun checkAndApplySponsorBlock(track: TrackEntity, currentPositionMs: Long, isPlaying: Boolean) {
        if (!enableSponsorBlock.value) return

        val videoId = onlineRepository.extractVideoId(track).let {
            if (it.length == 11 && !it.contains(" ")) it else ""
        }

        if (videoId.isNotBlank() && activeSponsorTrackId != track.id) {
            activeSponsorTrackId = track.id
            activeSponsorSegments = emptyList()
            lastSkippedSegmentEndMs = -1L
            lastSponsorActionTime = 0L
            if (!isFetchingSponsorSegments) {
                isFetchingSponsorSegments = true
                viewModelScope.launch(Dispatchers.IO) {
                    val segments = onlineRepository.getSponsorSkipSegments(videoId)
                    withContext(Dispatchers.Main) {
                        activeSponsorSegments = segments
                        isFetchingSponsorSegments = false
                    }
                }
            }
        }

        if (isPlaying && activeSponsorSegments.isNotEmpty()) {
            val totalDur = if (playbackState.value.durationMs > 0L) playbackState.value.durationMs else track.duration
            val now = System.currentTimeMillis()
            if (now - lastSponsorActionTime < 1000L) return

            val isRecentUserSkip = (now - lastUserSkipTime) < 3000L

            for (seg in activeSponsorSegments) {
                val shouldSkipCategory = when (seg.category) {
                    "sponsor" -> skipSponsor.value
                    "selfpromo" -> skipSelfPromo.value
                    "interaction" -> skipInteraction.value
                    "intro", "outro" -> skipIntroOutro.value
                    "music_offtopic", "filler", "preview" -> skipNonMusicOffTopic.value
                    else -> false
                }
                if (!shouldSkipCategory) continue

                // An outro MUST start in the second half of the track, be at least 15s in, and end near the end of the song!
                val isLegitimateOutroPosition = totalDur > 15_000L && seg.startMs >= (totalDur * 0.5f) && seg.endMs >= (totalDur - 15_000L) && seg.startMs >= 15_000L
                val isOutro = (seg.category == "outro" && skipIntroOutro.value && isLegitimateOutroPosition) ||
                        ((seg.category == "music_offtopic" || seg.category == "filler") && skipNonMusicOffTopic.value && isLegitimateOutroPosition) ||
                        (seg.category == "sponsor" && skipSponsor.value && isLegitimateOutroPosition)
                val isIntroAtStart = (seg.category == "intro" || seg.category == "music_offtopic" || (seg.category == "outro" && !isLegitimateOutroPosition)) && seg.startMs <= 2500L

                if (isOutro && !isRecentUserSkip && currentPositionMs in (seg.startMs - 300L)..(seg.endMs + 1000L)) {
                    if (lastSkippedSegmentEndMs == seg.endMs) continue
                    lastSponsorActionTime = now
                    lastSkippedSegmentEndMs = seg.endMs
                    Log.d("MUESO_SPONSOR", "Auto-skipping outro segment (${seg.category}) from ${seg.startMs}ms to ${seg.endMs}ms for '${track.title}' -> seeking to next track")
                    mediaPlayerController.seekToNext()
                    break
                } else if (isIntroAtStart && currentPositionMs in 0L until (seg.endMs - 300L)) {
                    if (lastSkippedSegmentEndMs == seg.endMs) continue
                    lastSponsorActionTime = now
                    lastSkippedSegmentEndMs = seg.endMs
                    Log.d("MUESO_SPONSOR", "Auto-skipping intro segment (${seg.category}) from ${currentPositionMs}ms to ${seg.endMs}ms for '${track.title}'")
                    mediaPlayerController.seekTo(seg.endMs)
                    break
                } else if (!isIntroAtStart && !isOutro && currentPositionMs in (seg.startMs - 200L)..(seg.endMs - 300L)) {
                    if (lastSkippedSegmentEndMs == seg.endMs) continue
                    lastSponsorActionTime = now
                    lastSkippedSegmentEndMs = seg.endMs
                    Log.d("MUESO_SPONSOR", "Auto-skipping SponsorBlock '${seg.category}' segment from ${seg.startMs}ms to ${seg.endMs}ms for '${track.title}'")
                    mediaPlayerController.seekTo(seg.endMs)
                    break
                }
            }
        }
    }

    private val resolvingTrackIds = mutableSetOf<Long>()
    @Volatile private var isFetchingMoreQueue = false

    private var activeCurrentStreamJob: Job? = null
    private var activeNextStreamJob: Job? = null
    private var playTrackJob: Job? = null
    private var lastPrefetchTrackId: Long? = null

    private var lastPrefetchedNextIndex: Int = -1

    private fun warmNextTrack(nextIndex: Int) {
        if (nextIndex !in currentTracks.indices) return
        val nextTrack = currentTracks[nextIndex]
        val isUnresolved = nextTrack.filePath.startsWith("online:") &&
                (nextTrack.filePath.removePrefix("online:").contains(" ") || nextTrack.filePath.removePrefix("online:").length != 11)
        if (isUnresolved) {
            lastPrefetchedNextIndex = nextIndex
            activeNextStreamJob?.cancel()
            activeNextStreamJob = viewModelScope.launch(Dispatchers.IO) {
                delay(600) // Debounce rapid skips to avoid HTTP 429
                Log.d("MUESO_QUEUE", "Warming/resolving search query for next track at index $nextIndex: ${nextTrack.title}")
                val resolvedNext = resolveTrack(nextTrack)
                withContext(Dispatchers.Main) {
                    val nList = currentTracks.toMutableList()
                    if (nextIndex in nList.indices && nList[nextIndex].id == nextTrack.id) {
                        nList[nextIndex] = resolvedNext
                        currentTracks = nList
                        mediaPlayerController.updateTrackInQueue(nextIndex, resolvedNext)
                    }
                }
                val vid = onlineRepository.extractVideoId(resolvedNext).ifBlank { resolvedNext.filePath.removePrefix("online:") }
                if (vid.isNotBlank() && vid.length == 11) {
                    onlineRepository.resolveStreamUrl(vid, com.akshay.musicplayer.AppContainer.getContext())
                }
            }
        } else {
            val vid = onlineRepository.extractVideoId(nextTrack).ifBlank { nextTrack.filePath.removePrefix("online:") }
            if (vid.isNotBlank() && vid.length == 11 && lastPrefetchedNextIndex != nextIndex) {
                lastPrefetchedNextIndex = nextIndex
                if (com.akshay.musicplayer.data.remote.stream.OnlineStreamExtractor.getCachedStreamUrl(vid) != null) {
                    Log.d("MUESO_QUEUE", "Stream URL already cached for next track at index $nextIndex: ${nextTrack.title} ($vid)")
                    return
                }
                activeNextStreamJob?.cancel()
                activeNextStreamJob = viewModelScope.launch(Dispatchers.IO) {
                    delay(600) // Debounce rapid skips to avoid HTTP 429
                    Log.d("MUESO_QUEUE", "Warming stream URL for next track at index $nextIndex: ${nextTrack.title} ($vid)")
                    onlineRepository.resolveStreamUrl(vid, com.akshay.musicplayer.AppContainer.getContext())
                }
            }
        }
    }

    private fun checkNearEndPrefetch(currentIndex: Int, currentPositionMs: Long, durationMs: Long) {
        val nextIndex = currentIndex + 1
        if (nextIndex !in currentTracks.indices) return
        if (lastPrefetchedNextIndex == nextIndex) return

        // Do not prefetch if current playback is buffering or if network is disconnected, preventing bandwidth contention
        if (_playbackState.value.isBuffering || !com.akshay.musicplayer.data.remote.NetworkMonitor.isConnected()) {
            return
        }

        // Only pre-fetch next track when current track is near its end (within 30s of finish or > 85% through)
        val isNearEnd = (durationMs > 10_000L && currentPositionMs >= (durationMs - 30_000L)) ||
                        (durationMs > 10_000L && currentPositionMs >= (durationMs * 0.85).toLong())

        if (isNearEnd) {
            warmNextTrack(nextIndex)
        }
    }

    private fun prefetchAndKeepQueueAlive(currentIndex: Int) {
        if (currentIndex !in currentTracks.indices) return
        val currentTrack = currentTracks[currentIndex]
        lastPrefetchTrackId = currentTrack.id

        _isResolvingTrack.value = false
        _resolvingTrackTitle.value = null

        // 2. Keep queue alive: Auto-fetch related suggestions when nearing the end of online queue
        if (currentIndex >= currentTracks.size - 2 && !isFetchingMoreQueue && (currentTrack.filePath.contains("http") || currentTrack.filePath.contains("online:"))) {
            isFetchingMoreQueue = true
            viewModelScope.launch(Dispatchers.IO) {
                try {
                    Log.d("MUESO_QUEUE", "Nearing queue end. Auto-fetching related tracks via YouTube Music Radio for: '${currentTrack.title}'")
                    val newTracks = onlineRepository.getRelatedRecommendations(currentTrack)
                    val existingIds = currentTracks.map { it.id }.toSet()
                    val uniqueNew = newTracks.filter { it.id !in existingIds }

                    if (uniqueNew.isNotEmpty()) {
                        withContext(Dispatchers.Main) {
                            val updatedQueue = currentTracks + uniqueNew
                            currentTracks = updatedQueue
                            mediaPlayerController.appendTracksToQueue(uniqueNew)
                            Log.d("MUESO_QUEUE", "Successfully appended ${uniqueNew.size} tracks to keep queue alive!")
                        }
                    }
                } catch (e: Exception) {
                    Log.e("MUESO_QUEUE", "Error auto-fetching queue suggestions", e)
                } finally {
                    isFetchingMoreQueue = false
                }
            }
        }
    }


    fun adjustLyricsOffset(deltaMs: Long) {
        val newOffset = _lyricsOffsetMs.value + deltaMs
        _lyricsOffsetMs.value = newOffset
        val curId = playbackState.value.currentTrackId
        if (curId != null && isTrackInUserPlaylists(curId)) {
            if (newOffset == 0L) {
                sharedPreferences.edit().remove("lyrics_offset_$curId").apply()
            } else {
                sharedPreferences.edit().putLong("lyrics_offset_$curId", newOffset).apply()
            }
            backupManager.markDirty()
        }
    }

    fun resetLyricsOffset() {
        _lyricsOffsetMs.value = 0L
        val curId = playbackState.value.currentTrackId
        if (curId != null) {
            sharedPreferences.edit().remove("lyrics_offset_$curId").apply()
            if (isTrackInUserPlaylists(curId)) {
                backupManager.markDirty()
            }
        }
    }

    private var activeLyricsFetchJob: Job? = null

    fun getLyricsFromCache(trackId: Long): com.akshay.musicplayer.domain.models.LyricsData? {
        val jsonStr = sharedPreferences.getString("lyrics_cache_$trackId", null) ?: return null
        return try {
            val jsonObj = org.json.JSONObject(jsonStr)
            val rawText = jsonObj.optString("rawText", "")
            val linesArr = jsonObj.optJSONArray("lines")
            val linesList = mutableListOf<com.akshay.musicplayer.domain.models.LyricLine>()
            if (linesArr != null) {
                for (i in 0 until linesArr.length()) {
                    val lineObj = linesArr.getJSONObject(i)
                    val time = lineObj.getLong("time")
                    val text = lineObj.getString("text")
                    linesList.add(com.akshay.musicplayer.domain.models.LyricLine(time, text))
                }
            }
            com.akshay.musicplayer.domain.models.LyricsData(lines = linesList, rawText = rawText.ifBlank { null })
        } catch (e: Exception) {
            null
        }
    }

    fun saveLyricsToCache(trackId: Long, lyricsData: com.akshay.musicplayer.domain.models.LyricsData) {
        lyricsCache[trackId] = lyricsData
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val jsonObj = org.json.JSONObject()
                jsonObj.put("rawText", lyricsData.rawText ?: "")
                val linesArr = org.json.JSONArray()
                lyricsData.lines.forEach { line ->
                    val lObj = org.json.JSONObject()
                    lObj.put("time", line.timestampMs)
                    lObj.put("text", line.text)
                    linesArr.put(lObj)
                }
                jsonObj.put("lines", linesArr)
                sharedPreferences.edit().putString("lyrics_cache_$trackId", jsonObj.toString()).apply()
            } catch (e: Exception) {
                Log.w("MUESO_LYRICS", "Failed to cache lyrics for track $trackId", e)
            }
        }
    }

    private fun fetchLyricsForTrack(track: TrackEntity) {
        if (track.lyrics != null) {
            lyricsCache[track.id] = track.lyrics
            _lyricsFetchStatus.value = _lyricsFetchStatus.value + (track.id to LyricsFetchStatus.FOUND)
            return
        }

        // 1. Check in-memory / disk lyrics cache
        val cached = lyricsCache[track.id] ?: getLyricsFromCache(track.id)
        if (cached != null) {
            lyricsCache[track.id] = cached
            currentTracks = currentTracks.map {
                if (it.id == track.id) it.copy(lyrics = cached) else it
            }
            _lyricsFetchStatus.value = _lyricsFetchStatus.value + (track.id to LyricsFetchStatus.FOUND)
            return
        }

        // 2. Check local saved custom lyrics
        val savedLyrics = getSavedCustomLyrics(track.id)
        if (savedLyrics != null && (savedLyrics.lines.isNotEmpty() || !savedLyrics.rawText.isNullOrBlank())) {
            lyricsCache[track.id] = savedLyrics
            saveLyricsToCache(track.id, savedLyrics)
            currentTracks = currentTracks.map {
                if (it.id == track.id) it.copy(lyrics = savedLyrics) else it
            }
            _lyricsFetchStatus.value = _lyricsFetchStatus.value + (track.id to LyricsFetchStatus.FOUND)
            return
        }

        // 3. For offline songs: check embedded tags & sidecar .lrc first
        val isOffline = !track.filePath.startsWith("online:") &&
                !track.filePath.startsWith("http://") &&
                !track.filePath.startsWith("https://") &&
                track.filePath.isNotBlank()

        if (isOffline) {
            val embeddedLyrics = com.akshay.musicplayer.util.EmbeddedLyricsHelper.extractLyrics(track.filePath)
            if (embeddedLyrics != null && (embeddedLyrics.lines.isNotEmpty() || !embeddedLyrics.rawText.isNullOrBlank())) {
                lyricsCache[track.id] = embeddedLyrics
                saveLyricsToCache(track.id, embeddedLyrics)
                currentTracks = currentTracks.map {
                    if (it.id == track.id) it.copy(lyrics = embeddedLyrics) else it
                }
                _lyricsFetchStatus.value = _lyricsFetchStatus.value + (track.id to LyricsFetchStatus.FOUND)
                return
            }
        }

        val currentStatus = _lyricsFetchStatus.value[track.id]
        if (currentStatus == LyricsFetchStatus.FETCHING) return

        _lyricsFetchStatus.value = _lyricsFetchStatus.value + (track.id to LyricsFetchStatus.FETCHING)

        activeLyricsFetchJob?.cancel()
        activeLyricsFetchJob = viewModelScope.launch(Dispatchers.IO) {
            try {
                delay(300) // Debounce rapid swiping
                if (_playbackState.value.currentTrackId != track.id) {
                    _lyricsFetchStatus.value = _lyricsFetchStatus.value - track.id
                    return@launch
                }

                val durationSec = if (track.duration > 0) (track.duration / 1000).toInt() else 0
                val lyricsData = onlineRepository.fetchLyrics(track.title, track.artist, preferredLanguage.value, durationSec)
                if (_playbackState.value.currentTrackId != track.id) {
                    _lyricsFetchStatus.value = _lyricsFetchStatus.value - track.id
                    return@launch
                }

                withContext(Dispatchers.Main) {
                    if (lyricsData != null && (lyricsData.lines.isNotEmpty() || !lyricsData.rawText.isNullOrBlank())) {
                        lyricsCache[track.id] = lyricsData
                        saveLyricsToCache(track.id, lyricsData)
                        val updatedTracks = currentTracks.map {
                            if (it.id == track.id) it.copy(lyrics = lyricsData) else it
                        }
                        currentTracks = updatedTracks
                        _lyricsFetchStatus.value = _lyricsFetchStatus.value + (track.id to LyricsFetchStatus.FOUND)
                    } else {
                        if (lyricsCache[track.id] == null && currentTracks.find { it.id == track.id }?.lyrics == null) {
                            _lyricsFetchStatus.value = _lyricsFetchStatus.value + (track.id to LyricsFetchStatus.NOT_FOUND)
                        }
                    }
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                _lyricsFetchStatus.value = _lyricsFetchStatus.value - track.id
                throw e
            } catch (e: Exception) {
                _lyricsFetchStatus.value = _lyricsFetchStatus.value + (track.id to LyricsFetchStatus.NOT_FOUND)
            }
        }
    }

    fun searchAndApplyLyrics(trackId: Long, customTitle: String, customArtist: String = "", customLang: String = "") {
        _lyricsFetchStatus.value = _lyricsFetchStatus.value + (trackId to LyricsFetchStatus.FETCHING)
        viewModelScope.launch(Dispatchers.IO) {
            val track = currentTracks.firstOrNull { it.id == trackId }
            val durationSec = if (track != null && track.duration > 0) (track.duration / 1000).toInt() else 0
            val lyricsData = onlineRepository.fetchLyrics(customTitle, customArtist, customLang, durationSec)
            withContext(Dispatchers.Main) {
                if (lyricsData != null && (lyricsData.lines.isNotEmpty() || !lyricsData.rawText.isNullOrBlank())) {
                    lyricsCache[trackId] = lyricsData
                    saveLyricsToCache(trackId, lyricsData)
                    val updatedTracks = currentTracks.map {
                        if (it.id == trackId) it.copy(lyrics = lyricsData) else it
                    }
                    currentTracks = updatedTracks
                    _lyricsFetchStatus.value = _lyricsFetchStatus.value + (trackId to LyricsFetchStatus.FOUND)
                } else {
                    if (lyricsCache[trackId] == null && currentTracks.find { it.id == trackId }?.lyrics == null) {
                        _lyricsFetchStatus.value = _lyricsFetchStatus.value + (trackId to LyricsFetchStatus.NOT_FOUND)
                    }
                }
            }
        }
    }

    suspend fun searchLrclibCandidates(query: String): List<com.akshay.musicplayer.domain.models.LrclibSearchResultItem> {
        val currentTrack = currentTracks.firstOrNull { it.id == _playbackState.value.currentTrackId }
        val durationSec = if (currentTrack != null && currentTrack.duration > 0) (currentTrack.duration / 1000).toInt() else 0
        return onlineRepository.searchLrclibCandidates(query, durationSec)
    }

    fun applyLrclibCandidate(trackId: Long, candidate: com.akshay.musicplayer.domain.models.LrclibSearchResultItem) {
        val rawSynced = candidate.syncedLyrics?.takeIf { it.isNotBlank() && !it.equals("null", ignoreCase = true) }
        val rawPlain = candidate.plainLyrics?.takeIf { it.isNotBlank() && !it.equals("null", ignoreCase = true) }

        val lyricsData = if (rawSynced != null) {
            val parsedLines = com.akshay.musicplayer.domain.models.LrcParser.parse(rawSynced)
            com.akshay.musicplayer.domain.models.LyricsData(
                lines = parsedLines,
                rawText = rawPlain ?: rawSynced
            )
        } else if (rawPlain != null) {
            com.akshay.musicplayer.domain.models.LyricsData(
                lines = emptyList(),
                rawText = rawPlain
            )
        } else return

        lyricsCache[trackId] = lyricsData
        saveLyricsToCache(trackId, lyricsData)
        currentTracks = currentTracks.map {
            if (it.id == trackId) it.copy(lyrics = lyricsData) else it
        }
        _lyricsFetchStatus.value = _lyricsFetchStatus.value + (trackId to LyricsFetchStatus.FOUND)

        // Save custom lyrics
        saveCustomLyrics(trackId, lyricsData)
    }

    fun getSavedCustomLyrics(trackId: Long): com.akshay.musicplayer.domain.models.LyricsData? {
        val jsonStr = sharedPreferences.getString("custom_lyrics_$trackId", null) ?: return null
        return try {
            val jsonObj = org.json.JSONObject(jsonStr)
            val rawText = jsonObj.optString("rawText", "")
            val linesArr = jsonObj.optJSONArray("lines")
            val linesList = mutableListOf<com.akshay.musicplayer.domain.models.LyricLine>()
            if (linesArr != null) {
                for (i in 0 until linesArr.length()) {
                    val lineObj = linesArr.getJSONObject(i)
                    val time = lineObj.getLong("time")
                    val text = lineObj.getString("text")
                    linesList.add(com.akshay.musicplayer.domain.models.LyricLine(time, text))
                }
            }
            com.akshay.musicplayer.domain.models.LyricsData(lines = linesList, rawText = rawText.ifBlank { null })
        } catch (e: Exception) {
            null
        }
    }

    fun saveCustomLyrics(trackId: Long, lyricsData: com.akshay.musicplayer.domain.models.LyricsData) {
        if (!isTrackInUserPlaylists(trackId)) return
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val jsonObj = org.json.JSONObject()
                jsonObj.put("rawText", lyricsData.rawText ?: "")
                val linesArr = org.json.JSONArray()
                lyricsData.lines.forEach { line ->
                    val lObj = org.json.JSONObject()
                    lObj.put("time", line.timestampMs)
                    lObj.put("text", line.text)
                    linesArr.put(lObj)
                }
                jsonObj.put("lines", linesArr)
                sharedPreferences.edit().putString("custom_lyrics_$trackId", jsonObj.toString()).apply()
                backupManager.markDirty()
            } catch (e: Exception) {
                android.util.Log.e("MUESO_LYRICS", "Failed to save custom lyrics", e)
            }
        }
    }

    fun isTrackInUserPlaylists(trackId: Long): Boolean {
        return try {
            val onlineList = playlistManager.onlinePlaylists.value
            val inOnline = onlineList.any { p ->
                val tracks = onlinePlaylistDao.getOnlinePlaylistTracksSync(p.id)
                tracks.any { it.trackId == trackId }
            }
            if (inOnline) return true

            val localList = playlistManager.playlists.value
            localList.any { p ->
                val refs = playlistDao.getPlaylistTracksSync(p.id)
                refs.any { it.trackId == trackId }
            }
        } catch (e: Exception) {
            false
        }
    }



    private var lastTrackCompletionTime: Long = 0L

    private fun handleTrackCompletion() {
        val now = System.currentTimeMillis()
        if (now - lastTrackCompletionTime < 1500L) {
            Log.d("MUESO_SYNC", "Ignoring duplicate rapid track completion within 1.5s")
            return
        }
        lastTrackCompletionTime = now

        val currentIdx = getCurrentTrackIndex()

        val currentTrackId = _playbackState.value.currentTrackId
        if (_activeSleepMode.value == SleepTimerMode.AFTER_SONG && currentTrackId != null) {
            checkSleepAfterSong(currentTrackId)
            if (_activeSleepMode.value == null) {
                return
            }
        }

        // 1. Repeat Once (REPEAT_MODE_ONE): Replay current track from beginning
        if (_repeatMode.value == Player.REPEAT_MODE_ONE) {
            Log.d("MUESO_REPEAT", "Track completion with REPEAT_MODE_ONE. Replaying track at index $currentIdx.")
            playTrackAtIndex(currentIdx)
            return
        }

        val isPlaylist = _isPlaylistContext.value && _playlistTrackCount.value > 0
        val playlistEndIdx = if (isPlaylist) _playlistTrackCount.value - 1 else currentTracks.size - 1

        if (isPlaylist && currentIdx >= playlistEndIdx) {
            if (_activeSleepMode.value == SleepTimerMode.END_OF_PLAYLIST) {
                Log.d("MUESO_PLAYLIST", "Track completion at playlist end with END_OF_PLAYLIST sleep timer. Pausing.")
                mediaPlayerController.pause()
                clearSleepTimer()
                return
            } else if (_repeatMode.value == Player.REPEAT_MODE_ALL) {
                Log.d("MUESO_PLAYLIST", "Track completion at playlist end with REPEAT_MODE_ALL. Playing index 0.")
                playTrackAtIndex(0)
                return
            }
        }

        if (_activeSleepMode.value == SleepTimerMode.END_OF_PLAYLIST && currentIdx >= currentTracks.size - 1) {
            mediaPlayerController.pause()
            clearSleepTimer()
            return
        }

        if (_repeatMode.value == Player.REPEAT_MODE_ALL && currentTracks.isNotEmpty() && currentIdx >= currentTracks.size - 1) {
            Log.d("MUESO_REPEAT", "Track completion at queue end with REPEAT_MODE_ALL. Looping back to index 0.")
            playTrackAtIndex(0)
            return
        }

        advanceToNextTrack()
    }

    private fun observeMediaEvents() {
        viewModelScope.launch {
            mediaPlayerController.mediaEvents().collect { event ->
                when (event) {
                    is PlayerEvent.TrackEnded -> {
                        // Autonomous queue progression, sleep timers, and repeat loops
                        // are handled in ExoPlayerController. We do not advance the queue
                        // here to prevent dual queue progression race conditions.
                    }
                    is PlayerEvent.PlaybackError -> {
                        val is403Error = event.message.contains("403", ignoreCase = true) ||
                                         event.message.contains("InvalidResponseCode", ignoreCase = true) ||
                                         event.message.contains("ERROR_CODE_IO_BAD_HTTP_STATUS", ignoreCase = true) ||
                                         event.message.contains("2004", ignoreCase = true)
                        val isRecentUserAction = (System.currentTimeMillis() - lastUserSkipTime) < 8000
                        val isTransientError = event.message.contains("cancel", ignoreCase = true) ||
                                               event.message.contains("interrupted", ignoreCase = true) ||
                                               event.message.contains("Malformed", ignoreCase = true)

                        val isNetworkError = !com.akshay.musicplayer.data.remote.NetworkMonitor.isConnected() ||
                                             event.message.contains("NETWORK_CONNECTION", ignoreCase = true) ||
                                             event.message.contains("UnknownHost", ignoreCase = true) ||
                                             event.message.contains("SocketTimeout", ignoreCase = true) ||
                                             event.message.contains("ConnectException", ignoreCase = true)

                        if (is403Error) {
                            Log.w("MUESO_STREAM", "HTTP 403 detected in error chain. Refreshing stream URL...")
                            val currentIdx = currentTracks.indexOfFirst { it.id == _playbackState.value.currentTrackId }
                            if (currentIdx in currentTracks.indices) {
                                val track = currentTracks[currentIdx]
                                viewModelScope.launch(Dispatchers.IO) {
                                    val refreshedTrack = reResolveTrackStream(track)
                                    if (refreshedTrack.filePath.startsWith("http") && refreshedTrack.filePath != track.filePath) {
                                        withContext(Dispatchers.Main) {
                                            val list = currentTracks.toMutableList()
                                            list[currentIdx] = refreshedTrack
                                            currentTracks = list
                                            mediaPlayerController.updateTrackInQueue(currentIdx, refreshedTrack)
                                            if (!_playbackState.value.isPlaying) {
                                                mediaPlayerController.togglePlayPause()
                                            }
                                        }
                                    } else {
                                        withContext(Dispatchers.Main) {
                                            val videoId = onlineRepository.extractVideoId(track)
                                            if (videoId.isNotBlank()) {
                                                Log.w("MUESO_STREAM", "Direct stream re-resolve failed for '${track.title}'. Switching to YouTube Player fallback.")
                                                val fallbackTrack = track.copy(filePath = "online:$videoId")
                                                val list = currentTracks.toMutableList()
                                                list[currentIdx] = fallbackTrack
                                                currentTracks = list
                                                mediaPlayerController.updateTrackInQueue(currentIdx, fallbackTrack)
                                                mediaPlayerController.seekToIndex(currentIdx)
                                            }
                                        }
                                    }
                                }
                            }
                        } else if (isNetworkError) {
                            Log.w("MUESO_NET", "Playback error caused by network outage: ${event.message}. NOT auto-advancing, awaiting connection.")
                        } else if (isRecentUserAction || isTransientError) {
                            Log.d("MUESO_STREAM", "Ignoring transient error during rapid track switch: ${event.message}")
                        } else {
                            Log.w("MUESO_STREAM", "Playback error encountered: ${event.message}. Auto-advancing to next track.")
                            delay(500)
                            advanceToNextTrack()
                        }
                    }
                }
            }
        }
    }

    /**
     * Spotify-style "Recents": works out which playlist the queue came from (whatever screen
     * started it) and, after [RECENT_PLAY_MIN_MS] of real playback, stamps its lastPlayedAt.
     * While it keeps playing, the stamp is refreshed every [RECENT_PLAY_REFRESH_MS] so a long
     * session stays on top.
     */
    private fun observePlaylistRecency() {
        viewModelScope.launch {
            combine(
                activeQueue,
                _playlistTrackCount,
                _isPlaylistContext,
                _playbackState.map { it.currentTrackId }.distinctUntilChanged()
            ) { queue, count, isPlaylist, currentId ->
                if (!isPlaylist || currentId == null || queue.isEmpty()) return@combine null
                val head = queue.take(if (count > 0) count else queue.size).map { it.id }.toSet()
                if (currentId in head) head to currentId else null
            }
                .distinctUntilChanged { a, b -> a?.first == b?.first }
                .collectLatest { signature ->
                    _activePlaylistKey.value = signature?.let { (ids, currentId) ->
                        withContext(Dispatchers.IO) {
                            runCatching { playlistManager.findPlaylistKeyForQueue(ids, currentId) }.getOrNull()
                        }
                    }
                }
        }
        viewModelScope.launch {
            combine(_activePlaylistKey, _playbackState.map { it.isPlaying }.distinctUntilChanged()) { key, playing ->
                if (playing) key else null
            }
                .distinctUntilChanged()
                .collectLatest { key ->
                    if (key == null) return@collectLatest
                    delay(RECENT_PLAY_MIN_MS)
                    while (isActive) {
                        withContext(Dispatchers.IO) { runCatching { playlistManager.markPlaylistKeyPlayed(key) } }
                        delay(RECENT_PLAY_REFRESH_MS)
                    }
                }
        }
    }

    private var lastUserSkipTime: Long = 0
    private fun canManuallyChangeTrack(targetTrackId: Long?): Boolean {
        val state = _playbackState.value
        val currentTrackId = state.currentTrackId ?: return true
        if (targetTrackId == currentTrackId) return true

        if (skipAttemptGate.shouldRefuse(currentTrackId.toString(), state.currentPositionMs, state.durationMs)) {
            val context = com.akshay.musicplayer.AppContainer.getContext()
            SkipRefusalFeedback.playTone(context)
            publishSkipRefusal()
            return false
        }
        return true
    }

    fun playNextTrack() {
        lastUserSkipTime = System.currentTimeMillis()
        val curTrackId = _playbackState.value.currentTrackId
        val curIdx = if (curTrackId != null) currentTracks.indexOfFirst { it.id == curTrackId } else -1
        val isPlaylist = _isPlaylistContext.value && _playlistTrackCount.value > 0
        val playlistEndIdx = if (isPlaylist) _playlistTrackCount.value - 1 else currentTracks.size - 1
        // Next on the last song of a playlist (or of the queue) goes back to the first song,
        // whatever the repeat mode, instead of doing nothing.
        val wrapsToStart = curIdx >= 0 && curIdx >= playlistEndIdx && currentTracks.isNotEmpty()
        val nextIndex = if (wrapsToStart) 0 else curIdx + 1
        val targetTrackId = currentTracks.getOrNull(nextIndex)?.id
        if (targetTrackId != null && !canManuallyChangeTrack(targetTrackId)) return
        if (wrapsToStart) {
            playTrackAtIndex(0)
            return
        }
        advanceToNextTrack()
    }

    private fun publishSkipRefusal() {
        _skipRefusalEvents.value += 1L
    }

    private fun advanceToNextTrack() {
        lastUserSkipTime = System.currentTimeMillis()
        val curTrackId = _playbackState.value.currentTrackId
        val curIdx = if (curTrackId != null) currentTracks.indexOfFirst { it.id == curTrackId } else -1
        val isPlaylist = _isPlaylistContext.value && _playlistTrackCount.value > 0
        val playlistEndIdx = if (isPlaylist) _playlistTrackCount.value - 1 else currentTracks.size - 1

        if (isPlaylist && curIdx >= playlistEndIdx && _repeatMode.value == Player.REPEAT_MODE_ALL) {
            playTrackAtIndex(0)
            return
        }

        val nextIdx = curIdx + 1
        if (nextIdx in currentTracks.indices) {
            playTrackAtIndex(nextIdx)
        } else if (_repeatMode.value == Player.REPEAT_MODE_ALL && currentTracks.isNotEmpty()) {
            playTrackAtIndex(0)
        } else {
            viewModelScope.launch {
                mediaPlayerController.seekToNext()
            }
        }
    }

    fun setOfflineLibraryTab(tabIndex: Int) {
        _offlineLibraryTab.value = tabIndex
        sharedPreferences.edit().putInt("offline_library_tab", tabIndex).apply()
    }

    /**
     * The "previous" button (in-app, notification, lock screen, Bluetooth, car). The first press
     * replays the current song from the start, which counts as its rewind (see [RewindGate]).
     * After that it goes back in the queue, with the same wait as any other track change.
     */
    fun playPreviousTrack() {
        val state = _playbackState.value
        val currentTrackId = state.currentTrackId ?: return
        if (com.akshay.musicplayer.media.service.RewindGate.shouldRestartBeforeGoingBack(state.currentPositionMs)) {
            seekTo(0L)
            return
        }
        val previousIndex = findPreviousAllowedTrackIndex(currentTracks.indexOfFirst { it.id == currentTrackId })
        if (previousIndex == null) {
            seekTo(0L)
            return
        }
        if (!canManuallyChangeTrack(currentTracks[previousIndex].id)) return
        playTrackAtIndex(previousIndex)
    }

    private fun findPreviousAllowedTrackIndex(currentIndex: Int): Int? {
        if (currentIndex < 0) return null
        val earlier = (currentIndex - 1 downTo 0).firstOrNull { !blacklistManager.isBlocked(currentTracks[it]) }
        if (earlier != null || _repeatMode.value != Player.REPEAT_MODE_ALL) return earlier
        return (currentTracks.lastIndex downTo currentIndex + 1).firstOrNull { !blacklistManager.isBlocked(currentTracks[it]) }
    }

    private var originalUnshuffledTracks: List<TrackEntity>? = null

    fun playQueue(
        tracks: List<TrackEntity>,
        startIndex: Int = 0,
        isPlaylist: Boolean = true,
        shuffle: Boolean = isPlaylist && _isShuffleModeEnabled.value
    ): Boolean {
        val unshuffledPlayable = tracks.filterNot { blacklistManager.isBlocked(it) }.map { withPreferredVersion(it) }
        var playableTracks = unshuffledPlayable
        if (playableTracks.isEmpty()) {
            mediaPlayerController.pause()
            android.widget.Toast.makeText(
                com.akshay.musicplayer.AppContainer.getContext(),
                if (tracks.isEmpty()) "There are no tracks to play." else "All tracks in this queue are blocked.",
                android.widget.Toast.LENGTH_SHORT
            ).show()
            return false
        }

        val requestedTrackId = tracks.getOrNull(startIndex)?.id
            ?: playableTracks.firstOrNull()?.id
        if (requestedTrackId != null && !canManuallyChangeTrack(requestedTrackId)) return false

        val requestedTrack = tracks.getOrNull(startIndex)
        val startTrack = when {
            requestedTrack == null -> playableTracks.firstOrNull()
            !blacklistManager.isBlocked(requestedTrack) -> requestedTrack
            else -> tracks.drop((startIndex + 1).coerceAtLeast(0)).firstOrNull { !blacklistManager.isBlocked(it) }
                ?: if (_repeatMode.value == Player.REPEAT_MODE_ALL) {
                    tracks.take(startIndex.coerceAtLeast(0)).firstOrNull { !blacklistManager.isBlocked(it) }
                } else null
        }
        if (startTrack == null) {
            mediaPlayerController.pause()
            android.widget.Toast.makeText(
                com.akshay.musicplayer.AppContainer.getContext(),
                "No unblocked tracks are available after this selection.",
                android.widget.Toast.LENGTH_SHORT
            ).show()
            return false
        }
        var playableStartIndex = playableTracks.indexOfFirst { it.id == startTrack.id }.coerceAtLeast(0)
        if (shuffle && playableTracks.size > 1) {
            // Chosen song plays first, the rest of the playlist follows in random order.
            val first = playableTracks[playableStartIndex]
            playableTracks = listOf(first) + playableTracks.filterIndexed { i, _ -> i != playableStartIndex }.shuffled()
            playableStartIndex = 0
        }

        if (isPlaylist) {
            _isPlaylistContext.value = true
            _playlistTrackCount.value = playableTracks.size
            _currentPlayingPlaylist.value = null
        } else {
            _isPlaylistContext.value = false
            _playlistTrackCount.value = 0
            _currentPlayingPlaylist.value = null
        }
        originalUnshuffledTracks = if (shuffle && playableTracks.size > 1) unshuffledPlayable else null
        val target = playableTracks.getOrNull(playableStartIndex)
        _lyricsOffsetMs.value = target?.let { sharedPreferences.getLong("lyrics_offset_${it.id}", 0L) } ?: 0L
        lastUserSkipTime = System.currentTimeMillis()
        cancelRestoration()
        lastRequestedTrackId = target?.id
        val isOnline = target != null && (target.filePath.startsWith("online:") || isStreamUrlExpired(target.filePath))
        if (isOnline) {
            mediaPlayerController.showLoading(target)
            _resolvingTrackTitle.value = target.title
            _isResolvingTrack.value = true
        }
        currentTracks = playableTracks
        viewModelScope.launch(Dispatchers.IO) {
            val mutableTracks = playableTracks.toMutableList()
            if (playableStartIndex in mutableTracks.indices) {
                mutableTracks[playableStartIndex] = resolveTrack(mutableTracks[playableStartIndex])
            }

            withContext(Dispatchers.Main) {
                _isResolvingTrack.value = false
                _resolvingTrackTitle.value = null
                currentTracks = mutableTracks
                mediaPlayerController.setPlaylistAndPlay(currentTracks, playableStartIndex)
                prefetchAndKeepQueueAlive(playableStartIndex)
                warmNextTrack(playableStartIndex + 1)
            }
        }
        return true
    }

    fun playTrack(requested: TrackEntity, usePreferredVersion: Boolean = true) {
        val track = if (usePreferredVersion) withPreferredVersion(requested) else requested
        if (blacklistManager.isBlocked(track)) {
            android.widget.Toast.makeText(
                com.akshay.musicplayer.AppContainer.getContext(),
                "This track is on your blacklist.",
                android.widget.Toast.LENGTH_SHORT
            ).show()
            return
        }
        if (!canManuallyChangeTrack(track.id)) return
        playTrackJob?.cancel()
        activeCurrentStreamJob?.cancel()
        activeNextStreamJob?.cancel()
        originalUnshuffledTracks = null
        _lyricsOffsetMs.value = sharedPreferences.getLong("lyrics_offset_${track.id}", 0L)
        cancelRestoration()
        _isPlaylistContext.value = false
        _playlistTrackCount.value = 0
        _currentPlayingPlaylist.value = null
        if (_repeatMode.value == Player.REPEAT_MODE_ALL) {
            _repeatMode.value = Player.REPEAT_MODE_OFF
            mediaPlayerController.setRepeatMode(Player.REPEAT_MODE_OFF)
        }
        lastRequestedTrackId = track.id
        val isOnlineQueryPlaceholder = track.filePath.startsWith("online:") &&
                (track.filePath.removePrefix("online:").contains(" ") || track.filePath.removePrefix("online:").length != 11)
        if (isOnlineQueryPlaceholder) {
            mediaPlayerController.showLoading(track)
            _resolvingTrackTitle.value = track.title
            _isResolvingTrack.value = true
        }
        currentTracks = listOf(track)
        Log.d("MUESO_SYNC", "ViewModel playTrack: requested track.id=${track.id}")
        playTrackJob = viewModelScope.launch(Dispatchers.IO) {
            val resolved = if (isOnlineQueryPlaceholder) resolveTrack(track) else track

            withContext(Dispatchers.Main) {
                if (isOnlineQueryPlaceholder) {
                    _isResolvingTrack.value = false
                    _resolvingTrackTitle.value = null
                }
                currentTracks = listOf(resolved)
                mediaPlayerController.setPlaylistAndPlay(currentTracks, 0)
            }

            val isOnline = track.filePath.startsWith("online:") || track.filePath.startsWith("http")
            if (isOnline) {
                isFetchingMoreQueue = true
                try {
                    val recommendations = onlineRepository.getRelatedRecommendations(track)
                    val existingIds = currentTracks.map { it.id }.toSet()
                    val uniqueRecs = recommendations.filter { it.id !in existingIds }
                    if (uniqueRecs.isNotEmpty()) {
                        withContext(Dispatchers.Main) {
                            currentTracks = currentTracks + uniqueRecs
                            mediaPlayerController.appendTracksToQueue(uniqueRecs)
                            warmNextTrack(1)
                        }
                    }
                } catch (e: Exception) {
                    Log.e("MUESO_QUEUE", "Error fetching radio recommendations in playTrack", e)
                } finally {
                    isFetchingMoreQueue = false
                }
            }
        }
    }


    fun playTrackIfChanged(track: TrackEntity) {
        lastUserSkipTime = System.currentTimeMillis()
        Log.d("MUESO_SYNC", "ViewModel playTrackIfChanged: asked for ${track.id}. current=${_playbackState.value.currentTrackId}, isPlaying=${_playbackState.value.isPlaying}, lastRequested=$lastRequestedTrackId")
        // Only skip if this track is ALREADY actively playing or buffering
        if ((_playbackState.value.isPlaying || _playbackState.value.isBuffering) && (track.id == lastRequestedTrackId || track.id == _playbackState.value.currentTrackId)) {
            Log.d("MUESO_SYNC", "ViewModel playTrackIfChanged: already actively playing/buffering. SKIPPING.")
            return
        }
        val index = currentTracks.indexOfFirst { it.id == track.id }
        if (index >= 0) {
            playTrackAtIndex(index)
        } else {
            playTrack(track)
        }
    }

    fun playTrackAtIndex(index: Int) {
        lastUserSkipTime = System.currentTimeMillis()
        if (index >= 0 && index < currentTracks.size) {
            val selectedTrack = currentTracks[index]
            val trackIndex = if (blacklistManager.isBlocked(selectedTrack)) {
                findNextAllowedTrackIndex(index + 1)
            } else {
                index
            }
            if (trackIndex == null) {
                mediaPlayerController.pause()
                android.widget.Toast.makeText(
                    com.akshay.musicplayer.AppContainer.getContext(),
                    "No unblocked tracks are available in this queue.",
                    android.widget.Toast.LENGTH_SHORT
                ).show()
                return
            }
            if (trackIndex != index) {
                playTrackAtIndex(trackIndex)
                return
            }
            val track = currentTracks[trackIndex]
            lastRequestedTrackId = track.id
            if (trackIndex >= _playlistTrackCount.value) {
                // Stepped past the playlist boundary into radio recommendations
                _isPlaylistContext.value = false
                _playlistTrackCount.value = 0
            }

            // Immediately cut off playback of previous track while switching to next track
            mediaPlayerController.pause()

            // If mediaPlayerController doesn't have currentTracks loaded, set and play!
            if (mediaPlayerController.getCurrentQueue() != currentTracks) {
                mediaPlayerController.setPlaylistAndPlay(currentTracks, trackIndex)
                warmNextTrack(trackIndex + 1)
                return
            }

            val isUnresolvedOrExpired = track.filePath.startsWith("online:") &&
                    (track.filePath.removePrefix("online:").contains(" ") || track.filePath.removePrefix("online:").length != 11)
            if (isUnresolvedOrExpired) {
                Log.d("MUESO_SYNC", "ViewModel playTrackAtIndex: track at index $trackIndex is search query, resolving first...")
                mediaPlayerController.showLoading(track)
                _resolvingTrackTitle.value = track.title
                _isResolvingTrack.value = true
                activeCurrentStreamJob?.cancel()
                activeNextStreamJob?.cancel()
                lastPrefetchTrackId = track.id
                activeCurrentStreamJob = viewModelScope.launch(Dispatchers.IO) {
                    val resolved = resolveTrack(track)
                    if (lastPrefetchTrackId != track.id) {
                        Log.d("MUESO_SYNC", "ViewModel playTrackAtIndex: stale resolve for '${track.title}', discarding")
                        return@launch
                    }
                    withContext(Dispatchers.Main) {
                        _isResolvingTrack.value = false
                        _resolvingTrackTitle.value = null
                        val list = currentTracks.toMutableList()
                        if (trackIndex in list.indices && list[trackIndex].id == track.id) {
                            list[trackIndex] = resolved
                            currentTracks = list
                            mediaPlayerController.updateTrackInQueue(trackIndex, resolved)
                            mediaPlayerController.seekToIndex(trackIndex)
                            warmNextTrack(trackIndex + 1)
                        }
                    }
                }
            } else {
                mediaPlayerController.seekToIndex(trackIndex)
                warmNextTrack(trackIndex + 1)
            }
        }
    }

    fun requestPlayTrackAtIndex(index: Int) {
        val targetTrackId = currentTracks.getOrNull(index)?.id ?: return
        if (canManuallyChangeTrack(targetTrackId)) playTrackAtIndex(index)
    }

    private fun findNextAllowedTrackIndex(startIndex: Int): Int? {
        if (currentTracks.isEmpty()) return null
        val firstPass = (startIndex.coerceAtLeast(0)..currentTracks.lastIndex).firstOrNull { candidate ->
            currentTracks.getOrNull(candidate)?.let { !blacklistManager.isBlocked(it) } == true
        }
        if (firstPass != null) return firstPass
        if (_repeatMode.value == Player.REPEAT_MODE_ALL) {
            val wrapEnd = startIndex.coerceAtMost(currentTracks.size)
            return (0 until wrapEnd).firstOrNull { candidate ->
                currentTracks.getOrNull(candidate)?.let { !blacklistManager.isBlocked(it) } == true
            }
        }
        return null
    }

    fun moveInQueue(fromIndex: Int, toIndex: Int) {
        if (fromIndex < 0 || fromIndex >= currentTracks.size) return
        if (toIndex < 0 || toIndex >= currentTracks.size) return
        if (fromIndex == toIndex) return

        Log.d("MUESO_SYNC", "ViewModel moveInQueue: from=$fromIndex, to=$toIndex")

        val mutableList = currentTracks.toMutableList()
        val item = mutableList.removeAt(fromIndex)
        mutableList.add(toIndex, item)
        currentTracks = mutableList

        // Synchronize with ExoPlayer
        mediaPlayerController.moveQueueItem(fromIndex, toIndex)
    }

    fun removeFromQueue(trackId: Long, fallbackIndex: Int = -1) {
        val index = currentTracks.indexOfFirst { it.id == trackId }.takeIf { it != -1 } ?: fallbackIndex
        if (index < 0 || index >= currentTracks.size) return
        val currentTrackId = _playbackState.value.currentTrackId
        val currentIdx = currentTracks.indexOfFirst { it.id == currentTrackId }

        Log.d("MUESO_SYNC", "ViewModel removeFromQueue: trackId=$trackId, resolvedIndex=$index, track='${currentTracks[index].title}'")

        if (index == currentIdx) {
            advanceToNextTrack()
        }

        val mutableList = currentTracks.toMutableList()
        mutableList.removeAt(index)
        currentTracks = mutableList

        // Synchronize with ExoPlayer
        mediaPlayerController.removeQueueTrack(trackId, index)
    }

    fun removeFromQueue(index: Int) {
        if (index in currentTracks.indices) {
            removeFromQueue(currentTracks[index].id, index)
        }
    }

    fun togglePlayPause() {
        viewModelScope.launch {
            if (currentTracks.isNotEmpty()) {
                val curTrackId = _playbackState.value.currentTrackId
                val curIdx = if (curTrackId != null) {
                    currentTracks.indexOfFirst { it.id == curTrackId }.takeIf { it != -1 } ?: 0
                } else 0
                val curTrack = currentTracks.getOrNull(curIdx)

                val controllerState = mediaPlayerController.playbackState().value
                if (_playbackState.value.isPlaying || controllerState.isPlaying) {
                    mediaPlayerController.pause()
                    return@launch
                }

                val controllerQueue = mediaPlayerController.getCurrentQueue()
                val controllerCurrentId = controllerState.currentTrackId
                val isSameTrackActive = controllerCurrentId != null && controllerCurrentId == curTrack?.id && controllerQueue.isNotEmpty()

                if (!isSameTrackActive && curTrack != null) {
                    Log.i("MUESO_SYNC", "togglePlayPause: Controller inactive on '${curTrack.title}'. Starting playback via setPlaylistAndPlay")
                    mediaPlayerController.setPlaylistAndPlay(currentTracks, curIdx)
                    return@launch
                }
            }
            mediaPlayerController.togglePlayPause()
        }
    }

    /** Seeks within the current song. Returns false if the seek was refused by [RewindGate]. */
    fun seekTo(positionMs: Long): Boolean {
        val currentPositionMs = mediaPlayerController.playbackState().value.currentPositionMs
        val context = com.akshay.musicplayer.AppContainer.getContext()
        fun refuse(message: String): Boolean {
            SkipRefusalFeedback.playTone(context)
            publishSkipRefusal()
            android.widget.Toast.makeText(context, message, android.widget.Toast.LENGTH_SHORT).show()
            return false
        }
        when (val decision = com.akshay.musicplayer.media.service.RewindGate.check(currentPositionMs, positionMs)) {
            com.akshay.musicplayer.media.service.RewindGate.Decision.Refused ->
                return refuse("No rewinds left for this song. Let it play forward.")
            is com.akshay.musicplayer.media.service.RewindGate.Decision.ForwardWaiting -> {
                val secs = (decision.remainingMs + 999L) / 1000L
                return refuse("Fast-forward unlocks in ${secs}s. Try again then.")
            }
            com.akshay.musicplayer.media.service.RewindGate.Decision.ForwardRefused ->
                return refuse("You've already fast-forwarded this song.")
            com.akshay.musicplayer.media.service.RewindGate.Decision.AllowedUsedForward ->
                android.widget.Toast.makeText(context, "That was your fast-forward for this song.", android.widget.Toast.LENGTH_SHORT).show()
            is com.akshay.musicplayer.media.service.RewindGate.Decision.AllowedUsedRewind -> {
                if (decision.remaining == 0) {
                    android.widget.Toast.makeText(context, "That was your rewind for this song.", android.widget.Toast.LENGTH_SHORT).show()
                }
            }
            com.akshay.musicplayer.media.service.RewindGate.Decision.Allowed -> Unit
        }
        viewModelScope.launch {
            mediaPlayerController.seekTo(positionMs)
        }
        return true
    }

    fun getCurrentTrack(): TrackEntity? {
        val currentTrackId = _playbackState.value.currentTrackId ?: return null
        return currentTracks.find { it.id == currentTrackId }
    }

    fun getTrackAtIndex(index: Int): TrackEntity? {
        return if (index >= 0 && index < currentTracks.size) currentTracks[index] else null
    }

    fun getTotalTracks(): Int = currentTracks.size

    fun getUpcomingTrackCount(): Int {
        val currentId = _playbackState.value.currentTrackId ?: return currentTracks.size
        val currentIndex = currentTracks.indexOfFirst { it.id == currentId }
        return if (currentIndex >= 0) currentTracks.size - currentIndex - 1 else currentTracks.size
    }

    /**
     * Index of the playing (or about-to-play) track in [currentTracks], read fresh from the player
     * state. [currentTrackIndexState] is only kept up to date while something collects it, so its
     * cached value can be stale when the player screen isn't showing (e.g. queueing from a list).
     */
    private fun liveCurrentTrackIndex(): Int {
        val ids = listOfNotNull(
            lastRequestedTrackId,
            _playbackState.value.currentTrackId,
            mediaPlayerController.playbackState().value.currentTrackId
        )
        for (id in ids) {
            val idx = currentTracks.indexOfFirst { it.id == id }
            if (idx >= 0) return idx
        }
        return currentTrackIndexState.value.coerceIn(0, (currentTracks.size - 1).coerceAtLeast(0))
    }

    fun getCurrentTrackIndex(): Int {
        val currentTrackId = _playbackState.value.currentTrackId ?: return 0
        return currentTracks.indexOfFirst { it.id == currentTrackId }.takeIf { it >= 0 } ?: 0
    }

    // --- Repeat Mode ---
    // Single button: Default OFF.
    // 1st click: Repeat Once (REPEAT_MODE_ONE)
    // 2nd click: Repeat All (REPEAT_MODE_ALL) for playlists; or OFF for infinite radio queue
    // 3rd click: OFF
    // Repeat One is intentionally not offered: looping a single song is exactly what this app limits.
    // Repeat All is only offered for playlists long enough that it isn't a disguised loop.
    fun cycleRepeatMode(context: android.content.Context? = null) {
        val isPlaylist = _isPlaylistContext.value && _playlistTrackCount.value > 0
        val newMode = when (_repeatMode.value) {
            Player.REPEAT_MODE_OFF -> {
                if (isPlaylist && _playlistTrackCount.value >= MIN_TRACKS_FOR_REPEAT_ALL) {
                    Player.REPEAT_MODE_ALL
                } else {
                    context?.let {
                        val message = if (isPlaylist) {
                            "Repeat needs a playlist of at least $MIN_TRACKS_FOR_REPEAT_ALL songs"
                        } else {
                            "Repeat is unavailable in radio queue"
                        }
                        android.widget.Toast.makeText(it, message, android.widget.Toast.LENGTH_SHORT).show()
                    }
                    Player.REPEAT_MODE_OFF
                }
            }
            else -> Player.REPEAT_MODE_OFF
        }
        _repeatMode.value = newMode
        mediaPlayerController.setRepeatMode(newMode)
    }

    // --- Sleep Timer ---
    fun showSleepTimerSheet() {
        _showSleepTimerSheet.value = true
    }

    fun dismissSleepTimerSheet() {
        _showSleepTimerSheet.value = false
    }

    fun setSleepTimer(minutes: Int) {
        clearSleepTimerInternal()
        _activeSleepMode.value = SleepTimerMode.TIMER
        _sleepTimerMinutesLeft.value = minutes

        sleepTimerJob = viewModelScope.launch {
            var remaining = minutes
            while (isActive && remaining > 0) {
                delay(60_000L)
                remaining--
                _sleepTimerMinutesLeft.value = if (remaining > 0) remaining else null
            }
            if (isActive) {
                mediaPlayerController.pause()
                clearSleepTimerInternal()
            }
        }
    }

    fun setSleepAfterSong(trackId: Long) {
        clearSleepTimerInternal()
        _activeSleepMode.value = SleepTimerMode.AFTER_SONG
        _sleepAfterSongId.value = trackId
        com.akshay.musicplayer.media.service.MediaSessionBridge.shouldStopAfterTrack = { finishedId ->
            val shouldStop = _activeSleepMode.value == SleepTimerMode.AFTER_SONG && _sleepAfterSongId.value == finishedId
            if (shouldStop) {
                clearSleepTimerInternal()
            }
            shouldStop
        }
    }

    fun setSleepEndOfPlaylist() {
        clearSleepTimerInternal()
        _activeSleepMode.value = SleepTimerMode.END_OF_PLAYLIST
        com.akshay.musicplayer.media.service.MediaSessionBridge.shouldStopAfterTrack = { _ ->
            val isPlaylist = _isPlaylistContext.value && _playlistTrackCount.value > 0
            val playlistEndIdx = if (isPlaylist) _playlistTrackCount.value - 1 else currentTracks.size - 1
            val shouldStop = _activeSleepMode.value == SleepTimerMode.END_OF_PLAYLIST && getCurrentTrackIndex() >= playlistEndIdx
            if (shouldStop) {
                clearSleepTimerInternal()
            }
            shouldStop
        }
    }

    fun clearSleepTimer() {
        clearSleepTimerInternal()
    }

    private fun clearSleepTimerInternal() {
        sleepTimerJob?.cancel()
        sleepTimerJob = null
        _activeSleepMode.value = null
        _sleepTimerMinutesLeft.value = null
        _sleepAfterSongId.value = null
        com.akshay.musicplayer.media.service.MediaSessionBridge.shouldStopAfterTrack = null
    }

    private fun checkSleepAfterSong(finishedTrackId: Long) {
        if (_activeSleepMode.value == SleepTimerMode.AFTER_SONG &&
            _sleepAfterSongId.value == finishedTrackId) {
            // The target song just finished — pause
            android.util.Log.i("MUESO_SLEEP", "Sleep timer after song reached target finishedTrackId=$finishedTrackId. Pausing playback.")
            mediaPlayerController.pause()
            clearSleepTimerInternal()
        }
    }

    // --- Queue ---
    fun toggleQueueSheet() {
        _showQueueSheet.value = !_showQueueSheet.value
    }

    fun dismissQueueSheet() {
        _showQueueSheet.value = false
    }

    fun playNext(track: TrackEntity) {
        playNextTracks(listOf(track))
    }

    fun playNextTracks(tracks: List<TrackEntity>) {
        if (tracks.isEmpty()) return
        val currentIdx = liveCurrentTrackIndex()
        val insertIndex = (currentIdx + 1).coerceAtMost(currentTracks.size)
        val updated = currentTracks.toMutableList()
        updated.addAll(insertIndex, tracks)
        currentTracks = updated

        if (_isPlaylistContext.value) {
            _playlistTrackCount.value += tracks.size
        } else {
            _playlistTrackCount.value = 1 + tracks.size
            _isPlaylistContext.value = true
        }

        mediaPlayerController.insertTracksToQueue(insertIndex, tracks)
    }

    fun playShuffle(tracks: List<TrackEntity>): Boolean {
        if (tracks.isEmpty()) return false
        return playQueue(tracks, tracks.indices.random(), shuffle = true)
    }

    fun playOnlineShuffle(tracks: List<TrackEntity>, playlistInfo: SelectedOnlinePlaylist? = null): Boolean {
        if (tracks.isEmpty()) return false
        if (!playQueue(tracks, tracks.indices.random(), shuffle = true)) return false
        _currentPlayingPlaylist.value = playlistInfo
        return true
    }

    fun startMix(tracks: List<TrackEntity>) {
        if (tracks.isEmpty()) return
        viewModelScope.launch(Dispatchers.IO) {
            val seed = tracks.randomOrNull() ?: tracks.first()
            val recommendations = try {
                onlineRepository.getRelatedRecommendations(seed)
            } catch (e: Exception) {
                emptyList()
            }
            val initialMix = if (recommendations.isNotEmpty()) {
                val uniqueRecs = recommendations.filter { it.id != seed.id }
                listOf(seed) + uniqueRecs
            } else {
                tracks.shuffled()
            }
            withContext(Dispatchers.Main) {
                _isPlaylistContext.value = false
                _playlistTrackCount.value = 0
                playQueue(initialMix, 0)
            }
        }
    }

    fun addToQueue(track: TrackEntity) {
        addTracksToQueue(listOf(track))
    }

    /**
     * Ids of tracks the user added with "Add to queue" that haven't been reached yet. Used so a
     * new queued track lands after earlier queued ones but before the rest of the playlist.
     */
    private val userQueuedTrackIds = mutableSetOf<Long>()

    fun addTracksToQueue(tracks: List<TrackEntity>) {
        if (tracks.isEmpty()) return

        val currentIdx = liveCurrentTrackIndex()
        currentTracks.getOrNull(currentIdx)?.let { userQueuedTrackIds.remove(it.id) }

        // Insert right after the current track, behind any tracks the user already queued.
        var insertIndex = (currentIdx + 1).coerceAtMost(currentTracks.size)
        while (insertIndex < currentTracks.size && currentTracks[insertIndex].id in userQueuedTrackIds) {
            insertIndex++
        }

        val updated = currentTracks.toMutableList()
        updated.addAll(insertIndex, tracks)
        currentTracks = updated
        userQueuedTrackIds.addAll(tracks.map { it.id })

        if (_isPlaylistContext.value) {
            if (insertIndex <= _playlistTrackCount.value) _playlistTrackCount.value += tracks.size
        } else {
            _playlistTrackCount.value = 1 + tracks.size
            _isPlaylistContext.value = true
        }

        mediaPlayerController.insertTracksToQueue(insertIndex, tracks)
    }

    fun toggleShuffleMode() {
        val newMode = !_isShuffleModeEnabled.value
        setShuffleMode(newMode)
    }

    fun clearUpcomingQueue() {
        val currentIdx = liveCurrentTrackIndex()
        if (currentIdx < currentTracks.size - 1) {
            currentTracks = currentTracks.subList(0, currentIdx + 1)
            _playlistTrackCount.value = currentIdx + 1
            mediaPlayerController.clearUpcomingQueue(currentIdx)
        }
    }

    fun setShuffleMode(enabled: Boolean) {
        _isShuffleModeEnabled.value = enabled
        sharedPreferences.edit().putBoolean(KEY_SHUFFLE_ENABLED, enabled).apply()
        mediaPlayerController.setShuffleEnabled(enabled)

        if (currentTracks.isEmpty()) return
        val currentIdx = liveCurrentTrackIndex()
        if (currentIdx >= currentTracks.size) return

        val pastTracks = currentTracks.subList(0, currentIdx + 1)
        val upcomingTracks = currentTracks.subList(currentIdx + 1, currentTracks.size)

        if (enabled) {
            if (upcomingTracks.size > 1) {
                if (originalUnshuffledTracks == null) {
                    originalUnshuffledTracks = currentTracks.toList()
                }
                val shuffledUpcoming = upcomingTracks.shuffled()
                val newTracks = pastTracks + shuffledUpcoming
                currentTracks = newTracks
                mediaPlayerController.clearUpcomingQueue(currentIdx)
                mediaPlayerController.insertTracksToQueue(currentIdx + 1, shuffledUpcoming)
            }
        } else {
            originalUnshuffledTracks?.let { orig ->
                val curTrackId = currentTracks.getOrNull(currentIdx)?.id
                if (curTrackId != null) {
                    val origCurrentIdx = orig.indexOfFirst { it.id == curTrackId }
                    val restoredUpcoming = if (origCurrentIdx >= 0 && origCurrentIdx < orig.size - 1) {
                        orig.subList(origCurrentIdx + 1, orig.size)
                    } else {
                        emptyList()
                    }
                    if (restoredUpcoming.isNotEmpty()) {
                        val newTracks = pastTracks + restoredUpcoming
                        currentTracks = newTracks
                        mediaPlayerController.clearUpcomingQueue(currentIdx)
                        mediaPlayerController.insertTracksToQueue(currentIdx + 1, restoredUpcoming)
                    }
                }
                originalUnshuffledTracks = null
            }
        }
    }

    fun forceRefreshAll(context: android.content.Context) {
        val editor = sharedPreferences.edit()
        val keys = sharedPreferences.all.keys.filter {
            it.startsWith("curated_cache_") || it.startsWith("custom_lyrics_") || it.startsWith("lyrics_offset_")
        }
        for (k in keys) {
            editor.remove(k)
        }
        editor.apply()
        _lyricsOffsetMs.value = 0L

        playlistManager.refreshAllPlaylistArtworks()
        loadLocalTracks(forceReload = true)
        android.widget.Toast.makeText(context, "App refreshed! Lyrics, offsets & caches reset.", android.widget.Toast.LENGTH_SHORT).show()
    }

    fun getQueueTracks(): List<TrackEntity> = currentTracks

}

private const val KEY_SHUFFLE_ENABLED = "shuffle_enabled"

/** A playlist counts as "played" (for Recents ordering) after this much real playback. */
private const val RECENT_PLAY_MIN_MS = 10_000L
/** While a playlist keeps playing, its Recents stamp is refreshed this often. */
private const val RECENT_PLAY_REFRESH_MS = 15 * 60_000L
