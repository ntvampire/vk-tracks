package com.vktracks.player.data.cache

import android.content.Context
import android.net.Uri
import android.util.Log
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.FileDataSource
import androidx.media3.datasource.TransferListener
import androidx.media3.datasource.cache.Cache
import androidx.media3.datasource.cache.CacheDataSink
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.CacheWriter
import androidx.media3.datasource.cache.ContentMetadata
import androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor
import androidx.media3.datasource.cache.NoOpCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import com.vktracks.player.data.api.NetworkModule
import com.vktracks.player.data.downloader.FileSanitizer
import com.vktracks.player.data.model.Track
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.URI
import java.text.DecimalFormat
import kotlin.coroutines.resume

@UnstableApi
class MediaCacheManager private constructor(private val context: Context) {

    private val prefs = context.getSharedPreferences("media_cache_settings", Context.MODE_PRIVATE)

    companion object {
        @Volatile
        private var instance: MediaCacheManager? = null

        fun getInstance(context: Context): MediaCacheManager {
            return instance ?: synchronized(this) {
                instance ?: MediaCacheManager(context.applicationContext).also { instance = it }
            }
        }

        const val PREF_CACHE_ENABLED = "cache_enabled"
        const val PREF_CACHE_MAX_MB = "cache_max_mb"
        const val PREF_CACHE_ALL_PLAYED = "cache_all_played"
        const val PREF_CACHE_ONLY_FAVORITES = "cache_only_favorites"
        const val DEFAULT_MAX_MB = 2048 // 2 ГБ по умолчанию (как в VKX)
        const val OFFLINE_CACHE_SCHEME = "cache"
        private const val PRELOAD_NEXT_BYTES = 6L * 1024L * 1024L // До 6 МБ опережающего буфера следующего трека
        private const val TAG = "MediaCacheManager"

        fun offlineUri(fullId: String): Uri = Uri.parse("$OFFLINE_CACHE_SCHEME://vktracks/$fullId")
    }

    private val streamCacheDir = File(context.cacheDir, "media_stream_cache").apply { if (!exists()) mkdirs() }
    private val pinnedCacheDir = File(context.filesDir, "media_offline_cache").apply { if (!exists()) mkdirs() }
    private val pinnedHlsDir = File(context.filesDir, "media_offline_hls").apply { if (!exists()) mkdirs() }
    private val databaseProvider = StandaloneDatabaseProvider(context)

    /**
     * Автоматический LRU-кеш для проигрываемых и предзагружаемых треков.
     */
    val simpleCache: SimpleCache

    /**
     * Закреплённый оффлайн-кеш (плейлисты и треки по кнопке «Кешировать») — не вытесняется LRU.
     */
    val pinnedCache: SimpleCache

    @Volatile
    var isUriFavoriteCheck: ((String) -> Boolean)? = null

    init {
        val maxMb = prefs.getInt(PREF_CACHE_MAX_MB, DEFAULT_MAX_MB)
        val maxBytes = if (maxMb <= 0) 50L * 1024 * 1024 * 1024 else maxMb.toLong() * 1024 * 1024
        val evictor = LeastRecentlyUsedCacheEvictor(maxBytes)
        simpleCache = SimpleCache(streamCacheDir, evictor, databaseProvider)
        pinnedCache = SimpleCache(pinnedCacheDir, NoOpCacheEvictor(), databaseProvider)
    }

    private fun createHttpFactory(): DefaultHttpDataSource.Factory {
        return DefaultHttpDataSource.Factory()
            .setUserAgent("VKTracks/1.0 (Android)")
            .setConnectTimeoutMs(15000)
            .setReadTimeoutMs(30000)
            .setAllowCrossProtocolRedirects(false)
    }

    fun isCacheEnabled(): Boolean = prefs.getBoolean(PREF_CACHE_ENABLED, true)

    fun setCacheEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(PREF_CACHE_ENABLED, enabled).apply()
    }

    fun isCacheAllPlayed(): Boolean = prefs.getBoolean(PREF_CACHE_ALL_PLAYED, true)

    fun setCacheAllPlayed(enabled: Boolean) {
        prefs.edit().putBoolean(PREF_CACHE_ALL_PLAYED, enabled).apply()
    }

    fun isCacheOnlyFavorites(): Boolean = prefs.getBoolean(PREF_CACHE_ONLY_FAVORITES, false)

    fun setCacheOnlyFavorites(enabled: Boolean) {
        prefs.edit().putBoolean(PREF_CACHE_ONLY_FAVORITES, enabled).apply()
    }

    fun getMaxCacheMb(): Int = prefs.getInt(PREF_CACHE_MAX_MB, DEFAULT_MAX_MB)

    fun setMaxCacheMb(mb: Int) {
        prefs.edit().putInt(PREF_CACHE_MAX_MB, mb).apply()
    }

    fun getCurrentCacheSizeBytes(): Long {
        return try {
            simpleCache.cacheSpace + pinnedCache.cacheSpace + getPinnedHlsSizeBytes()
        } catch (_: Exception) {
            0L
        }
    }

    private fun getPinnedHlsSizeBytes(): Long {
        return try {
            pinnedHlsDir.listFiles()?.sumOf { if (it.isFile) it.length() else 0L } ?: 0L
        } catch (_: Exception) {
            0L
        }
    }

    fun getFormattedCacheSize(): String {
        val bytes = getCurrentCacheSizeBytes()
        if (bytes <= 0) return "0 МБ"
        val mb = bytes.toDouble() / (1024 * 1024)
        return if (mb >= 1024) {
            DecimalFormat("#.## ГБ").format(mb / 1024)
        } else {
            DecimalFormat("#.# МБ").format(mb)
        }
    }

    /**
     * Очищает временный авто-кеш (streamCache), не затрагивая вручную закреплённый оффлайн-кеш.
     */
    fun clearCache() {
        clearSimpleCache(simpleCache)
    }

    /**
     * Полностью удаляет вручную закешированные треки/плейлисты (раздел Оффлайн).
     */
    fun clearPinnedOfflineCache() {
        clearSimpleCache(pinnedCache)
        try {
            pinnedHlsDir.listFiles()?.forEach { if (it.isFile) it.delete() }
        } catch (_: Exception) {}
    }

    private fun clearSimpleCache(cache: SimpleCache) {
        try {
            val keys = cache.keys.toList()
            for (key in keys) {
                try {
                    cache.removeResource(key)
                } catch (_: Exception) {}
            }
        } catch (_: Exception) {}
    }

    fun getPinnedHlsFile(fullId: String): File? {
        val file = File(pinnedHlsDir, "${FileSanitizer.sanitize(fullId)}.ts")
        return if (file.exists() && file.length() > 0L) file else null
    }

    fun isTrackPinned(fullId: String): Boolean {
        if (fullId.isBlank()) return false
        if (getPinnedHlsFile(fullId) != null) return true
        return isCacheComplete(pinnedCache, fullId)
    }

    fun isTrackFullyCached(fullId: String): Boolean {
        if (fullId.isBlank()) return false
        if (getPinnedHlsFile(fullId) != null) return true
        return isCacheComplete(pinnedCache, fullId) || isCacheComplete(simpleCache, fullId)
    }

    fun hasAnyCachedBytes(keyOrUrl: String): Boolean {
        if (keyOrUrl.isBlank()) return false
        if (getPinnedHlsFile(keyOrUrl) != null) return true
        return try {
            pinnedCache.getCachedBytes(keyOrUrl, 0, 1024L * 64L) > 0L ||
                simpleCache.getCachedBytes(keyOrUrl, 0, 1024L * 64L) > 0L
        } catch (_: Exception) {
            false
        }
    }

    private fun isCacheComplete(cache: Cache, key: String): Boolean {
        return try {
            val contentLength = ContentMetadata.getContentLength(cache.getContentMetadata(key))
            if (contentLength == C.LENGTH_UNSET.toLong() || contentLength <= 0L) {
                false
            } else {
                cache.getCachedBytes(key, 0L, contentLength) >= contentLength
            }
        } catch (_: Exception) {
            false
        }
    }

    fun unpinTrack(fullId: String) {
        try {
            pinnedCache.removeResource(fullId)
        } catch (_: Exception) {}
        try {
            val hlsFile = File(pinnedHlsDir, "${FileSanitizer.sanitize(fullId)}.ts")
            if (hlsFile.exists()) hlsFile.delete()
        } catch (_: Exception) {}
    }

    /**
     * Фоновая предзагрузка следующего трека очереди в временный streamCache.
     * Использует track.fullId в качестве ключа кеша, чтобы при переходе ExoPlayer не делал повторный запрос.
     */
    suspend fun preloadTrack(track: Track, maxBytes: Long = PRELOAD_NEXT_BYTES) {
        if (!isCacheEnabled() || track.isLocal || track.isRestricted || track.duration <= 0) return
        val url = track.streamUrl
        if (url.isBlank() || isLiveStreamUri(url) || url.contains(".m3u8", ignoreCase = true)) return

        // Если уже закеширован полностью или предзагружено >= 2 МБ — повторно не качаем
        if (isTrackPinned(track.fullId) || isCacheComplete(simpleCache, track.fullId)) return
        val alreadyBuffered = try {
            simpleCache.getCachedBytes(track.fullId, 0L, maxBytes)
        } catch (_: Exception) {
            0L
        }
        if (alreadyBuffered >= minOf(maxBytes, 2L * 1024L * 1024L)) return

        withContext(Dispatchers.IO) {
            val httpFactory = createHttpFactory()
            val cacheSink = CacheDataSink.Factory()
                .setCache(simpleCache)
                .setFragmentSize(CacheDataSink.DEFAULT_FRAGMENT_SIZE)
            val cacheDataSource = CacheDataSource.Factory()
                .setCache(simpleCache)
                .setUpstreamDataSourceFactory(httpFactory)
                .setCacheWriteDataSinkFactory(cacheSink)
                .setCacheReadDataSourceFactory(FileDataSource.Factory())
                .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
                .createDataSource()

            val dataSpec = DataSpec.Builder()
                .setUri(Uri.parse(url))
                .setKey(track.fullId)
                .setLength(maxBytes)
                .build()

            runCancellableCacheWriter(cacheDataSource, dataSpec)
        }
    }

    /**
     * Закрепляет трек целиком в постоянном оффлайн-кеше (без вытеснения LRU).
     * Если трек уже был в streamCache — недостающие части докачиваются, а готовые копируются без трафика.
     */
    suspend fun pinTrack(track: Track): Boolean = withContext(Dispatchers.IO) {
        if (track.isRestricted) return@withContext false
        if (isTrackPinned(track.fullId)) return@withContext true

        val url = track.streamUrl
        if (url.isBlank()) return@withContext false

        if (url.contains(".m3u8", ignoreCase = true)) {
            return@withContext pinHlsTrack(track.fullId, url)
        }

        val httpFactory = createHttpFactory()
        // Читаем из streamCache (если пользователь уже слушал этот трек!) с дозагрузкой по HTTP
        val streamReadUpstream = CacheDataSource.Factory()
            .setCache(simpleCache)
            .setUpstreamDataSourceFactory(httpFactory)
            .setCacheWriteDataSinkFactory(null)
            .setCacheReadDataSourceFactory(FileDataSource.Factory())
            .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)

        val pinnedSink = CacheDataSink.Factory()
            .setCache(pinnedCache)
            .setFragmentSize(CacheDataSink.DEFAULT_FRAGMENT_SIZE)

        val pinnedWriteSource = CacheDataSource.Factory()
            .setCache(pinnedCache)
            .setUpstreamDataSourceFactory(streamReadUpstream)
            .setCacheWriteDataSinkFactory(pinnedSink)
            .setCacheReadDataSourceFactory(FileDataSource.Factory())
            .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
            .createDataSource()

        val dataSpec = DataSpec.Builder()
            .setUri(Uri.parse(url))
            .setKey(track.fullId)
            .build()

        runCancellableCacheWriter(pinnedWriteSource, dataSpec)
        isTrackPinned(track.fullId)
    }

    private suspend fun runCancellableCacheWriter(
        dataSource: CacheDataSource,
        dataSpec: DataSpec
    ): Boolean = suspendCancellableCoroutine { cont ->
        val writer = CacheWriter(dataSource, dataSpec, ByteArray(32 * 1024), null)
        cont.invokeOnCancellation {
            try {
                writer.cancel()
            } catch (_: Exception) {}
        }
        try {
            writer.cache()
            if (cont.isActive) cont.resume(true)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.d(TAG, "CacheWriter stopped for key=${dataSpec.key}: ${e.message}")
            if (cont.isActive) cont.resume(false)
        }
    }

    private fun pinHlsTrack(fullId: String, m3u8Url: String): Boolean {
        val target = File(pinnedHlsDir, "${FileSanitizer.sanitize(fullId)}.ts")
        val temp = File(pinnedHlsDir, "${FileSanitizer.sanitize(fullId)}_${System.nanoTime()}.tmp")
        return try {
            val segmentUrls = resolveHlsSegmentUrls(m3u8Url)
            if (segmentUrls.isEmpty()) return false
            val client = NetworkModule.downloadClient
            FileOutputStream(temp).use { output ->
                for (segUrl in segmentUrls) {
                    val req = Request.Builder().url(segUrl).build()
                    client.newCall(req).execute().use { res ->
                        if (!res.isSuccessful) throw IOException("HLS segment HTTP ${res.code}")
                        val body = res.body ?: throw IOException("Empty HLS segment")
                        body.byteStream().use { input -> input.copyTo(output) }
                    }
                }
                output.flush()
            }
            if (target.exists()) target.delete()
            if (!temp.renameTo(target)) {
                temp.copyTo(target, overwrite = true)
            }
            target.exists() && target.length() > 0L
        } catch (e: Exception) {
            Log.w(TAG, "Failed to pin HLS track $fullId: ${e.message}")
            false
        } finally {
            if (temp.exists()) temp.delete()
        }
    }

    private fun resolveHlsSegmentUrls(m3u8Url: String, depth: Int = 0): List<String> {
        if (depth > 5) return emptyList()
        val client = NetworkModule.downloadClient
        val text = client.newCall(Request.Builder().url(m3u8Url).build()).execute().use { res ->
            if (!res.isSuccessful) throw IOException("HLS playlist HTTP ${res.code}")
            res.body?.string() ?: throw IOException("Empty HLS playlist")
        }
        val baseUri = URI(m3u8Url)
        val lines = text.lines().map { it.trim() }.filter { it.isNotEmpty() }
        if (lines.any { it.startsWith("#EXT-X-KEY", true) && !it.contains("METHOD=NONE", true) }) {
            return emptyList()
        }

        var bestVariantUrl: String? = null
        var bestBw = -1L
        var currentBw = 0L
        for (line in lines) {
            if (line.startsWith("#EXT-X-STREAM-INF", true)) {
                currentBw = Regex("""BANDWIDTH=(\d+)""", RegexOption.IGNORE_CASE)
                    .find(line)?.groupValues?.get(1)?.toLongOrNull() ?: 0L
            } else if (!line.startsWith("#") && line.contains(".m3u8", true)) {
                val resolved = resolveUrl(baseUri, line)
                if (currentBw >= bestBw) {
                    bestBw = currentBw
                    bestVariantUrl = resolved
                }
                currentBw = 0L
            }
        }
        if (bestVariantUrl != null) {
            return resolveHlsSegmentUrls(bestVariantUrl, depth + 1)
        }
        val child = lines.firstOrNull { !it.startsWith("#") && it.contains(".m3u8", true) }
        if (child != null) {
            return resolveHlsSegmentUrls(resolveUrl(baseUri, child), depth + 1)
        }
        return lines.filter { !it.startsWith("#") }.map { resolveUrl(baseUri, it) }
    }

    private fun resolveUrl(baseUri: URI, line: String): String {
        return try {
            if (line.startsWith("http://", true) || line.startsWith("https://", true)) {
                line
            } else {
                baseUri.resolve(line).toString()
            }
        } catch (_: Exception) {
            baseUri.toString().substringBeforeLast("/") + "/" + line
        }
    }

    fun isLiveStreamUri(uriStr: String): Boolean {
        if (uriStr.isBlank()) return false
        return uriStr.contains("icecast", ignoreCase = true) ||
            uriStr.contains("radiorecord", ignoreCase = true) ||
            uriStr.contains("cdnvideo", ignoreCase = true) ||
            uriStr.contains("hostingradio", ignoreCase = true) ||
            uriStr.contains("studio21", ignoreCase = true) ||
            uriStr.contains(".aacp", ignoreCase = true) ||
            uriStr.contains("/live/", ignoreCase = true) ||
            uriStr.contains("/live?", ignoreCase = true) ||
            uriStr.contains("stream.", ignoreCase = true)
    }

    fun getDataSourceFactory(): DataSource.Factory {
        val httpFactory = createHttpFactory()

        val streamSink = CacheDataSink.Factory()
            .setCache(simpleCache)
            .setFragmentSize(CacheDataSink.DEFAULT_FRAGMENT_SIZE)

        // Цепочка 1: pinnedCache (только чтение) -> streamCache (чтение + запись) -> HTTP
        val streamReadWriteFactory = CacheDataSource.Factory()
            .setCache(simpleCache)
            .setUpstreamDataSourceFactory(httpFactory)
            .setCacheWriteDataSinkFactory(streamSink)
            .setCacheReadDataSourceFactory(FileDataSource.Factory())
            .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)

        val pinnedWithStreamFallbackFactory = CacheDataSource.Factory()
            .setCache(pinnedCache)
            .setUpstreamDataSourceFactory(streamReadWriteFactory)
            .setCacheWriteDataSinkFactory(null)
            .setCacheReadDataSourceFactory(FileDataSource.Factory())
            .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)

        // Цепочка 2 (когда авто-кеширование выключено): pinnedCache (только чтение) -> HTTP без записи в кеш
        val pinnedReadHttpFallbackFactory = CacheDataSource.Factory()
            .setCache(pinnedCache)
            .setUpstreamDataSourceFactory(httpFactory)
            .setCacheWriteDataSinkFactory(null)
            .setCacheReadDataSourceFactory(FileDataSource.Factory())
            .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)

        // Цепочка 3 (строгий оффлайн cache:// URI): pinnedCache -> streamCache (без выхода в сеть)
        val offlineStreamOnlyFactory = CacheDataSource.Factory()
            .setCache(simpleCache)
            .setUpstreamDataSourceFactory(null)
            .setCacheWriteDataSinkFactory(null)
            .setCacheReadDataSourceFactory(FileDataSource.Factory())
            .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)

        val offlinePinnedFactory = CacheDataSource.Factory()
            .setCache(pinnedCache)
            .setUpstreamDataSourceFactory(offlineStreamOnlyFactory)
            .setCacheWriteDataSinkFactory(null)
            .setCacheReadDataSourceFactory(FileDataSource.Factory())
            .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)

        return object : DataSource.Factory {
            override fun createDataSource(): DataSource {
                val httpSource = httpFactory.createDataSource()
                val cachingSource = pinnedWithStreamFallbackFactory.createDataSource()
                val readOnlyPinnedSource = pinnedReadHttpFallbackFactory.createDataSource()
                val offlineSource = offlinePinnedFactory.createDataSource()

                return object : DataSource {
                    private var activeSource: DataSource = cachingSource

                    override fun addTransferListener(transferListener: TransferListener) {
                        httpSource.addTransferListener(transferListener)
                        cachingSource.addTransferListener(transferListener)
                        readOnlyPinnedSource.addTransferListener(transferListener)
                        offlineSource.addTransferListener(transferListener)
                    }

                    override fun open(dataSpec: DataSpec): Long {
                        val uri = dataSpec.uri
                        val uriStr = uri.toString()
                        if (uri.scheme == OFFLINE_CACHE_SCHEME) {
                            activeSource = offlineSource
                            return activeSource.open(dataSpec)
                        }

                        val isLive = isLiveStreamUri(uriStr)
                        val shouldCache = if (isLive || !isCacheEnabled()) {
                            false
                        } else if (isCacheOnlyFavorites()) {
                            isUriFavoriteCheck?.invoke(uriStr) ?: false
                        } else {
                            isCacheAllPlayed()
                        }

                        activeSource = when {
                            isLive -> httpSource
                            shouldCache -> cachingSource
                            else -> readOnlyPinnedSource
                        }
                        return activeSource.open(dataSpec)
                    }

                    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
                        return activeSource.read(buffer, offset, length)
                    }

                    override fun getUri(): Uri? = activeSource.uri

                    override fun getResponseHeaders(): Map<String, List<String>> = activeSource.responseHeaders

                    override fun close() {
                        activeSource.close()
                    }
                }
            }
        }
    }
}
