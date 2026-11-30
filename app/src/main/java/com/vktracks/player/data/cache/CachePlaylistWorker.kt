package com.vktracks.player.data.cache

import android.content.Context
import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.vktracks.player.data.api.NetworkModule
import com.vktracks.player.data.api.VkApiClient
import com.vktracks.player.data.api.VkAuthManager
import com.vktracks.player.data.downloader.FileSanitizer
import com.vktracks.player.data.local.AppDatabase
import com.vktracks.player.data.local.toTrack
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import okhttp3.Request
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * Фоновый воркер WorkManager для кеширования выбранных плейлистов в постоянный оффлайн-кеш.
 * Автоматически докачивает недогруженные треки плейлиста при восстановлении интернета.
 */
@OptIn(UnstableApi::class)
class CachePlaylistWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val db = AppDatabase.getInstance(applicationContext)
        val offlineDao = db.offlineDao()
        val authManager = VkAuthManager(applicationContext)
        val apiClient = VkApiClient(authManager)
        val cacheManager = MediaCacheManager.getInstance(applicationContext)

        val playlists = offlineDao.getCachedPlaylistsList()
        if (playlists.isEmpty()) {
            _progressFlow.value = emptyMap()
            return Result.success()
        }

        var hasRetryableFailure = false

        for (playlist in playlists) {
            if (isStopped) return Result.retry()

            // Сохраняем обложку плейлиста локально для оффлайн-отображения
            if (playlist.localCoverPath.isNullOrBlank() && !playlist.coverUrl.isNullOrBlank()) {
                val savedCover = downloadPlaylistCover(playlist.id, playlist.coverUrl)
                if (savedCover != null) {
                    offlineDao.upsertCachedPlaylist(playlist.copy(localCoverPath = savedCover))
                }
            }

            val entities = offlineDao.getTracksForCachedPlaylist(playlist.id)
            if (entities.isEmpty()) continue

            val total = entities.size
            var done = 0
            _progressFlow.update { it + (playlist.id to (0 to total)) }

            for (entity in entities) {
                if (isStopped) return Result.retry()

                if (cacheManager.isTrackPinned(entity.id)) {
                    if (!entity.isCached) {
                        offlineDao.markTrackCached(entity.id, true)
                    }
                    done++
                    _progressFlow.update { it + (playlist.id to (done to total)) }
                    continue
                }

                var track = entity.toTrack()
                if (track.streamUrl.isBlank() && authManager.isAuthorized()) {
                    track = apiClient.resolveTrack(track)
                }

                if (track.isRestricted) {
                    done++
                    _progressFlow.update { it + (playlist.id to (done to total)) }
                    continue
                }

                var ok = if (track.streamUrl.isNotBlank()) cacheManager.pinTrack(track) else false
                if (!ok && authManager.isAuthorized()) {
                    // Ссылка могла устареть — перерезолвим и пробуем ещё раз
                    val refreshed = apiClient.resolveTrack(track.copy(streamUrl = ""))
                    if (!refreshed.isRestricted && refreshed.streamUrl.isNotBlank()) {
                        track = refreshed
                        ok = cacheManager.pinTrack(track)
                    }
                }

                if (ok) {
                    offlineDao.markTrackCached(entity.id, true, System.currentTimeMillis())
                    done++
                } else {
                    hasRetryableFailure = true
                }
                _progressFlow.update { it + (playlist.id to (done to total)) }
            }

            // Убираем индикатор активного прогресса, если все доступные треки завершены
            if (!hasRetryableFailure || done >= total) {
                _progressFlow.update { it - playlist.id }
            }
        }

        if (!hasRetryableFailure) {
            _progressFlow.value = emptyMap()
        }
        return if (hasRetryableFailure) Result.retry() else Result.success()
    }

    private fun downloadPlaylistCover(playlistId: String, url: String): String? {
        return try {
            val dir = File(applicationContext.filesDir, "covers").apply { mkdirs() }
            val file = File(dir, "offline_pl_${FileSanitizer.sanitize(playlistId)}.jpg")
            if (file.exists() && file.length() > 0L) return file.toURI().toString()
            NetworkModule.downloadClient.newCall(Request.Builder().url(url).build()).execute().use { res ->
                if (!res.isSuccessful) return null
                val bytes = res.body?.bytes() ?: return null
                if (bytes.size < 16) return null
                file.writeBytes(bytes)
                file.toURI().toString()
            }
        } catch (e: Exception) {
            Log.d(TAG, "Cover fetch skipped for $playlistId: ${e.message}")
            null
        }
    }

    companion object {
        private const val TAG = "CachePlaylistWorker"
        private const val WORK_NAME = "vk_tracks_cache_playlists"

        private val _progressFlow = MutableStateFlow<Map<String, Pair<Int, Int>>>(emptyMap())
        val progressFlow: StateFlow<Map<String, Pair<Int, Int>>> = _progressFlow.asStateFlow()

        fun enqueue(context: Context) {
            val constraints = Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .build()
            val req = OneTimeWorkRequestBuilder<CachePlaylistWorker>()
                .setConstraints(constraints)
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 20, TimeUnit.SECONDS)
                .build()
            WorkManager.getInstance(context.applicationContext)
                .enqueueUniqueWork(WORK_NAME, ExistingWorkPolicy.REPLACE, req)
        }
    }
}
