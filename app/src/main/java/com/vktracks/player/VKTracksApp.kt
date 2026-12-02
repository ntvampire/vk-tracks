package com.vktracks.player

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.os.Build
import coil.ImageLoader
import coil.ImageLoaderFactory
import coil.disk.DiskCache
import coil.memory.MemoryCache
import com.vktracks.player.data.api.NetworkModule
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class VKTracksApp : Application(), ImageLoaderFactory {

    override fun onCreate() {
        super.onCreate()
        instance = this
        installCrashHandler()
        createNotificationChannels()
    }

    private fun installCrashHandler() {
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            try {
                val sw = StringWriter()
                throwable.printStackTrace(PrintWriter(sw))
                val timestamp = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())
                val report = buildString {
                    appendLine("Time: $timestamp (v${BuildConfig.VERSION_NAME}/${BuildConfig.VERSION_CODE})")
                    appendLine("Device: ${Build.MANUFACTURER} ${Build.MODEL} (Android ${Build.VERSION.RELEASE}, SDK ${Build.VERSION.SDK_INT})")
                    appendLine("Thread: ${thread.name}")
                    appendLine(sw.toString())
                }.take(8000)
                getSharedPreferences(CRASH_PREFS, Context.MODE_PRIVATE)
                    .edit()
                    .putString(KEY_LAST_CRASH, report)
                    .commit()
            } catch (_: Throwable) {}
            previous?.uncaughtException(thread, throwable)
        }
    }

    override fun newImageLoader(): ImageLoader {
        return ImageLoader.Builder(this)
            .okHttpClient { NetworkModule.imageClient }
            .memoryCache {
                MemoryCache.Builder(this)
                    .maxSizePercent(0.25)
                    .build()
            }
            .diskCache {
                DiskCache.Builder()
                    .directory(cacheDir.resolve("image_cache"))
                    .maxSizeBytes(150L * 1024 * 1024)
                    .build()
            }
            .respectCacheHeaders(false)
            .dispatcher(kotlinx.coroutines.Dispatchers.IO)
            .build()
    }

    private fun createNotificationChannels() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val notificationManager = getSystemService(NotificationManager::class.java)

            val playbackChannel = NotificationChannel(
                PLAYBACK_CHANNEL_ID,
                "Воспроизведение музыки",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Управление воспроизведением треков и экран блокировки"
                setShowBadge(false)
            }

            val downloadChannel = NotificationChannel(
                DOWNLOAD_CHANNEL_ID,
                "Загрузка треков",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Прогресс скачивания аудиофайлов"
            }

            notificationManager?.createNotificationChannel(playbackChannel)
            notificationManager?.createNotificationChannel(downloadChannel)
        }
    }

    companion object {
        lateinit var instance: VKTracksApp
            private set

        const val PLAYBACK_CHANNEL_ID = "vk_tracks_playback"
        const val DOWNLOAD_CHANNEL_ID = "vk_tracks_downloads"
        private const val CRASH_PREFS = "crash_diagnostics_prefs"
        private const val KEY_LAST_CRASH = "last_crash_log"

        fun getLastCrashLog(context: Context): String? {
            return try {
                context.getSharedPreferences(CRASH_PREFS, Context.MODE_PRIVATE)
                    .getString(KEY_LAST_CRASH, null)
                    ?.takeIf { it.isNotBlank() }
            } catch (_: Exception) {
                null
            }
        }

        fun clearLastCrashLog(context: Context) {
            try {
                context.getSharedPreferences(CRASH_PREFS, Context.MODE_PRIVATE)
                    .edit()
                    .remove(KEY_LAST_CRASH)
                    .apply()
            } catch (_: Exception) {}
        }
    }
}
