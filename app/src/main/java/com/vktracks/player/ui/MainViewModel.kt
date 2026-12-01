package com.vktracks.player.ui

import android.app.Application
import android.content.ComponentName
import android.content.Intent
import android.net.Uri
import android.util.Log
import java.io.File
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.vktracks.player.data.api.LrclibApiClient
import com.vktracks.player.data.api.TrackMetadataMatcher
import com.vktracks.player.data.api.VkApiClient
import com.vktracks.player.data.api.VkAuthManager
import com.vktracks.player.data.cache.CachePlaylistWorker
import com.vktracks.player.data.cache.MediaCacheManager
import com.vktracks.player.audio.EqualizerPreset
import com.vktracks.player.audio.EqualizerPresets
import com.vktracks.player.data.downloader.PendingDownloadWorker
import com.vktracks.player.data.downloader.TrackDownloader
import com.vktracks.player.data.settings.PlayerSettingsManager
import com.vktracks.player.data.local.AppDatabase
import com.vktracks.player.data.local.CachedPlaylistEntity
import com.vktracks.player.data.local.CachedPlaylistTrackEntity
import com.vktracks.player.data.local.LyricsEntity
import com.vktracks.player.data.local.PlaylistCoverEntity
import com.vktracks.player.data.local.TrackEntity
import com.vktracks.player.data.local.toEntityPreserveDefaults
import com.vktracks.player.data.local.toLyrics
import com.vktracks.player.data.local.toPendingDownload
import com.vktracks.player.data.local.toPlaylist
import com.vktracks.player.data.local.toTrack
import com.vktracks.player.data.model.AppUpdateInfo
import com.vktracks.player.data.model.Artist
import com.vktracks.player.data.model.ArtistDetail
import com.vktracks.player.data.model.AudioPaginationHelper
import com.vktracks.player.data.model.CatalogBlock
import com.vktracks.player.data.model.CatalogButtonItem
import com.vktracks.player.data.model.Lyrics
import com.vktracks.player.data.model.Playlist
import com.vktracks.player.data.model.RadioStation
import com.vktracks.player.data.model.SearchResult
import com.vktracks.player.data.model.StreamMix
import com.vktracks.player.data.model.Track
import com.vktracks.player.data.model.VkMixSettings
import com.vktracks.player.data.model.VkMixSettingsSchema
import com.vktracks.player.data.updater.UpdateChecker
import com.vktracks.player.service.PlaybackService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.WebSocket
import java.util.concurrent.ConcurrentHashMap

class MainViewModel(application: Application) : AndroidViewModel(application) {

    val database = AppDatabase.getInstance(application)
    val authManager = VkAuthManager(application)
    val apiClient = VkApiClient(authManager)
    val downloader = TrackDownloader(application, database)
    val updateChecker = UpdateChecker(application)
    val lrclibApiClient = LrclibApiClient()

    val isAuthorized = authManager.authState

    private val _myTracks = MutableStateFlow<List<Track>>(emptyList())
    val myTracks: StateFlow<List<Track>> = _myTracks.asStateFlow()

    private val _isLoadingMoreTracks = MutableStateFlow(false)
    val isLoadingMoreTracks: StateFlow<Boolean> = _isLoadingMoreTracks.asStateFlow()
    private var myAudiosOffset = 0
    private var canLoadMoreTracks = true
    private var isLoadingMoreJob: Job? = null

    private val _playlists = MutableStateFlow<List<Playlist>>(emptyList())
    val playlists: StateFlow<List<Playlist>> = _playlists.asStateFlow()

    private val _radioTracks = MutableStateFlow<List<Track>>(emptyList())
    val radioTracks: StateFlow<List<Track>> = _radioTracks.asStateFlow()

    private val _recommendations = MutableStateFlow<List<Track>>(emptyList())
    val recommendations: StateFlow<List<Track>> = _recommendations.asStateFlow()

    private val _searchResults = MutableStateFlow<List<Track>>(emptyList())
    val searchResults: StateFlow<List<Track>> = _searchResults.asStateFlow()

    private val _searchPlaylists = MutableStateFlow<List<Playlist>>(emptyList())
    val searchPlaylists: StateFlow<List<Playlist>> = _searchPlaylists.asStateFlow()

    private val _searchArtists = MutableStateFlow<List<Artist>>(emptyList())
    val searchArtists: StateFlow<List<Artist>> = _searchArtists.asStateFlow()

    private val _likedTrackIds = MutableStateFlow<Set<String>>(emptySet())
    val likedTrackIds: StateFlow<Set<String>> = _likedTrackIds.asStateFlow()

    private val _isSearching = MutableStateFlow(false)
    val isSearching: StateFlow<Boolean> = _isSearching.asStateFlow()
    private val _searchQuery = MutableStateFlow("")
    val searchQuery: StateFlow<String> = _searchQuery.asStateFlow()
    private var searchJob: Job? = null

    private val _vkMixSettings = MutableStateFlow(VkMixSettings())
    val vkMixSettings: StateFlow<VkMixSettings> = _vkMixSettings.asStateFlow()

    private val _vkMixSchema = MutableStateFlow<VkMixSettingsSchema?>(null)
    val vkMixSchema: StateFlow<VkMixSettingsSchema?> = _vkMixSchema.asStateFlow()

    private val _isLoadingMixSettings = MutableStateFlow(false)
    val isLoadingMixSettings: StateFlow<Boolean> = _isLoadingMixSettings.asStateFlow()

    private val _mixSettingsError = MutableStateFlow<String?>(null)
    val mixSettingsError: StateFlow<String?> = _mixSettingsError.asStateFlow()

    @Volatile
    private var isVkMixQueueActive: Boolean = false
    private var mixAppendJob: Job? = null

    private val playlistTracksCache = ConcurrentHashMap<String, List<Track>>()

    private val _selectedPlaylist = MutableStateFlow<Playlist?>(null)
    val selectedPlaylist: StateFlow<Playlist?> = _selectedPlaylist.asStateFlow()

    private val _selectedPlaylistTracks = MutableStateFlow<List<Track>>(emptyList())
    val selectedPlaylistTracks: StateFlow<List<Track>> = _selectedPlaylistTracks.asStateFlow()

    private val _isLoadingPlaylistTracks = MutableStateFlow(false)
    val isLoadingPlaylistTracks: StateFlow<Boolean> = _isLoadingPlaylistTracks.asStateFlow()

    private val _selectedArtist = MutableStateFlow<Artist?>(null)
    val selectedArtist: StateFlow<Artist?> = _selectedArtist.asStateFlow()

    private val _selectedArtistDetail = MutableStateFlow<ArtistDetail?>(null)
    val selectedArtistDetail: StateFlow<ArtistDetail?> = _selectedArtistDetail.asStateFlow()

    private val _isLoadingArtistDetail = MutableStateFlow(false)
    val isLoadingArtistDetail: StateFlow<Boolean> = _isLoadingArtistDetail.asStateFlow()

    private val _isLoading = MutableStateFlow(false)
    val isLoading: StateFlow<Boolean> = _isLoading.asStateFlow()

    private val _libraryError = MutableStateFlow<String?>(null)
    val libraryError: StateFlow<String?> = _libraryError.asStateFlow()

    private val _searchError = MutableStateFlow<String?>(null)
    val searchError: StateFlow<String?> = _searchError.asStateFlow()

    private val _playlistError = MutableStateFlow<String?>(null)
    val playlistError: StateFlow<String?> = _playlistError.asStateFlow()

    private val _toastEvents = MutableSharedFlow<String>(extraBufferCapacity = 16)
    val toastEvents: SharedFlow<String> = _toastEvents.asSharedFlow()

    private fun showToast(message: String) {
        _toastEvents.tryEmit(message)
    }

    private val _currentLyrics = MutableStateFlow<Lyrics?>(null)
    val currentLyrics: StateFlow<Lyrics?> = _currentLyrics.asStateFlow()

    private val _isLyricsLoading = MutableStateFlow(false)
    val isLyricsLoading: StateFlow<Boolean> = _isLyricsLoading.asStateFlow()

    private val _availableUpdate = MutableStateFlow<AppUpdateInfo?>(null)
    val availableUpdate: StateFlow<AppUpdateInfo?> = _availableUpdate.asStateFlow()

    val updateProgress: StateFlow<Int> = com.vktracks.player.data.updater.UpdateDownloadService.progressFlow

    // Слушатели плеера
    val currentTrack = PlaybackService.currentTrack
    val currentQueue = PlaybackService.currentQueueFlow
    val isPlaying = PlaybackService.isPlaying
    val currentPosMs = PlaybackService.currentPositionMs
    val durationMs = PlaybackService.durationMs
    val isShuffle = PlaybackService.isShuffle
    val repeatMode = PlaybackService.repeatMode

    // Быстрый In-Memory реактивный кэш разрешенных обложек (для предотвращения исчезновения обложек в списках)
    private val _resolvedCovers = MutableStateFlow<Map<String, String>>(emptyMap())
    val resolvedCovers: StateFlow<Map<String, String>> = _resolvedCovers.asStateFlow()

    // Полноэкранный плеер
    private val _showFullPlayer = MutableStateFlow(false)
    val showFullPlayer: StateFlow<Boolean> = _showFullPlayer.asStateFlow()

    fun openFullPlayer() {
        if (PlaybackService.currentTrack.value != null) {
            _showFullPlayer.value = true
        }
    }

    fun closeFullPlayer() {
        _showFullPlayer.value = false
    }

    // Офлайн треки из локальной базы Room (с проверкой физического наличия файла на диске / в MediaStore)
    val downloadedTracks: StateFlow<List<Track>> = database.trackDao().getDownloadedTracks()
        .map { list ->
            val appCtx = getApplication<Application>()
            val missingIds = mutableListOf<String>()
            val validTracks = list.mapNotNull { entity ->
                val path = entity.localFilePath
                val exists = when {
                    path.isNullOrBlank() -> false
                    path.startsWith("content://") -> try {
                        appCtx.contentResolver.openAssetFileDescriptor(android.net.Uri.parse(path), "r")?.use { true } ?: false
                    } catch (_: Exception) {
                        false
                    }
                    else -> File(path).exists()
                }
                if (exists) {
                    entity.toTrack()
                } else {
                    missingIds.add(entity.id)
                    null
                }
            }
            for (missingId in missingIds) {
                try {
                    database.trackDao().removeDownload(missingId)
                } catch (_: Exception) {}
            }
            validTracks
        }
        .flowOn(Dispatchers.IO)
        .distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.Lazily, emptyList())

    val downloadedTrackIds: StateFlow<Set<String>> = downloadedTracks
        .map { list -> list.map { it.fullId }.toSet() }
        .distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.Lazily, emptySet())

    val pendingDownloadsCount: StateFlow<Int> = database.pendingDownloadDao().observePendingCount()
        .distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.Lazily, 0)

    // Кэш-менеджер потоков (VKX & Murglar)
    val cacheManager = MediaCacheManager.getInstance(application)

    // Внутренний оффлайн-кеш (плейлисты и закреплённые треки)
    val offlinePlaylists: StateFlow<List<Playlist>> = database.offlineDao().observeCachedPlaylists()
        .map { list -> list.map { it.toPlaylist() } }
        .distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.Lazily, emptyList())

    val cachedTracks: StateFlow<List<Track>> = database.offlineDao().observeCachedTracks()
        .map { entities ->
            val staleIds = mutableListOf<String>()
            val valid = entities.mapNotNull { entity ->
                if (cacheManager.isTrackPinned(entity.id)) {
                    entity.toTrack().copy(isCached = true)
                } else {
                    staleIds.add(entity.id)
                    null
                }
            }
            for (staleId in staleIds) {
                try {
                    database.offlineDao().markTrackCached(staleId, false, 0L)
                } catch (_: Exception) {}
            }
            valid
        }
        .flowOn(Dispatchers.IO)
        .distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.Lazily, emptyList())

    val cachedTrackIds: StateFlow<Set<String>> = cachedTracks
        .map { list -> list.map { it.fullId }.toSet() }
        .distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.Lazily, emptySet())

    val offlineTracks: StateFlow<List<Track>> = combine(downloadedTracks, cachedTracks) { downloaded, cached ->
        val map = LinkedHashMap<String, Track>()
        val cachedIds = cached.map { it.fullId }.toHashSet()
        for (d in downloaded) {
            map[d.fullId] = if (cachedIds.contains(d.fullId)) d.copy(isCached = true) else d
        }
        for (c in cached) {
            if (!map.containsKey(c.fullId)) {
                map[c.fullId] = c
            }
        }
        map.values.toList()
    }
        .distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.Lazily, emptyList())

    val cachingPlaylistProgress: StateFlow<Map<String, Pair<Int, Int>>> = CachePlaylistWorker.progressFlow
    val isWaitingForNetwork: StateFlow<Boolean> = PlaybackService.isWaitingForNetwork

    private val _cacheSizeDisplay = MutableStateFlow(cacheManager.getFormattedCacheSize())
    val cacheSizeDisplay: StateFlow<String> = _cacheSizeDisplay.asStateFlow()
    private val _isCacheEnabled = MutableStateFlow(cacheManager.isCacheEnabled())
    val isCacheEnabled: StateFlow<Boolean> = _isCacheEnabled.asStateFlow()
    private val _maxCacheMb = MutableStateFlow(cacheManager.getMaxCacheMb())
    val maxCacheMb: StateFlow<Int> = _maxCacheMb.asStateFlow()
    private val _isCacheAllPlayed = MutableStateFlow(cacheManager.isCacheAllPlayed())
    val isCacheAllPlayed: StateFlow<Boolean> = _isCacheAllPlayed.asStateFlow()
    private val _isCacheOnlyFavorites = MutableStateFlow(cacheManager.isCacheOnlyFavorites())
    val isCacheOnlyFavorites: StateFlow<Boolean> = _isCacheOnlyFavorites.asStateFlow()

    fun setCacheAllPlayed(enabled: Boolean) {
        cacheManager.setCacheAllPlayed(enabled)
        _isCacheAllPlayed.value = enabled
    }

    fun setCacheOnlyFavorites(enabled: Boolean) {
        cacheManager.setCacheOnlyFavorites(enabled)
        cacheManager.setCacheAllPlayed(!enabled)
        _isCacheOnlyFavorites.value = enabled
        _isCacheAllPlayed.value = !enabled
    }

    // Настройки воспроизведения и Bluetooth
    val playerSettings = PlayerSettingsManager.getInstance(application)
    private val _isBtAutoResume = MutableStateFlow(playerSettings.isBtAutoResumeEnabled)
    val isBtAutoResume: StateFlow<Boolean> = _isBtAutoResume.asStateFlow()

    private val _isBtAutoPause = MutableStateFlow(playerSettings.isBtAutoPauseEnabled)
    val isBtAutoPause: StateFlow<Boolean> = _isBtAutoPause.asStateFlow()

    private val _isSoftFading = MutableStateFlow(playerSettings.isSoftFadingEnabled)
    val isSoftFading: StateFlow<Boolean> = _isSoftFading.asStateFlow()

    private val _isAutoResumeWifiOnly = MutableStateFlow(playerSettings.isAutoResumeWifiOnly)
    val isAutoResumeWifiOnly: StateFlow<Boolean> = _isAutoResumeWifiOnly.asStateFlow()

    private val _isEqEnabled = MutableStateFlow(playerSettings.isEqEnabled)
    val isEqEnabled: StateFlow<Boolean> = _isEqEnabled.asStateFlow()

    private val _eqPresetId = MutableStateFlow(playerSettings.eqPresetId)
    val eqPresetId: StateFlow<String> = _eqPresetId.asStateFlow()

    private val _eqBandGains = MutableStateFlow(playerSettings.eqBandGains.toList())
    val eqBandGains: StateFlow<List<Float>> = _eqBandGains.asStateFlow()

    fun setEqEnabled(enabled: Boolean) {
        playerSettings.isEqEnabled = enabled
        _isEqEnabled.value = enabled
        PlaybackService.updateEqualizer(enabled, _eqBandGains.value.toFloatArray())
    }

    fun selectEqPreset(preset: EqualizerPreset) {
        val copy = preset.gainsDb.copyOf()
        playerSettings.eqPresetId = preset.id
        playerSettings.eqBandGains = copy
        _eqPresetId.value = preset.id
        _eqBandGains.value = copy.toList()
        if (!_isEqEnabled.value && preset.id != EqualizerPresets.FLAT_PRESET_ID) {
            playerSettings.isEqEnabled = true
            _isEqEnabled.value = true
        }
        PlaybackService.updateEqualizer(_isEqEnabled.value, copy)
    }

    fun setEqBandGain(bandIndex: Int, gainDb: Float) {
        if (bandIndex !in 0 until EqualizerPresets.BAND_COUNT) return
        val updated = _eqBandGains.value.toMutableList()
        updated[bandIndex] = gainDb.coerceIn(EqualizerPresets.MIN_GAIN_DB, EqualizerPresets.MAX_GAIN_DB)
        val arr = updated.toFloatArray()
        playerSettings.eqBandGains = arr
        playerSettings.eqPresetId = EqualizerPresets.CUSTOM_PRESET_ID
        _eqBandGains.value = updated
        _eqPresetId.value = EqualizerPresets.CUSTOM_PRESET_ID
        PlaybackService.updateEqualizer(_isEqEnabled.value, arr)
    }

    fun resetEqualizer() {
        val flat = EqualizerPresets.findById(EqualizerPresets.FLAT_PRESET_ID) ?: return
        val zeros = flat.gainsDb.copyOf()
        playerSettings.eqPresetId = flat.id
        playerSettings.eqBandGains = zeros
        _eqPresetId.value = flat.id
        _eqBandGains.value = zeros.toList()
        PlaybackService.updateEqualizer(_isEqEnabled.value, zeros)
    }

    fun setBtAutoResume(enabled: Boolean) {
        playerSettings.isBtAutoResumeEnabled = enabled
        _isBtAutoResume.value = enabled
    }

    fun setBtAutoPause(enabled: Boolean) {
        playerSettings.isBtAutoPauseEnabled = enabled
        _isBtAutoPause.value = enabled
    }

    fun setSoftFading(enabled: Boolean) {
        playerSettings.isSoftFadingEnabled = enabled
        _isSoftFading.value = enabled
    }

    fun setAutoResumeWifiOnly(enabled: Boolean) {
        playerSettings.isAutoResumeWifiOnly = enabled
        _isAutoResumeWifiOnly.value = enabled
        if (pendingDownloadsCount.value > 0) {
            PendingDownloadWorker.enqueue(getApplication(), replace = true)
        }
    }

    fun clearPendingDownloads() {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                database.pendingDownloadDao().clearAll()
                downloader.cleanupStalePartials(maxAgeMs = 0L)
                PendingDownloadWorker.cancel(getApplication())
                showToast("Очередь докачки очищена")
            } catch (_: Exception) {}
        }
    }

    // История прослушивания
    val historyTracks: StateFlow<List<Track>> = database.trackDao().getHistoryTracks()
        .map { list -> list.map { it.toTrack() } }
        .distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.Lazily, emptyList())

    init {
        initMediaController()

        viewModelScope.launch {
            authManager.authState.collect { auth ->
                if (auth) {
                    loadLibrary()
                    loadPersonalRadio()
                    launch(Dispatchers.IO) {
                        try {
                            if (database.pendingDownloadDao().getAllPending().isNotEmpty()) {
                                PendingDownloadWorker.enqueue(getApplication())
                            }
                            if (database.offlineDao().getCachedPlaylistsList().isNotEmpty()) {
                                CachePlaylistWorker.enqueue(getApplication())
                            }
                        } catch (_: Exception) {}
                    }
                } else {
                    clearSessionState()
                }
            }
        }

        // Уведомление пользователя при переходе плеера в ожидание сети в дороге
        var wasWaitingNetwork = false
        viewModelScope.launch {
            isWaitingForNetwork.collect { waiting ->
                if (waiting && !wasWaitingNetwork) {
                    showToast("Потеряна связь — воспроизведение продолжится при появлении сети")
                }
                wasWaitingNetwork = waiting
            }
        }

        // Предзагрузка сохраненных обложек из базы данных Room в память для мгновенного показа в списках
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val cached = database.trackDao().getAllCachedCovers()
                val map = cached.mapNotNull { tuple ->
                    tuple.coverUrl?.takeIf { it.isNotEmpty() }?.let { tuple.id to it }
                }.toMap()
                apiClient.preloadCovers(map)
                _resolvedCovers.update { it + map }
            } catch (_: Exception) {}
        }

        // Автоматическая подгрузка текста песни и фоновое разрешение обложки при смене трека (в очереди/автопереходе)
        var lastLyricsTrackId: String? = null
        viewModelScope.launch {
            currentTrack.collect { track ->
                if (track != null) {
                    if (track.fullId != lastLyricsTrackId) {
                        lastLyricsTrackId = track.fullId
                        loadLyrics(track)
                        maybeAppendVkMixTracks(track)
                    }
                    if (!track.coverUrl.isNullOrEmpty() && _resolvedCovers.value[track.fullId] != track.coverUrl) {
                        _resolvedCovers.update { it + (track.fullId to track.coverUrl) }
                    } else if (track.coverUrl.isNullOrEmpty() && !track.isLocal) {
                        launch(Dispatchers.IO) {
                            val cover = apiClient.resolveTrackCover(track)
                            if (!cover.isNullOrEmpty()) {
                                _resolvedCovers.update { it + (track.fullId to cover) }
                                try {
                                    database.trackDao().updateCover(track.fullId, cover)
                                } catch (_: Exception) {}
                                ensurePlaybackService { service ->
                                    service.updateTrackCover(track.fullId, cover)
                                }
                            }
                        }
                    }
                } else {
                    lastLyricsTrackId = null
                    _currentLyrics.value = null
                    _isLyricsLoading.value = false
                }
            }
        }

        // Проверка автообновления
        checkForUpdates()
    }

    private var mediaController: MediaController? = null

    private fun initMediaController() {
        try {
            val context = getApplication<Application>()
            val sessionToken = SessionToken(context, ComponentName(context, PlaybackService::class.java))
            val controllerFuture = MediaController.Builder(context, sessionToken).buildAsync()
            controllerFuture.addListener({
                try {
                    mediaController = controllerFuture.get()
                    android.util.Log.d("MainViewModel", "MediaController bound to PlaybackService successfully")
                } catch (e: Exception) {
                    android.util.Log.e("MainViewModel", "Failed to get MediaController", e)
                }
            }, ContextCompat.getMainExecutor(context))
        } catch (e: Exception) {
            android.util.Log.e("MainViewModel", "Failed to init MediaController", e)
        }
    }

    private fun ensurePlaybackService(onReady: (PlaybackService) -> Unit) {
        val current = PlaybackService.instance
        if (current != null) {
            onReady(current)
            return
        }
        val context = getApplication<Application>()
        try {
            val intent = Intent(context, PlaybackService::class.java)
            ContextCompat.startForegroundService(context, intent)
        } catch (e: Exception) {
            android.util.Log.e("MainViewModel", "Failed to start PlaybackService", e)
        }
        viewModelScope.launch {
            for (i in 1..25) {
                delay(60)
                PlaybackService.instance?.let {
                    onReady(it)
                    return@launch
                }
            }
            android.util.Log.e("MainViewModel", "PlaybackService failed to become ready after 1.5s")
        }
    }

    fun onAuthSuccess() {
        viewModelScope.launch {
            try {
                val profile = apiClient.getUserProfile()
                if (profile != null) {
                    val token = authManager.getAccessToken() ?: ""
                    val userId = authManager.getUserId()
                    authManager.saveAuthData(token, userId, profile.first, profile.second)
                }
            } catch (_: Exception) {}
            loadLibrary()
            loadPersonalRadio()
        }
    }

    fun logout() {
        authManager.logout()
        clearSessionState()
    }

    private fun clearSessionState() {
        isLoadingMoreJob?.cancel()
        libraryPreloadJob?.cancel()
        searchJob?.cancel()
        radioMetadataJob?.cancel()
        mixAppendJob?.cancel()
        isVkMixQueueActive = false
        studio21WebSocket?.close(1000, "Logout")
        studio21WebSocket = null

        myAudiosOffset = 0
        canLoadMoreTracks = false
        _myTracks.value = emptyList()
        _playlists.value = emptyList()
        _likedTrackIds.value = emptySet()
        _radioTracks.value = emptyList()
        _vkMixSchema.value = null
        _vkMixSettings.value = VkMixSettings()
        _mixSettingsError.value = null
        _isLoadingMixSettings.value = false
        _recommendations.value = emptyList()
        _searchResults.value = emptyList()
        _searchPlaylists.value = emptyList()
        _searchArtists.value = emptyList()
        _selectedPlaylist.value = null
        _selectedPlaylistTracks.value = emptyList()
        _selectedArtist.value = null
        _selectedArtistDetail.value = null
        _libraryError.value = null
        _searchError.value = null
        _playlistError.value = null
        playlistTracksCache.clear()
        VkApiClient.clearCaches()
        PendingDownloadWorker.cancel(getApplication())
    }

    fun loadLibrary() {
        isLoadingMoreJob?.cancel()
        viewModelScope.launch {
            _isLoading.value = true
            _libraryError.value = null
            myAudiosOffset = 0
            canLoadMoreTracks = true
            try {
                val page = apiClient.getMyAudios(0, 100)
                val firstPage = AudioPaginationHelper.mergePage(emptyList(), 0, page, pageSize = 100)
                val audios = firstPage.tracks
                myAudiosOffset = firstPage.nextOffset
                canLoadMoreTracks = firstPage.hasMore
                _myTracks.value = audios
                preloadLibraryCovers(audios)
                _likedTrackIds.value = audios.map { it.fullId }.toSet()

                val fetchedPlaylists = apiClient.getPlaylists(0, 100)
                val customCovers = withContext(Dispatchers.IO) {
                    try {
                        database.playlistCoverDao().getAll().associate { it.playlistId to it.localCoverPath }
                    } catch (_: Exception) {
                        emptyMap()
                    }
                }
                _playlists.value = fetchedPlaylists.map { pl ->
                    val localCover = customCovers[pl.fullId]
                    val fileExists = localCover?.let {
                        val path = Uri.parse(it).path
                        path != null && File(path).exists()
                    } ?: false
                    if (fileExists) pl.copy(coverUrl = localCover) else pl
                }

                _recommendations.value = apiClient.getRecommendations(0, 50)
            } catch (e: Exception) {
                Log.w("MainViewModel", "Failed to load library", e)
                if (_myTracks.value.isEmpty() && _playlists.value.isEmpty()) {
                    _libraryError.value = "Не удалось загрузить медиатеку. Проверьте подключение к интернету."
                } else {
                    showToast("Не удалось обновить медиатеку")
                }
            } finally {
                _isLoading.value = false
            }
        }
    }

    fun playNextInQueue(track: Track) {
        enqueueResolvedTrack(track) { service, resolved ->
            service.playNextInQueue(resolved)
        }
    }

    fun addToQueueEnd(track: Track) {
        enqueueResolvedTrack(track) { service, resolved ->
            service.addToQueueEnd(resolved)
        }
    }

    private fun enqueueResolvedTrack(track: Track, enqueue: (PlaybackService, Track) -> Unit) {
        if (track.isRestricted && !track.isLocal) {
            showToast("Воспроизведение недоступно: ${track.displayRestriction}")
            return
        }
        viewModelScope.launch {
            val resolved = if (track.streamUrl.isEmpty() && !track.isLocal) {
                apiClient.resolveTrack(track)
            } else {
                track
            }
            if (!PlaybackService.isTrackPlayable(resolved)) {
                showToast("Не удалось получить аудиопоток трека")
                return@launch
            }
            ensurePlaybackService { service ->
                enqueue(service, resolved)
            }
        }
    }

    fun moveQueueItem(fromIndex: Int, toIndex: Int) {
        ensurePlaybackService { service ->
            service.moveQueueItem(fromIndex, toIndex)
        }
    }

    fun removeQueueItem(index: Int) {
        ensurePlaybackService { service ->
            service.removeQueueItem(index)
        }
    }

    fun createPlaylist(title: String, description: String = "", onCreated: ((Playlist) -> Unit)? = null) {
        viewModelScope.launch {
            _isLoading.value = true
            try {
                val pl = apiClient.createPlaylist(title, description)
                if (pl != null) {
                    _playlists.value = listOf(pl) + _playlists.value
                    onCreated?.invoke(pl)
                }
            } catch (_: Exception) {}
            _isLoading.value = false
        }
    }

    fun addTrackToPlaylist(playlist: Playlist, track: Track, onResult: ((Boolean) -> Unit)? = null) {
        viewModelScope.launch {
            try {
                val ok = apiClient.addToPlaylist(playlist.id, playlist.ownerId, track)
                if (ok) {
                    playlistTracksCache.remove(playlist.fullId)
                    // Обновляем счетчик треков в плейлисте
                    _playlists.value = _playlists.value.map {
                        if (it.fullId == playlist.fullId) it.copy(count = it.count + 1) else it
                    }
                }
                onResult?.invoke(ok)
            } catch (_: Exception) {
                onResult?.invoke(false)
            }
        }
    }

    fun removeTrackFromPlaylist(playlist: Playlist, track: Track, onResult: ((Boolean) -> Unit)? = null) {
        removeTracksFromPlaylist(playlist, listOf(track), onResult)
    }

    fun removeTracksFromPlaylist(playlist: Playlist, tracks: List<Track>, onResult: ((Boolean) -> Unit)? = null) {
        if (tracks.isEmpty()) return
        viewModelScope.launch {
            try {
                val ok = apiClient.removeTracksFromPlaylist(playlist.id, playlist.ownerId, tracks)
                val trackIdsToRemove = tracks.map { it.id }.toSet()
                playlistTracksCache.remove(playlist.fullId)
                _selectedPlaylistTracks.value = _selectedPlaylistTracks.value.filter { !trackIdsToRemove.contains(it.id) }
                _playlists.value = _playlists.value.map {
                    if (it.fullId == playlist.fullId) it.copy(count = maxOf(0, it.count - tracks.size)) else it
                }
                if (_selectedPlaylist.value?.fullId == playlist.fullId) {
                    _selectedPlaylist.value = _selectedPlaylist.value?.copy(count = maxOf(0, (_selectedPlaylist.value?.count ?: tracks.size) - tracks.size))
                }
                onResult?.invoke(ok)
            } catch (_: Exception) {
                onResult?.invoke(false)
            }
        }
    }

    fun editPlaylist(
        playlist: Playlist,
        title: String,
        description: String,
        coverUri: Uri?,
        onResult: ((Boolean) -> Unit)? = null
    ) {
        viewModelScope.launch {
            try {
                val appContext = getApplication<Application>()
                var finalCoverUrl = playlist.coverUrl
                if (coverUri != null) {
                    withContext(Dispatchers.IO) {
                        try {
                            val coversDir = File(appContext.filesDir, "covers").apply { mkdirs() }
                            coversDir.listFiles { _, name -> name.startsWith("playlist_${playlist.id}_") }
                                ?.forEach { it.delete() }
                            val coverFile = File(coversDir, "playlist_${playlist.id}_${System.currentTimeMillis()}.jpg")
                            appContext.contentResolver.openInputStream(coverUri)?.use { input ->
                                coverFile.outputStream().use { output ->
                                    input.copyTo(output)
                                }
                            }
                            if (coverFile.exists() && coverFile.length() > 0) {
                                finalCoverUrl = Uri.fromFile(coverFile).toString()
                                database.playlistCoverDao().upsert(
                                    PlaylistCoverEntity(playlistId = playlist.fullId, localCoverPath = finalCoverUrl!!)
                                )
                            }
                        } catch (e: Exception) {
                            Log.e("MainViewModel", "Failed to save local playlist cover", e)
                        }
                    }
                }

                val ok = apiClient.editPlaylist(playlist.id, playlist.ownerId, title, description)
                val updated = playlist.copy(
                    title = title.ifBlank { playlist.title },
                    description = description,
                    coverUrl = finalCoverUrl
                )
                _playlists.value = _playlists.value.map {
                    if (it.fullId == playlist.fullId) updated else it
                }
                if (_selectedPlaylist.value?.fullId == playlist.fullId) {
                    _selectedPlaylist.value = updated
                }
                onResult?.invoke(ok)
            } catch (_: Exception) {
                onResult?.invoke(false)
            }
        }
    }

    private var radioMetadataJob: Job? = null
    private var studio21WebSocket: WebSocket? = null

    fun loadVkMixSettings(forceRefresh: Boolean = false) {
        if (!forceRefresh && _vkMixSchema.value != null) return
        if (_isLoadingMixSettings.value) return

        viewModelScope.launch {
            _isLoadingMixSettings.value = true
            _mixSettingsError.value = null
            try {
                val mixId = _vkMixSettings.value.mixId
                val schema = apiClient.getStreamMixSettings(mixId)
                if (schema != null && schema.categories.isNotEmpty()) {
                    _vkMixSchema.value = schema
                    if (_vkMixSettings.value.selectedOptions.isEmpty()) {
                        val serverDefaults = VkMixSettings.fromSchemaDefaults(mixId, schema)
                        if (serverDefaults.selectedOptions.isNotEmpty()) {
                            _vkMixSettings.value = serverDefaults
                        }
                    }
                } else if (_vkMixSchema.value == null) {
                    _mixSettingsError.value = "Не удалось загрузить настройки VK mix с сервера"
                }
            } catch (e: Exception) {
                Log.e("MainViewModel", "Failed to load VK mix settings", e)
                if (_vkMixSchema.value == null) {
                    _mixSettingsError.value = "Ошибка загрузки настроек VK mix"
                }
            } finally {
                _isLoadingMixSettings.value = false
            }
        }
    }

    fun updateVkMixSettings(settings: VkMixSettings) {
        _vkMixSettings.value = settings
        playVkMix(settings)
    }

    fun loadPersonalRadio() {
        viewModelScope.launch {
            try {
                _radioTracks.value = apiClient.getPersonalRadio(_vkMixSettings.value)
            } catch (_: Exception) {}
        }
    }

    fun playVkMix(settings: VkMixSettings = _vkMixSettings.value) {
        radioMetadataJob?.cancel()
        mixAppendJob?.cancel()
        isVkMixQueueActive = false
        studio21WebSocket?.close(1000, "Switch to mix")
        studio21WebSocket = null

        viewModelScope.launch {
            _isLoading.value = true
            try {
                val tracks = apiClient.getPersonalRadio(settings)
                if (tracks.isNotEmpty()) {
                    _radioTracks.value = tracks
                    playTrack(tracks.first(), tracks, keepVkMixActive = true)
                    if (tracks.size <= 6) {
                        appendVkMixBatchAsync(settings)
                    }
                } else {
                    val msg = if (settings.selectedOptions.isNotEmpty()) {
                        "VK Mix не вернул треки для выбранных настроек"
                    } else {
                        "Не удалось загрузить VK mix"
                    }
                    showToast(msg)
                }
            } catch (e: Exception) {
                Log.e("MainViewModel", "Failed to play VK mix", e)
                showToast("Ошибка запуска VK mix")
            } finally {
                _isLoading.value = false
            }
        }
    }

    private fun maybeAppendVkMixTracks(currentTrack: Track) {
        if (!isVkMixQueueActive || mixAppendJob?.isActive == true) return
        val queue = PlaybackService.currentQueueFlow.value
        if (queue.isEmpty()) return
        val idx = queue.indexOfFirst { it.fullId == currentTrack.fullId }
        if (idx >= 0 && (queue.size - 1 - idx) <= 3) {
            appendVkMixBatchAsync(_vkMixSettings.value)
        }
    }

    private fun appendVkMixBatchAsync(settings: VkMixSettings) {
        if (mixAppendJob?.isActive == true) return
        mixAppendJob = viewModelScope.launch {
            try {
                val moreTracks = apiClient.getStreamMixAudios(
                    mixId = settings.mixId,
                    entityId = settings.entityId,
                    selectedOptions = settings.selectedOptions,
                    append = true,
                    count = 5
                )
                if (moreTracks.isNotEmpty() && isVkMixQueueActive) {
                    ensurePlaybackService { service ->
                        service.appendQueueItems(moreTracks)
                    }
                }
            } catch (e: Exception) {
                Log.w("MainViewModel", "Failed to append VK mix tracks", e)
            }
        }
    }

    fun playRadio(station: RadioStation) {
        radioMetadataJob?.cancel()
        mixAppendJob?.cancel()
        isVkMixQueueActive = false
        studio21WebSocket?.close(1000, "Switch radio")
        studio21WebSocket = null

        val radioTrack = station.toTrack()
        ensurePlaybackService { service ->
            service.playQueue(listOf(radioTrack), 0)
        }
        startRadioPolling(station)
    }

    private fun startRadioPolling(station: RadioStation) {
        radioMetadataJob?.cancel()
        studio21WebSocket?.close(1000, "Start radio")
        studio21WebSocket = null

        if (station == RadioStation.RADIO_RECORD) {
            radioMetadataJob = viewModelScope.launch(Dispatchers.IO) {
                while (isActive) {
                    try {
                        val json = apiClient.getRecordNowPlaying()
                        if (json != null) {
                            val trackObj = json.optJSONObject("track")
                            var rawArtist = trackObj?.optString("artist", "")?.trim() ?: ""
                            var rawSong = trackObj?.optString("song", "")?.trim() ?: ""
                            if (rawArtist.isEmpty() && rawSong.contains(" - ")) {
                                val p = rawSong.split(" - ", limit = 2)
                                rawArtist = p[0].trim()
                                rawSong = p[1].trim()
                            }
                            val img = trackObj?.optString("image600")?.takeIf { it.isNotEmpty() }
                            if (rawSong.isNotBlank() || rawArtist.isNotBlank()) {
                                val title = if (rawSong.isNotBlank()) rawSong else station.title
                                val art = if (rawArtist.isNotBlank()) rawArtist else station.subtitle
                                val cov = img ?: station.logoUrl
                                withContext(Dispatchers.Main) {
                                    PlaybackService.instance?.updateLiveMetadata(
                                        title = title,
                                        artist = art,
                                        coverUrl = cov
                                    )
                                }
                            }
                        }
                    } catch (_: Exception) {}
                    delay(12000)
                }
            }
        } else if (station == RadioStation.STUDIO_21) {
            // Прямой официальный WebSocket холдинга Европейской медиагруппы (EMG)
            studio21WebSocket = apiClient.connectStudio21WebSocket { title, artist, coverUrl ->
                viewModelScope.launch(Dispatchers.Main) {
                    val art = if (artist.isNotBlank()) artist else station.subtitle
                    val cov = coverUrl ?: station.logoUrl
                    PlaybackService.instance?.updateLiveMetadata(
                        title = title,
                        artist = art,
                        coverUrl = cov
                    )
                }
            }
        }
    }

    fun search(query: String) {
        _searchQuery.value = query
        _searchError.value = null
        searchJob?.cancel()
        val q = query.trim()
        if (q.isBlank()) {
            _searchResults.value = emptyList()
            _searchPlaylists.value = emptyList()
            _searchArtists.value = emptyList()
            _isSearching.value = false
            return
        }
        searchJob = viewModelScope.launch {
            _isSearching.value = true
            delay(350)
            try {
                val res = apiClient.searchCatalog(q)
                _searchResults.value = res.tracks
                _searchPlaylists.value = res.playlists
                _searchArtists.value = res.artists
            } catch (e: Exception) {
                Log.w("MainViewModel", "Search failed for '$q'", e)
                _searchError.value = "Не удалось выполнить поиск. Проверьте интернет."
            } finally {
                _isSearching.value = false
            }
        }
    }

    fun toggleTrackLike(track: Track) {
        viewModelScope.launch {
            val isCurrentlyLiked = _likedTrackIds.value.contains(track.fullId) || track.isLiked
            if (isCurrentlyLiked) {
                val success = apiClient.deleteAudio(track.id, track.ownerId)
                if (success) {
                    _likedTrackIds.value = _likedTrackIds.value - track.fullId
                    _myTracks.value = _myTracks.value.filter { it.fullId != track.fullId }
                    try {
                        database.trackDao().updateLike(track.fullId, false)
                    } catch (_: Exception) {}
                }
            } else {
                val newId = apiClient.addAudio(track.id, track.ownerId)
                if (newId != null) {
                    _likedTrackIds.value = _likedTrackIds.value + track.fullId
                    val liked = track.copy(isLiked = true)
                    _myTracks.value = listOf(liked) + _myTracks.value.filter { it.fullId != track.fullId }
                    try {
                        database.trackDao().updateLike(track.fullId, true)
                    } catch (_: Exception) {}
                }
            }
        }
    }

    fun togglePlaylistFollow(playlist: Playlist) {
        viewModelScope.launch {
            val isFollowed = _playlists.value.any { it.id == playlist.id && it.ownerId == playlist.ownerId }
            if (isFollowed) {
                val success = apiClient.deletePlaylist(playlist.id, playlist.ownerId)
                if (success) {
                    _playlists.value = _playlists.value.filterNot { it.id == playlist.id && it.ownerId == playlist.ownerId }
                }
            } else {
                val success = apiClient.followPlaylist(playlist.id, playlist.ownerId, playlist.accessKey)
                if (success) {
                    _playlists.value = listOf(playlist) + _playlists.value.filterNot { it.id == playlist.id && it.ownerId == playlist.ownerId }
                }
            }
        }
    }

    fun openPlaylist(playlist: Playlist) {
        _selectedPlaylist.value = playlist
        _playlistError.value = null
        val cacheKey = "${playlist.ownerId}_${playlist.id}"
        val cached = playlistTracksCache[cacheKey]
        val isCacheComplete = !cached.isNullOrEmpty() && (playlist.count <= 0 || cached.size >= playlist.count)
        if (isCacheComplete) {
            _selectedPlaylistTracks.value = cached!!
            _isLoadingPlaylistTracks.value = false
        } else {
            _selectedPlaylistTracks.value = cached ?: emptyList()
            _isLoadingPlaylistTracks.value = true
        }

        viewModelScope.launch {
            val offlineList = withContext(Dispatchers.IO) {
                try {
                    database.offlineDao().getTracksForCachedPlaylist(playlist.fullId)
                        .map { it.toTrack().copy(isCached = cacheManager.isTrackPinned(it.id) || it.isCached) }
                } catch (_: Exception) {
                    emptyList()
                }
            }
            if (_selectedPlaylistTracks.value.isEmpty() && offlineList.isNotEmpty()) {
                _selectedPlaylistTracks.value = offlineList
                _isLoadingPlaylistTracks.value = false
            }

            try {
                val tracks = apiClient.getPlaylistTracks(playlist.id, playlist.ownerId, playlist.accessKey, isAlbum = playlist.isAlbum)
                if (tracks.isNotEmpty()) {
                    playlistTracksCache[cacheKey] = tracks
                    _selectedPlaylistTracks.value = tracks
                }
            } catch (e: Exception) {
                Log.e("MainViewModel", "Failed to load playlist tracks", e)
                if (_selectedPlaylistTracks.value.isEmpty()) {
                    _playlistError.value = "Не удалось загрузить треки плейлиста"
                }
            } finally {
                _isLoadingPlaylistTracks.value = false
            }
        }
    }

    fun togglePlaylistCache(playlist: Playlist, tracks: List<Track>) {
        val isCurrentlyCached = offlinePlaylists.value.any { it.fullId == playlist.fullId }
        if (isCurrentlyCached) {
            uncachePlaylist(playlist)
        } else {
            cachePlaylist(playlist, tracks)
        }
    }

    fun cachePlaylist(playlist: Playlist, tracks: List<Track>) {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val targetTracks = if (tracks.isNotEmpty()) tracks else {
                    apiClient.getPlaylistTracks(playlist.id, playlist.ownerId, playlist.accessKey, isAlbum = playlist.isAlbum)
                }
                if (targetTracks.isEmpty()) {
                    showToast("В плейлисте нет треков для кеширования")
                    return@launch
                }

                val offlineDao = database.offlineDao()
                val existingCovers = try {
                    database.playlistCoverDao().getAll().associate { it.playlistId to it.localCoverPath }
                } catch (_: Exception) {
                    emptyMap()
                }
                val localCover = existingCovers[playlist.fullId]
                offlineDao.upsertCachedPlaylist(
                    CachedPlaylistEntity(
                        id = playlist.fullId,
                        playlistId = playlist.id,
                        ownerId = playlist.ownerId,
                        title = playlist.title,
                        description = playlist.description,
                        coverUrl = playlist.coverUrl,
                        localCoverPath = localCover,
                        isAlbum = playlist.isAlbum,
                        trackCount = targetTracks.size,
                        updatedAt = System.currentTimeMillis()
                    )
                )

                val refs = ArrayList<CachedPlaylistTrackEntity>(targetTracks.size)
                targetTracks.forEachIndexed { idx, track ->
                    val existing = database.trackDao().getTrackById(track.fullId)
                    val entity = track.toEntityPreserveDefaults().copy(
                        localFilePath = existing?.localFilePath ?: track.localFilePath,
                        isDownloaded = existing?.isDownloaded ?: track.isLocal,
                        lastPlayedTimestamp = existing?.lastPlayedTimestamp ?: 0L,
                        isCached = existing?.isCached ?: track.isCached,
                        cachedTimestamp = existing?.cachedTimestamp ?: 0L
                    )
                    database.trackDao().insertOrUpdate(entity)
                    refs.add(CachedPlaylistTrackEntity(playlist.fullId, track.fullId, idx))
                }
                offlineDao.replacePlaylistTrackRefs(playlist.fullId, refs)

                CachePlaylistWorker.enqueue(getApplication())
                showToast("Плейлист «${playlist.title}» добавлен в оффлайн-кеш")
            } catch (e: Exception) {
                Log.w("MainViewModel", "Failed to queue playlist cache", e)
                showToast("Не удалось поставить плейлист в кеш")
            }
        }
    }

    fun uncachePlaylist(playlist: Playlist) {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val offlineDao = database.offlineDao()
                val trackIds = offlineDao.getPlaylistTrackIds(playlist.fullId)
                offlineDao.deletePlaylistTrackRefs(playlist.fullId)
                offlineDao.deleteCachedPlaylist(playlist.fullId)
                for (trackId in trackIds) {
                    if (offlineDao.countPlaylistReferences(trackId) == 0) {
                        cacheManager.unpinTrack(trackId)
                        offlineDao.markTrackCached(trackId, false, 0L)
                    }
                }
                refreshCacheSize()
                showToast("Плейлист «${playlist.title}» удалён из оффлайн-кеша")
            } catch (e: Exception) {
                Log.w("MainViewModel", "Failed to uncache playlist", e)
            }
        }
    }

    fun toggleTrackCache(track: Track) {
        viewModelScope.launch(Dispatchers.IO) {
            val isPinned = cachedTrackIds.value.contains(track.fullId) || cacheManager.isTrackPinned(track.fullId)
            if (isPinned) {
                cacheManager.unpinTrack(track.fullId)
                database.offlineDao().markTrackCached(track.fullId, false, 0L)
                refreshCacheSize()
                showToast("Удалено из оффлайн-кеша: ${track.title}")
                return@launch
            }
            if (track.isRestricted) {
                showToast("Кеширование недоступно: ${track.displayRestriction}")
                return@launch
            }

            var target = track
            if (target.streamUrl.isEmpty() && !target.isLocal) {
                target = apiClient.resolveTrack(target)
                if (target.streamUrl.isEmpty() || target.isRestricted) {
                    showToast("Не удалось получить поток трека")
                    return@launch
                }
            }
            showToast("Кеширование: ${target.artist} — ${target.title}")
            val existing = database.trackDao().getTrackById(target.fullId)
            val entity = target.toEntityPreserveDefaults().copy(
                localFilePath = existing?.localFilePath ?: target.localFilePath,
                isDownloaded = existing?.isDownloaded ?: target.isLocal,
                lastPlayedTimestamp = existing?.lastPlayedTimestamp ?: 0L,
                isCached = existing?.isCached ?: false,
                cachedTimestamp = existing?.cachedTimestamp ?: 0L
            )
            database.trackDao().insertOrUpdate(entity)
            val ok = cacheManager.pinTrack(target)
            if (ok) {
                database.offlineDao().markTrackCached(target.fullId, true, System.currentTimeMillis())
                refreshCacheSize()
                showToast("Сохранено в оффлайн: ${target.title}")
            } else {
                showToast("Не удалось закешировать трек")
            }
        }
    }

    fun removeOfflineTracks(tracks: List<Track>) {
        if (tracks.isEmpty()) return
        viewModelScope.launch(Dispatchers.IO) {
            var count = 0
            val dlIds = downloadedTrackIds.value
            val cachedIds = cachedTrackIds.value
            for (track in tracks) {
                var removed = false
                if (dlIds.contains(track.fullId) || track.isLocal) {
                    if (downloader.deleteDownloadedTrack(track)) removed = true
                }
                if (cachedIds.contains(track.fullId) || cacheManager.isTrackPinned(track.fullId)) {
                    cacheManager.unpinTrack(track.fullId)
                    database.offlineDao().markTrackCached(track.fullId, false, 0L)
                    removed = true
                }
                if (removed) count++
            }
            refreshCacheSize()
            showToast("Удалено $count треков из оффлайна")
        }
    }

    fun openAlbumByTrack(track: Track) {
        val albumTitle = track.albumTitle?.takeIf { it.isNotBlank() } ?: return
        val existing = _playlists.value.firstOrNull {
            it.isAlbum && it.title.equals(albumTitle, ignoreCase = true)
        }
        if (existing != null) {
            closeFullPlayer()
            openPlaylist(existing)
            return
        }
        viewModelScope.launch {
            try {
                val found = apiClient.searchPlaylists("${track.artist} $albumTitle", 8)
                    .firstOrNull { it.isAlbum && it.title.equals(albumTitle, ignoreCase = true) }
                    ?: apiClient.searchPlaylists(albumTitle, 5).firstOrNull { it.isAlbum }
                if (found != null) {
                    closeFullPlayer()
                    openPlaylist(found)
                } else {
                    showToast("Альбом «$albumTitle» не найден")
                }
            } catch (_: Exception) {
                showToast("Не удалось открыть альбом")
            }
        }
    }

    fun closePlaylist() {
        _selectedPlaylist.value = null
        _selectedPlaylistTracks.value = emptyList()
    }

    fun openArtist(artist: Artist) {
        _selectedArtist.value = artist
        _selectedArtistDetail.value = ArtistDetail(artist = artist)
        _isLoadingArtistDetail.value = true
        viewModelScope.launch {
            try {
                val detail = apiClient.getArtistDetail(artist)
                _selectedArtistDetail.value = detail
            } catch (e: Exception) {
                android.util.Log.e("MainViewModel", "Failed to load artist detail", e)
            } finally {
                _isLoadingArtistDetail.value = false
            }
        }
    }

    fun closeArtist() {
        _selectedArtist.value = null
        _selectedArtistDetail.value = null
    }

    fun openArtistByName(name: String) {
        val trimmed = name.trim()
        if (trimmed.isNotEmpty()) {
            openArtist(Artist(id = "", name = trimmed))
        }
    }

    fun downloadTrack(track: Track, subfolder: String? = null) {
        viewModelScope.launch {
            val isAlreadyDownloaded = downloadedTrackIds.value.contains(track.fullId) || track.isLocal
            if (isAlreadyDownloaded) {
                val deleted = downloader.deleteDownloadedTrack(track)
                if (deleted) {
                    showToast("Удалено из скачанных: ${track.title}")
                }
                return@launch
            }
            if (track.isRestricted) {
                showToast("Скачивание недоступно: ${track.displayRestriction}")
                return@launch
            }

            var targetTrack = track
            if (targetTrack.streamUrl.isEmpty()) {
                val resolved = apiClient.resolveTrack(targetTrack)
                if (resolved.isRestricted) {
                    showToast("Скачивание недоступно: ${resolved.displayRestriction}")
                    return@launch
                }
                if (resolved.streamUrl.isNotEmpty()) {
                    targetTrack = resolved
                } else {
                    enqueuePendingDownload(targetTrack, subfolder, "Не получен аудиопоток")
                    showToast("Сеть недоступна — трек добавлен в очередь автодокачки")
                    return@launch
                }
            }

            showToast("Скачивание: ${targetTrack.artist} — ${targetTrack.title}")
            val result = downloader.downloadTrack(targetTrack, subfolder)
            if (result.isSuccess) {
                showToast("Трек сохранён: ${targetTrack.title}")
            } else {
                val errMsg = result.exceptionOrNull()?.message
                enqueuePendingDownload(targetTrack, subfolder, errMsg)
                showToast("Сбой загрузки — трек будет докачан при появлении сети")
            }
        }
    }

    fun downloadAllInPlaylist(tracks: List<Track>, playlistTitle: String = "Playlist") {
        downloadBatch(
            tracks = tracks,
            subfolder = playlistTitle,
            startMessage = "Начата загрузка плейлиста «$playlistTitle» (${tracks.size} треков)",
            finishMessage = { saved, total, pending ->
                if (pending > 0) {
                    "Загружено $saved из $total, в очереди автодокачки: $pending"
                } else {
                    "Загрузка завершена: сохранено $saved из $total треков"
                }
            }
        )
    }

    fun downloadTracks(tracks: List<Track>, subfolder: String? = null) {
        downloadBatch(
            tracks = tracks,
            subfolder = subfolder,
            startMessage = "Начато скачивание ${tracks.size} треков...",
            finishMessage = { saved, total, pending ->
                if (pending > 0) {
                    "Скачано $saved из $total, в очереди автодокачки: $pending"
                } else {
                    "Скачивание завершено: $saved из $total треков сохранено"
                }
            }
        )
    }

    private fun downloadBatch(
        tracks: List<Track>,
        subfolder: String?,
        startMessage: String,
        finishMessage: (saved: Int, total: Int, pending: Int) -> String
    ) {
        if (tracks.isEmpty()) return
        viewModelScope.launch {
            showToast(startMessage)
            var savedCount = 0
            var queuedCount = 0
            for (track in tracks) {
                if (downloadedTrackIds.value.contains(track.fullId) || track.isLocal) {
                    savedCount++
                    continue
                }
                if (track.isRestricted) continue

                var targetTrack = track
                if (targetTrack.streamUrl.isEmpty()) {
                    val resolved = apiClient.resolveTrack(targetTrack)
                    if (resolved.isRestricted) continue
                    if (resolved.streamUrl.isNotEmpty()) {
                        targetTrack = resolved
                    } else {
                        enqueuePendingDownload(targetTrack, subfolder, "Не получен аудиопоток", scheduleWorker = false)
                        queuedCount++
                        continue
                    }
                }
                val res = downloader.downloadTrack(targetTrack, subfolder)
                if (res.isSuccess) {
                    savedCount++
                } else {
                    enqueuePendingDownload(targetTrack, subfolder, res.exceptionOrNull()?.message, scheduleWorker = false)
                    queuedCount++
                }
            }
            if (queuedCount > 0) {
                PendingDownloadWorker.enqueue(getApplication())
            }
            showToast(finishMessage(savedCount, tracks.size, queuedCount))
        }
    }

    private suspend fun enqueuePendingDownload(
        track: Track,
        subfolder: String?,
        lastError: String?,
        scheduleWorker: Boolean = true
    ) {
        withContext(Dispatchers.IO) {
            try {
                database.pendingDownloadDao().upsert(track.toPendingDownload(subfolder, lastError))
                if (scheduleWorker) {
                    PendingDownloadWorker.enqueue(getApplication())
                }
            } catch (_: Exception) {}
        }
    }

    fun deleteDownloadedTracks(tracks: List<Track>) {
        if (tracks.isEmpty()) return
        viewModelScope.launch {
            var count = 0
            for (track in tracks) {
                if (downloader.deleteDownloadedTrack(track)) {
                    count++
                }
            }
            showToast("Удалено $count треков из памяти")
        }
    }

    fun removeTracksFromFavorites(tracks: List<Track>) {
        if (tracks.isEmpty()) return
        viewModelScope.launch {
            for (track in tracks) {
                apiClient.deleteAudio(track.id, track.ownerId)
                database.trackDao().updateLike(track.fullId, false)
            }
            val idsToRemove = tracks.map { it.fullId }.toSet()
            _likedTrackIds.value = _likedTrackIds.value - idsToRemove
            _myTracks.value = _myTracks.value.filterNot { idsToRemove.contains(it.fullId) }
            showToast("Удалено ${tracks.size} треков из избранного")
        }
    }

    fun addTracksToPlaylist(playlist: Playlist, tracks: List<Track>) {
        if (tracks.isEmpty()) return
        viewModelScope.launch {
            var count = 0
            for (track in tracks) {
                val ok = apiClient.addToPlaylist(playlist.id, playlist.ownerId, track)
                if (ok) count++
            }
            playlistTracksCache.remove(playlist.fullId)
            showToast("Добавлено $count треков в «${playlist.title}»")
        }
    }

    fun refreshCacheSize() {
        _cacheSizeDisplay.value = cacheManager.getFormattedCacheSize()
    }

    fun clearCache() {
        cacheManager.clearCache()
        refreshCacheSize()
        showToast("Кэш треков очищен")
    }

    @OptIn(coil.annotation.ExperimentalCoilApi::class)
    fun clearImageCache() {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val loader = coil.Coil.imageLoader(getApplication())
                loader.memoryCache?.clear()
                loader.diskCache?.clear()
                com.vktracks.player.data.api.VkApiClient.clearCaches()
                database.trackDao().clearCachedTrackCovers()
            } catch (_: Exception) {}
        }
    }

    fun setCacheMaxMb(mb: Int) {
        cacheManager.setMaxCacheMb(mb)
        _maxCacheMb.value = mb
        refreshCacheSize()
    }

    fun setCacheEnabled(enabled: Boolean) {
        cacheManager.setCacheEnabled(enabled)
        _isCacheEnabled.value = enabled
    }

    private var libraryPreloadJob: Job? = null

    private fun preloadLibraryCovers(tracks: List<Track>) {
        libraryPreloadJob?.cancel()
        libraryPreloadJob = viewModelScope.launch(Dispatchers.IO) {
            val toResolve = tracks.filter { track ->
                !track.isLocal &&
                track.coverUrl.isNullOrEmpty() &&
                !_resolvedCovers.value.containsKey(track.fullId) &&
                !VkApiClient.isCoverResolved(track.fullId) &&
                !TrackMetadataMatcher.isGeneric(track.artist, track.title)
            }.take(30)
            if (toResolve.isEmpty()) return@launch

            for (track in toResolve) {
                if (!isActive) break
                val cover = apiClient.resolveTrackCover(track)
                if (!cover.isNullOrEmpty()) {
                    _resolvedCovers.update { it + (track.fullId to cover) }
                    try {
                        database.trackDao().updateCover(track.fullId, cover)
                    } catch (_: Exception) {}
                }
                delay(350)
            }
        }
    }

    fun playTrack(track: Track, queue: List<Track>, keepVkMixActive: Boolean = false) {
        radioMetadataJob?.cancel()
        if (!keepVkMixActive) {
            mixAppendJob?.cancel()
            isVkMixQueueActive = false
        } else {
            isVkMixQueueActive = true
        }
        studio21WebSocket?.close(1000, "Normal track")
        studio21WebSocket = null
        if (track.isRestricted && !track.isLocal) {
            showToast("Воспроизведение недоступно: ${track.displayRestriction}")
            return
        }
        viewModelScope.launch {
            val cachedIds = cachedTrackIds.value
            var currentTrackToPlay = if (!track.isCached && (cachedIds.contains(track.fullId) || cacheManager.isTrackFullyCached(track.fullId))) {
                track.copy(isCached = true)
            } else {
                track
            }
            // Если нет ссылки на поток и трек не закеширован, резолвим ссылку
            if (currentTrackToPlay.streamUrl.isEmpty() && !currentTrackToPlay.isLocal && !currentTrackToPlay.isCached) {
                currentTrackToPlay = apiClient.resolveTrack(currentTrackToPlay)
            }
            if (!PlaybackService.isTrackPlayable(currentTrackToPlay)) {
                Log.w("MainViewModel", "Could not resolve streamUrl for ${currentTrackToPlay.fullId}")
                showToast("Не удалось получить аудиопоток трека")
                return@launch
            }
            val updatedQueue = queue.map { item ->
                when {
                    item.fullId == currentTrackToPlay.fullId -> currentTrackToPlay
                    !item.isCached && cachedIds.contains(item.fullId) -> item.copy(isCached = true)
                    else -> item
                }
            }
            val index = updatedQueue.indexOfFirst { it.fullId == currentTrackToPlay.fullId }.coerceAtLeast(0)

            // Моментальный запуск воспроизведения без задержек
            ensurePlaybackService { service ->
                service.playQueue(updatedQueue, index)
            }

            // Фоновое разрешение и сохранение обложки для текущего трека (если ещё не загружена)
            if (currentTrackToPlay.coverUrl.isNullOrEmpty() && !currentTrackToPlay.isLocal) {
                launch(Dispatchers.IO) {
                    val cover = apiClient.resolveTrackCover(currentTrackToPlay)
                    if (!cover.isNullOrEmpty()) {
                        _resolvedCovers.update { it + (currentTrackToPlay.fullId to cover) }
                        try {
                            database.trackDao().updateCover(currentTrackToPlay.fullId, cover)
                        } catch (_: Exception) {}
                        ensurePlaybackService { service ->
                            service.updateTrackCover(currentTrackToPlay.fullId, cover)
                        }
                    }
                }
            } else if (!currentTrackToPlay.coverUrl.isNullOrEmpty() && _resolvedCovers.value[currentTrackToPlay.fullId] != currentTrackToPlay.coverUrl) {
                _resolvedCovers.update { it + (currentTrackToPlay.fullId to currentTrackToPlay.coverUrl!!) }
                launch(Dispatchers.IO) {
                    try {
                        database.trackDao().updateCover(currentTrackToPlay.fullId, currentTrackToPlay.coverUrl!!)
                    } catch (_: Exception) {}
                }
            }
        }
    }

    fun togglePlayPause() {
        val service = PlaybackService.instance
        if (service != null) {
            service.togglePlayPause()
        } else {
            mediaController?.let {
                if (it.isPlaying) it.pause() else it.play()
            }
        }
    }

    fun playNext() {
        val service = PlaybackService.instance
        if (service != null) {
            service.playNext()
        } else {
            mediaController?.seekToNextMediaItem()
        }
    }

    fun playPrevious() {
        val service = PlaybackService.instance
        if (service != null) {
            service.playPrevious()
        } else {
            mediaController?.seekToPreviousMediaItem()
        }
    }

    fun seekTo(positionMs: Long) {
        val service = PlaybackService.instance
        if (service != null) {
            service.seekTo(positionMs)
        } else {
            mediaController?.seekTo(positionMs)
        }
    }

    fun toggleShuffle() {
        val service = PlaybackService.instance
        if (service != null) {
            service.toggleShuffle()
        } else {
            mediaController?.let { it.shuffleModeEnabled = !it.shuffleModeEnabled }
        }
    }

    fun toggleRepeat() {
        val service = PlaybackService.instance
        if (service != null) {
            service.toggleRepeat()
        } else {
            mediaController?.let {
                val next = when (it.repeatMode) {
                    Player.REPEAT_MODE_OFF -> Player.REPEAT_MODE_ALL
                    Player.REPEAT_MODE_ALL -> Player.REPEAT_MODE_ONE
                    else -> Player.REPEAT_MODE_OFF
                }
                it.repeatMode = next
            }
        }
    }

    fun checkForUpdates(isManual: Boolean = false, onNoUpdate: (() -> Unit)? = null) {
        viewModelScope.launch {
            val result = updateChecker.checkForUpdatesResult()
            val update = result.getOrNull()
            if (update != null) {
                _availableUpdate.value = update
            } else if (isManual) {
                if (result.isFailure) {
                    showToast("Не удалось проверить обновления. Проверьте интернет.")
                } else {
                    onNoUpdate?.invoke()
                }
            }
        }
    }

    fun installUpdate(info: AppUpdateInfo) {
        com.vktracks.player.data.updater.UpdateDownloadService.start(
            context = getApplication(),
            versionName = info.versionName,
            downloadUrl = info.downloadUrl,
            mirrorUrl = info.mirrorUrl,
            sha256 = info.sha256
        )
    }

    fun dismissUpdate() {
        _availableUpdate.value = null
    }

    fun loadMoreMyTracks() {
        if (!canLoadMoreTracks || _isLoadingMoreTracks.value || _isLoading.value) return
        if (_myTracks.value.isEmpty()) return

        isLoadingMoreJob?.cancel()
        isLoadingMoreJob = viewModelScope.launch {
            _isLoadingMoreTracks.value = true
            try {
                val offsetToFetch = myAudiosOffset
                val page = apiClient.getMyAudios(offset = offsetToFetch, count = 100)
                val merged = AudioPaginationHelper.mergePage(_myTracks.value, offsetToFetch, page, pageSize = 100)
                myAudiosOffset = merged.nextOffset
                canLoadMoreTracks = merged.hasMore
                if (merged.newlyAdded.isNotEmpty()) {
                    _myTracks.value = merged.tracks
                    _likedTrackIds.value = _likedTrackIds.value + merged.newlyAdded.map { it.fullId }
                    preloadLibraryCovers(merged.newlyAdded)
                }
            } catch (e: Exception) {
                android.util.Log.e("MainViewModel", "Failed to load more tracks", e)
            } finally {
                _isLoadingMoreTracks.value = false
            }
        }
    }

    private var lyricsJob: Job? = null

    private fun loadLyrics(track: Track) {
        lyricsJob?.cancel()
        lyricsJob = viewModelScope.launch {
            _isLyricsLoading.value = true
            _currentLyrics.value = null

            // Радиостанции не имеют фиксированных текстов песен
            if (track.duration <= 0) {
                _isLyricsLoading.value = false
                return@launch
            }

            try {
                // 1. Проверяем локальный кэш Room
                val cached = withContext(Dispatchers.IO) {
                    database.lyricsDao().getLyrics(track.fullId)
                }
                if (cached != null) {
                    _currentLyrics.value = cached.toLyrics()
                    _isLyricsLoading.value = false
                    return@launch
                }

                // 2. Ищем в открытом LRCLIB (караоке-таймкоды + plain текст)
                val lrclibResp = withContext(Dispatchers.IO) {
                    lrclibApiClient.fetchLyrics(
                        artist = track.artist,
                        title = track.title,
                        durationSec = track.duration
                    )
                }

                if (lrclibResp != null) {
                    val lyrics = lrclibResp.toLyrics()
                    _currentLyrics.value = lyrics
                    withContext(Dispatchers.IO) {
                        database.lyricsDao().insertLyrics(
                            LyricsEntity(
                                trackId = track.fullId,
                                plainText = lrclibResp.plainLyrics,
                                syncedLyrics = lrclibResp.syncedLyrics,
                                isInstrumental = lrclibResp.instrumental
                            )
                        )
                    }
                    _isLyricsLoading.value = false
                    return@launch
                }

                // 3. Fallback: официальные треки ВК с валидным lyricsId
                if (track.lyricsId != null && track.lyricsId > 0) {
                    val vkLyrics = withContext(Dispatchers.IO) {
                        apiClient.getLyrics(track)
                    }
                    if (vkLyrics != null && (vkLyrics.lines.isNotEmpty() || vkLyrics.plainText.isNotEmpty())) {
                        _currentLyrics.value = vkLyrics
                        withContext(Dispatchers.IO) {
                            val plain = vkLyrics.plainText.joinToString("\n")
                            database.lyricsDao().insertLyrics(
                                LyricsEntity(
                                    trackId = track.fullId,
                                    plainText = plain,
                                    syncedLyrics = null,
                                    isInstrumental = false
                                )
                            )
                        }
                        _isLyricsLoading.value = false
                        return@launch
                    }
                }
            } catch (e: Exception) {
                android.util.Log.w("MainViewModel", "Failed to load lyrics for ${track.fullId}", e)
            } finally {
                _isLyricsLoading.value = false
            }
        }
    }

    override fun onCleared() {
        super.onCleared()
        mediaController?.release()
        mediaController = null
        radioMetadataJob?.cancel()
        studio21WebSocket?.close(1000, "ViewModel cleared")
        studio21WebSocket = null
    }
}
