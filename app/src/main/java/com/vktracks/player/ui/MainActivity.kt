package com.vktracks.player.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch
import com.vktracks.player.BuildConfig
import com.vktracks.player.data.model.AppUpdateInfo
import com.vktracks.player.data.model.Playlist
import com.vktracks.player.data.model.Track
import com.vktracks.player.service.PlaybackService
import com.vktracks.player.ui.components.ArtistDetailScreen
import com.vktracks.player.ui.components.AuthDialog
import com.vktracks.player.ui.components.CreatePlaylistDialog
import com.vktracks.player.ui.components.FullPlayerSheet
import com.vktracks.player.ui.components.MiniPlayer
import com.vktracks.player.ui.components.PlaylistDetailSheet
import com.vktracks.player.ui.components.TrackContextMenuBottomSheet
import com.vktracks.player.ui.screens.LibraryScreen
import com.vktracks.player.ui.screens.ListenNowScreen
import com.vktracks.player.ui.screens.SearchScreen
import com.vktracks.player.ui.screens.SettingsScreen
import com.vktracks.player.ui.theme.VKTracksTheme

enum class MainTab(val title: String, val icon: ImageVector) {
    LISTEN_NOW("Слушать", Icons.Default.PlayCircleOutline),
    LIBRARY("Медиатека", Icons.Default.LibraryMusic),
    SEARCH("Поиск", Icons.Default.Search)
}

class MainActivity : ComponentActivity() {

    private val viewModel: MainViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        handleIntent(intent)

        // Запрос разрешения на показ уведомлений для Android 13+
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.POST_NOTIFICATIONS), 101)
            }
        }

        // Связываем действие кнопки Like из уведомления со шторки и экрана блокировки
        PlaybackService.onToggleLikeListener = { track ->
            viewModel.toggleTrackLike(track)
        }

        // Запуск сервиса воспроизведения
        val serviceIntent = Intent(this, PlaybackService::class.java)
        try {
            startService(serviceIntent)
        } catch (_: Exception) {
            // Игнорируем ограничение фонового запуска на Android 8+
        }

        setContent {
            VKTracksTheme {
                MainAppScreen(viewModel = viewModel)
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIntent(intent)
    }

    private fun handleIntent(intent: Intent?) {
        val shouldOpen = intent?.getBooleanExtra(PlaybackService.EXTRA_OPEN_FULL_PLAYER, false) == true ||
                intent?.action == PlaybackService.ACTION_OPEN_PLAYER
        if (shouldOpen) {
            viewModel.openFullPlayer()
        }
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == 101 && grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
            PlaybackService.instance?.refreshNotification()
        }
    }

    override fun onDestroy() {
        if (isFinishing) {
            PlaybackService.onToggleLikeListener = null
        }
        super.onDestroy()
    }
}

@Composable
fun MainAppScreen(viewModel: MainViewModel) {
    val context = LocalContext.current
    var selectedTab by remember { mutableStateOf(MainTab.LISTEN_NOW) }
    val showFullPlayer by viewModel.showFullPlayer.collectAsState()
    var showAuthDialog by remember { mutableStateOf(false) }
    var showSettings by remember { mutableStateOf(false) }
    var contextMenuTrack by remember { mutableStateOf<Track?>(null) }
    var contextMenuPlaylist by remember { mutableStateOf<Playlist?>(null) }
    var showCreatePlaylistDialog by remember { mutableStateOf(false) }

    val currentTrack by viewModel.currentTrack.collectAsState()
    val isPlaying by viewModel.isPlaying.collectAsState()
    val isShuffle by viewModel.isShuffle.collectAsState()
    val repeatMode by viewModel.repeatMode.collectAsState()
    val lyrics by viewModel.currentLyrics.collectAsState()
    val isLyricsLoading by viewModel.isLyricsLoading.collectAsState()
    val isAuthorized by viewModel.isAuthorized.collectAsState()

    val radioTracks by viewModel.radioTracks.collectAsState()
    val recommendations by viewModel.recommendations.collectAsState()
    val playlists by viewModel.playlists.collectAsState()
    val searchResults by viewModel.searchResults.collectAsState()
    val searchPlaylists by viewModel.searchPlaylists.collectAsState()
    val searchArtists by viewModel.searchArtists.collectAsState()
    val likedTrackIds by viewModel.likedTrackIds.collectAsState()
    val downloadedTrackIds by viewModel.downloadedTrackIds.collectAsState()
    val resolvedCovers by viewModel.resolvedCovers.collectAsState()
    val isSearching by viewModel.isSearching.collectAsState()

    val myTracks by viewModel.myTracks.collectAsState()
    val offlineTracks by viewModel.offlineTracks.collectAsState()
    val offlinePlaylists by viewModel.offlinePlaylists.collectAsState()
    val cachedTrackIds by viewModel.cachedTrackIds.collectAsState()
    val cachingPlaylistProgress by viewModel.cachingPlaylistProgress.collectAsState()
    val historyTracks by viewModel.historyTracks.collectAsState()
    val isLoadingMoreTracks by viewModel.isLoadingMoreTracks.collectAsState()

    val isCacheAllPlayed by viewModel.isCacheAllPlayed.collectAsState()
    val isCacheOnlyFavorites by viewModel.isCacheOnlyFavorites.collectAsState()

    val selectedPlaylist by viewModel.selectedPlaylist.collectAsState()
    val selectedPlaylistTracks by viewModel.selectedPlaylistTracks.collectAsState()
    val isLoadingPlaylistTracks by viewModel.isLoadingPlaylistTracks.collectAsState()

    val selectedArtist by viewModel.selectedArtist.collectAsState()
    val selectedArtistDetail by viewModel.selectedArtistDetail.collectAsState()
    val isLoadingArtistDetail by viewModel.isLoadingArtistDetail.collectAsState()

    val availableUpdate by viewModel.availableUpdate.collectAsState()
    val vkMixSettings by viewModel.vkMixSettings.collectAsState()
    val vkMixSchema by viewModel.vkMixSchema.collectAsState()
    val isLoadingMixSettings by viewModel.isLoadingMixSettings.collectAsState()
    val mixSettingsError by viewModel.mixSettingsError.collectAsState()
    val updateProgress by viewModel.updateProgress.collectAsState()
    val searchQuery by viewModel.searchQuery.collectAsState()
    val libraryError by viewModel.libraryError.collectAsState()
    val searchError by viewModel.searchError.collectAsState()
    val playlistError by viewModel.playlistError.collectAsState()

    val userPlaylists = remember(playlists) { playlists.filter { !it.isAlbum } }
    val currentUserId = remember(isAuthorized) { viewModel.authManager.getUserId() }

    LaunchedEffect(Unit) {
        viewModel.toastEvents.collect { msg ->
            Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
        }
    }

    LaunchedEffect(likedTrackIds) {
        PlaybackService.updateLikedTrackIds(likedTrackIds)
    }

    // Обработка кнопки назад (сворачивание плеера, настроек, открытого альбома/плейлиста, карточки артиста или возврат на первую вкладку)
    BackHandler(enabled = showFullPlayer || showSettings || selectedPlaylist != null || selectedArtist != null || selectedTab != MainTab.LISTEN_NOW) {
        if (showFullPlayer) {
            viewModel.closeFullPlayer()
        } else if (showSettings) {
            showSettings = false
        } else if (selectedPlaylist != null) {
            viewModel.closePlaylist()
        } else if (selectedArtist != null) {
            viewModel.closeArtist()
        } else if (selectedTab == MainTab.SEARCH) {
            viewModel.search("")
            selectedTab = MainTab.LISTEN_NOW
        } else if (selectedTab != MainTab.LISTEN_NOW) {
            selectedTab = MainTab.LISTEN_NOW
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        Scaffold(
            bottomBar = {
                Column {
                    // Мини-плеер над таб-баром
                    if (currentTrack != null && !showFullPlayer) {
                        MiniPlayer(
                            track = currentTrack,
                            isPlaying = isPlaying,
                            onPlayPauseClick = { viewModel.togglePlayPause() },
                            onNextClick = { viewModel.playNext() },
                            onClick = { viewModel.openFullPlayer() }
                        )
                    }

                    // Таб-бар Apple Music style
                    NavigationBar(
                        tonalElevation = 8.dp,
                        containerColor = MaterialTheme.colorScheme.surface
                    ) {
                        MainTab.entries.forEach { tab ->
                            NavigationBarItem(
                                selected = selectedTab == tab,
                                onClick = {
                                    if (selectedTab != tab) {
                                        viewModel.closePlaylist()
                                        viewModel.closeArtist()
                                    }
                                    selectedTab = tab
                                },
                                icon = { Icon(imageVector = tab.icon, contentDescription = tab.title) },
                                label = { Text(tab.title) }
                            )
                        }
                    }
                }
            }
        ) { paddingValues ->
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(paddingValues)
            ) {
                when (selectedTab) {
                    MainTab.LISTEN_NOW -> {
                        ListenNowScreen(
                            currentTrack = currentTrack,
                            isPlaying = isPlaying,
                            mixSettings = vkMixSettings,
                            mixSchema = vkMixSchema,
                            isLoadingMixSettings = isLoadingMixSettings,
                            mixSettingsError = mixSettingsError,
                            onLoadMixSettings = { force -> viewModel.loadVkMixSettings(force) },
                            onVkMixClick = { viewModel.playVkMix() },
                            onUpdateMixSettings = { viewModel.updateVkMixSettings(it) },
                            onRadioClick = { viewModel.playRadio(it) },
                            onSettingsClick = { showSettings = true }
                        )
                    }
                    MainTab.LIBRARY -> {
                        LibraryScreen(
                            myTracks = myTracks,
                            offlineTracks = offlineTracks,
                            offlinePlaylists = offlinePlaylists,
                            cachedTrackIds = cachedTrackIds,
                            cachingPlaylistProgress = cachingPlaylistProgress,
                            historyTracks = historyTracks,
                            playlists = playlists,
                            currentTrack = currentTrack,
                            isPlaying = isPlaying,
                            resolvedCovers = resolvedCovers,
                            likedTrackIds = likedTrackIds,
                            downloadedTrackIds = downloadedTrackIds,
                            isLoadingMoreTracks = isLoadingMoreTracks,
                            onLoadMoreTracks = { viewModel.loadMoreMyTracks() },
                            onTrackClick = { track, list -> viewModel.playTrack(track, list) },
                            onPlaylistClick = { playlist -> viewModel.openPlaylist(playlist) },
                            onUncachePlaylistClick = { playlist -> viewModel.uncachePlaylist(playlist) },
                            onLikeClick = { viewModel.toggleTrackLike(it) },
                            onDownloadClick = { track, subfolder -> viewModel.downloadTrack(track, subfolder) },
                            onBatchDownloadClick = { tracks -> viewModel.downloadTracks(tracks, "Favorites") },
                            onBatchDeleteOfflineClick = { tracks -> viewModel.removeOfflineTracks(tracks) },
                            onBatchRemoveFavoritesClick = { tracks -> viewModel.removeTracksFromFavorites(tracks) },
                            onBatchAddToPlaylistClick = { playlist, tracks -> viewModel.addTracksToPlaylist(playlist, tracks) },
                            onLoginClick = { showAuthDialog = true },
                            onSettingsClick = { showSettings = true },
                            isAuthorized = isAuthorized,
                            libraryError = libraryError,
                            onRetryClick = { viewModel.loadLibrary() },
                            onMoreTrackClick = { contextMenuTrack = it },
                            onCreatePlaylistClick = { showCreatePlaylistDialog = true }
                        )
                    }
                    MainTab.SEARCH -> {
                        SearchScreen(
                            searchQuery = searchQuery,
                            searchResults = searchResults,
                            searchPlaylists = searchPlaylists,
                            searchArtists = searchArtists,
                            myLibraryTracks = myTracks,
                            isSearching = isSearching,
                            searchError = searchError,
                            currentTrack = currentTrack,
                            isPlaying = isPlaying,
                            resolvedCovers = resolvedCovers,
                            likedTrackIds = likedTrackIds,
                            downloadedTrackIds = downloadedTrackIds,
                            onSearch = { viewModel.search(it) },
                            onTrackClick = { track, list -> viewModel.playTrack(track, list) },
                            onPlaylistClick = { playlist -> viewModel.openPlaylist(playlist) },
                            onArtistClick = { artist -> viewModel.openArtist(artist) },
                            onLikeClick = { viewModel.toggleTrackLike(it) },
                            onDownloadClick = { viewModel.downloadTrack(it) },
                            onMoreTrackClick = { contextMenuTrack = it },
                            onPausePlayback = { if (isPlaying) viewModel.togglePlayPause() }
                        )
                    }
                }

                // Экран карточки артиста в стиле Apple Music (внутри контентной зоны, таб-бар и мини-плеер остаются на виду)
                if (selectedArtist != null) {
                    selectedArtistDetail?.let { artistDetail ->
                        ArtistDetailScreen(
                            artistDetail = artistDetail,
                            isLoading = isLoadingArtistDetail,
                            likedTrackIds = likedTrackIds,
                            downloadedTrackIds = downloadedTrackIds,
                            currentTrack = currentTrack,
                            isPlaying = isPlaying,
                            resolvedCovers = resolvedCovers,
                            onTrackClick = { track, list -> viewModel.playTrack(track, list) },
                            onAlbumClick = { album -> viewModel.openPlaylist(album) },
                            onToggleLike = { viewModel.toggleTrackLike(it) },
                            onDownloadTrackClick = { viewModel.downloadTrack(it) },
                            onMoreTrackClick = { contextMenuTrack = it },
                            onDismiss = { viewModel.closeArtist() }
                        )
                    }
                }

                // Экран плейлиста / альбома в стиле Apple Music (внутри контентной зоны, таб-бар и мини-плеер остаются на виду)
                if (selectedPlaylist != null) {
                    selectedPlaylist?.let { playlist ->
                        val isUserPlaylist = !playlist.isAlbum && (playlist.ownerId == currentUserId || (playlist.ownerId > 0 && playlists.any { it.id == playlist.id && it.ownerId == playlist.ownerId }))
                        val isPlaylistCached = offlinePlaylists.any { it.fullId == playlist.fullId }
                        val plCachingProgress = cachingPlaylistProgress[playlist.fullId]

                        PlaylistDetailSheet(
                            playlist = playlist,
                            tracks = selectedPlaylistTracks,
                            isLoading = isLoadingPlaylistTracks,
                            isFollowed = playlists.any { it.id == playlist.id && it.ownerId == playlist.ownerId },
                            likedTrackIds = likedTrackIds,
                            downloadedTrackIds = downloadedTrackIds,
                            currentTrack = currentTrack,
                            isPlaying = isPlaying,
                            resolvedCovers = resolvedCovers,
                            isUserPlaylist = isUserPlaylist,
                            userPlaylists = userPlaylists,
                            playlistError = playlistError,
                            isPlaylistCached = isPlaylistCached,
                            cachingProgress = plCachingProgress,
                            onCachePlaylistClick = { viewModel.togglePlaylistCache(playlist, selectedPlaylistTracks) },
                            onRetryClick = { viewModel.openPlaylist(playlist) },
                            onCreateNewPlaylistClick = { showCreatePlaylistDialog = true },
                            onTrackClick = { track, list -> viewModel.playTrack(track, list) },
                            onPlayAllClick = { list ->
                                val playable = PlaybackService.filterPlayableTracks(list)
                                if (playable.isNotEmpty()) {
                                    viewModel.playTrack(playable.first(), playable)
                                } else if (list.isNotEmpty()) {
                                    Toast.makeText(context, "Нет доступных треков", Toast.LENGTH_SHORT).show()
                                }
                            },
                            onShuffleClick = { list ->
                                val playable = PlaybackService.filterPlayableTracks(list)
                                if (playable.isNotEmpty()) {
                                    val shuffled = playable.shuffled()
                                    viewModel.playTrack(shuffled.first(), shuffled)
                                } else if (list.isNotEmpty()) {
                                    Toast.makeText(context, "Нет доступных треков", Toast.LENGTH_SHORT).show()
                                }
                            },
                            onDownloadAllClick = { list -> viewModel.downloadAllInPlaylist(list, playlist.title) },
                            onDownloadTrackClick = { viewModel.downloadTrack(it, playlist.title) },
                            onToggleFollow = { viewModel.togglePlaylistFollow(it) },
                            onToggleLike = { viewModel.toggleTrackLike(it) },
                            onMoreTrackClick = {
                                contextMenuPlaylist = playlist
                                contextMenuTrack = it
                            },
                            onEditPlaylistClick = { pl, title, desc, coverUri ->
                                viewModel.editPlaylist(pl, title, desc, coverUri) { ok ->
                                    val msg = if (ok) "Плейлист обновлён" else "Плейлист сохранён локально"
                                    Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                                }
                            },
                            onBatchDownloadClick = { list -> viewModel.downloadTracks(list, playlist.title) },
                            onBatchAddToPlaylistClick = { targetPl, list -> viewModel.addTracksToPlaylist(targetPl, list) },
                            onBatchRemoveFromPlaylistClick = { list ->
                                viewModel.removeTracksFromPlaylist(playlist, list) { ok ->
                                    val msg = if (ok) "Удалено треков: ${list.size}" else "Не удалось удалить треки"
                                    Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                                }
                            },
                            onDismiss = { viewModel.closePlaylist() }
                        )
                    }
                }
            }
        }

        // Полноэкранный плеер в стиле Apple Music (поверх всех экранов и плейлистов)
        if (showFullPlayer) {
            val currentQueue by viewModel.currentQueue.collectAsState()
            val isCurrentLiked = currentTrack?.let {
                likedTrackIds.contains(it.fullId) || it.isLiked
            } ?: false
            val isCurrentDownloaded = currentTrack?.let {
                downloadedTrackIds.contains(it.fullId) || it.isLocal
            } ?: false

            FullPlayerSheet(
                track = currentTrack,
                isPlaying = isPlaying,
                currentPosFlow = viewModel.currentPosMs,
                durationFlow = viewModel.durationMs,
                isShuffle = isShuffle,
                repeatMode = repeatMode,
                lyrics = lyrics,
                isLyricsLoading = isLyricsLoading,
                queue = currentQueue,
                isLiked = isCurrentLiked,
                isDownloaded = isCurrentDownloaded,
                onLikeClick = {
                    val track = currentTrack
                    if (track != null) {
                        if (track.duration == 0) {
                            viewModel.closeFullPlayer()
                            selectedTab = MainTab.SEARCH
                            val query = if (track.artist.isNotBlank() && track.title.isNotBlank()) {
                                "${track.artist} - ${track.title}"
                            } else {
                                track.title
                            }
                            viewModel.search(query)
                        } else {
                            viewModel.toggleTrackLike(track)
                        }
                    }
                },
                onPlayPauseClick = { viewModel.togglePlayPause() },
                onNextClick = { viewModel.playNext() },
                onPrevClick = { viewModel.playPrevious() },
                onSeekTo = { viewModel.seekTo(it) },
                onToggleShuffle = { viewModel.toggleShuffle() },
                onToggleRepeat = { viewModel.toggleRepeat() },
                onDownloadClick = { currentTrack?.let { viewModel.downloadTrack(it) } },
                onTrackClick = { track, list -> viewModel.playTrack(track, list) },
                onMoveQueueItem = { from, to -> viewModel.moveQueueItem(from, to) },
                onRemoveQueueItem = { idx -> viewModel.removeQueueItem(idx) },
                onMoreClick = {
                    contextMenuPlaylist = selectedPlaylist
                    contextMenuTrack = currentTrack
                },
                onDismiss = { viewModel.closeFullPlayer() }
            )
        }

        // Диалог авторизации ВКонтакте
        if (showAuthDialog) {
            AuthDialog(
                authManager = viewModel.authManager,
                apiClient = viewModel.apiClient,
                onDismiss = { showAuthDialog = false },
                onSuccess = {
                    showAuthDialog = false
                    viewModel.onAuthSuccess()
                }
            )
        }

        // Экран настроек
        if (showSettings) {
            val cacheSizeDisplay by viewModel.cacheSizeDisplay.collectAsState()
            val isCacheEnabled by viewModel.isCacheEnabled.collectAsState()
            val maxCacheMb by viewModel.maxCacheMb.collectAsState()
            val isBtAutoResume by viewModel.isBtAutoResume.collectAsState()
            val isBtAutoPause by viewModel.isBtAutoPause.collectAsState()
            val isSoftFading by viewModel.isSoftFading.collectAsState()
            val isAutoResumeWifiOnly by viewModel.isAutoResumeWifiOnly.collectAsState()
            val pendingDownloadsCount by viewModel.pendingDownloadsCount.collectAsState()
            val isEqEnabled by viewModel.isEqEnabled.collectAsState()
            val eqPresetId by viewModel.eqPresetId.collectAsState()
            val eqBandGains by viewModel.eqBandGains.collectAsState()

            SettingsScreen(
                authManager = viewModel.authManager,
                downloader = viewModel.downloader,
                cacheSizeDisplay = cacheSizeDisplay,
                isCacheEnabled = isCacheEnabled,
                maxCacheMb = maxCacheMb,
                isCacheAllPlayed = isCacheAllPlayed,
                isCacheOnlyFavorites = isCacheOnlyFavorites,
                onToggleCacheEnabled = { viewModel.setCacheEnabled(it) },
                onToggleCacheAllPlayed = { viewModel.setCacheAllPlayed(it) },
                onToggleCacheOnlyFavorites = { viewModel.setCacheOnlyFavorites(it) },
                onSelectMaxCacheMb = { viewModel.setCacheMaxMb(it) },
                onClearCache = { viewModel.clearCache() },
                onClearImageCache = { viewModel.clearImageCache() },
                isBtAutoResume = isBtAutoResume,
                isBtAutoPause = isBtAutoPause,
                isSoftFading = isSoftFading,
                isAutoResumeWifiOnly = isAutoResumeWifiOnly,
                pendingDownloadsCount = pendingDownloadsCount,
                isEqEnabled = isEqEnabled,
                eqPresetId = eqPresetId,
                eqBandGains = eqBandGains,
                onToggleBtAutoResume = { viewModel.setBtAutoResume(it) },
                onToggleBtAutoPause = { viewModel.setBtAutoPause(it) },
                onToggleSoftFading = { viewModel.setSoftFading(it) },
                onToggleAutoResumeWifiOnly = { viewModel.setAutoResumeWifiOnly(it) },
                onClearPendingDownloads = { viewModel.clearPendingDownloads() },
                onToggleEqEnabled = { viewModel.setEqEnabled(it) },
                onSelectEqPreset = { viewModel.selectEqPreset(it) },
                onEqBandGainChange = { band, gain -> viewModel.setEqBandGain(band, gain) },
                onResetEq = { viewModel.resetEqualizer() },
                onLoginClick = {
                    showSettings = false
                    showAuthDialog = true
                },
                onLogoutClick = { viewModel.logout() },
                onCheckUpdateClick = {
                    viewModel.checkForUpdates(isManual = true) {
                        Toast.makeText(
                            context,
                            "У вас установлена последняя версия (v${BuildConfig.VERSION_NAME})",
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                },
                onDismiss = { showSettings = false }
            )
        }

        // Диалог автообновления приложения
        availableUpdate?.let { update ->
            UpdateDialog(
                update = update,
                progress = updateProgress,
                onInstall = { viewModel.installUpdate(update) },
                onDismiss = { viewModel.dismissUpdate() }
            )
        }

        // Контекстное меню трека (3 точки / долгое нажатие)
        contextMenuTrack?.let { track ->
            val isDownloaded = downloadedTrackIds.contains(track.fullId) || track.isLocal
            val isCached = cachedTrackIds.contains(track.fullId) || track.isCached
            TrackContextMenuBottomSheet(
                track = track,
                playlists = userPlaylists,
                isDownloaded = isDownloaded,
                onDownloadClick = {
                    viewModel.downloadTrack(track)
                },
                isCached = isCached,
                onToggleCacheClick = {
                    viewModel.toggleTrackCache(track)
                },
                currentPlaylist = contextMenuPlaylist,
                onRemoveFromPlaylist = { playlist, trackToRemove ->
                    viewModel.removeTrackFromPlaylist(playlist, trackToRemove) { success ->
                        val msg = if (success) "Трек удален из плейлиста" else "Не удалось удалить трек"
                        Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                    }
                },
                onOpenAlbum = if (!track.albumTitle.isNullOrBlank()) {
                    { viewModel.openAlbumByTrack(track) }
                } else null,
                onDismiss = {
                    contextMenuTrack = null
                    contextMenuPlaylist = null
                },
                onPlayNext = {
                    viewModel.playNextInQueue(track)
                    contextMenuTrack = null
                    contextMenuPlaylist = null
                },
                onAddToQueueEnd = {
                    viewModel.addToQueueEnd(track)
                    contextMenuTrack = null
                    contextMenuPlaylist = null
                },
                onSearchArtist = { artistName ->
                    contextMenuTrack = null
                    contextMenuPlaylist = null
                    viewModel.closeFullPlayer()
                    selectedTab = MainTab.SEARCH
                    viewModel.search(artistName)
                },
                onAddToPlaylist = { playlist ->
                    viewModel.addTrackToPlaylist(playlist, track)
                    contextMenuTrack = null
                    contextMenuPlaylist = null
                },
                onCreateNewPlaylist = { title, desc ->
                    viewModel.createPlaylist(title, desc) { newPl ->
                        viewModel.addTrackToPlaylist(newPl, track)
                    }
                    contextMenuTrack = null
                    contextMenuPlaylist = null
                }
            )
        }

        // Диалог создания плейлиста
        if (showCreatePlaylistDialog) {
            CreatePlaylistDialog(
                onDismiss = { showCreatePlaylistDialog = false },
                onConfirm = { title, desc ->
                    viewModel.createPlaylist(title, desc)
                    showCreatePlaylistDialog = false
                }
            )
        }
    }
}

@Composable
fun UpdateDialog(
    update: AppUpdateInfo,
    progress: Int,
    onInstall: () -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Доступно обновление v${update.versionName}") },
        text = {
            Column {
                Text(update.changelog)
                if (progress >= 0) {
                    Spacer(modifier = Modifier.height(16.dp))
                    if (progress == 0) {
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    } else {
                        LinearProgressIndicator(
                            progress = { progress / 100f },
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = if (progress == 0) "Подключение к серверу..." else "Загрузка: $progress%",
                        style = MaterialTheme.typography.bodySmall
                    )
                }

                Spacer(modifier = Modifier.height(12.dp))
                TextButton(
                    onClick = {
                        try {
                            val targetUrl = update.downloadUrl
                            if (com.vktracks.player.data.updater.UpdateSecurity.isTrustedUpdateUrl(targetUrl)) {
                                val intent = Intent(Intent.ACTION_VIEW, Uri.parse(targetUrl)).apply {
                                    flags = Intent.FLAG_ACTIVITY_NEW_TASK
                                }
                                context.startActivity(intent)
                            }
                        } catch (_: Exception) {}
                    },
                    modifier = Modifier.align(Alignment.End)
                ) {
                    Text(
                        text = "Скачать через браузер",
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = onInstall,
                enabled = progress < 0
            ) {
                Text(if (progress >= 0) "Скачивание..." else "Обновить")
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                enabled = progress < 0
            ) {
                Text("Позже")
            }
        }
    )
}
