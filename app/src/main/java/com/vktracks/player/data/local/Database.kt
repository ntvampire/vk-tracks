package com.vktracks.player.data.local

import android.content.Context
import androidx.room.*
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.vktracks.player.data.model.Playlist
import com.vktracks.player.data.model.Track
import kotlinx.coroutines.flow.Flow

@Entity(
    tableName = "tracks",
    indices = [
        Index(value = ["isDownloaded"], name = "index_tracks_isDownloaded"),
        Index(value = ["isLiked"], name = "index_tracks_isLiked"),
        Index(value = ["lastPlayedTimestamp"], name = "index_tracks_lastPlayedTimestamp"),
        Index(value = ["isCached"], name = "index_tracks_isCached")
    ]
)
data class TrackEntity(
    @PrimaryKey val id: String, // ownerId_id
    val trackId: Long,
    val ownerId: Long,
    val title: String,
    val artist: String,
    val duration: Int,
    val streamUrl: String,
    val coverUrl: String?,
    val albumTitle: String?,
    val isExplicit: Boolean,
    val lyricsId: Long?,
    val accessKey: String?,
    val isLiked: Boolean,
    val localFilePath: String?,
    val isDownloaded: Boolean = false,
    val lastPlayedTimestamp: Long = 0,
    val isCached: Boolean = false,
    val cachedTimestamp: Long = 0
)

@Entity(tableName = "cached_playlists")
data class CachedPlaylistEntity(
    @PrimaryKey val id: String, // ownerId_id
    val playlistId: Long,
    val ownerId: Long,
    val title: String,
    val description: String? = null,
    val coverUrl: String? = null,
    val localCoverPath: String? = null,
    val isAlbum: Boolean = false,
    val trackCount: Int = 0,
    val updatedAt: Long = System.currentTimeMillis()
)

@Entity(
    tableName = "cached_playlist_tracks",
    primaryKeys = ["playlistId", "trackId"],
    indices = [
        Index(value = ["playlistId"], name = "index_cpt_playlistId"),
        Index(value = ["trackId"], name = "index_cpt_trackId")
    ]
)
data class CachedPlaylistTrackEntity(
    val playlistId: String,
    val trackId: String,
    val position: Int
)

fun CachedPlaylistEntity.toPlaylist(): Playlist = Playlist(
    id = playlistId,
    ownerId = ownerId,
    title = title,
    description = description,
    coverUrl = localCoverPath?.takeIf { it.isNotBlank() } ?: coverUrl,
    count = trackCount,
    isAlbum = isAlbum
)

fun TrackEntity.toTrack(): Track = Track(
    id = trackId,
    ownerId = ownerId,
    title = title,
    artist = artist,
    duration = duration,
    streamUrl = streamUrl,
    coverUrl = coverUrl,
    albumTitle = albumTitle,
    isExplicit = isExplicit,
    lyricsId = lyricsId,
    accessKey = accessKey,
    isLiked = isLiked,
    localFilePath = localFilePath,
    isCached = isCached
)

fun Track.toEntityPreserveDefaults(): TrackEntity = TrackEntity(
    id = fullId,
    trackId = id,
    ownerId = ownerId,
    title = title,
    artist = artist,
    duration = duration,
    streamUrl = streamUrl,
    coverUrl = coverUrl,
    albumTitle = albumTitle,
    isExplicit = isExplicit,
    lyricsId = lyricsId,
    accessKey = accessKey,
    isLiked = isLiked,
    localFilePath = localFilePath,
    isDownloaded = false
)

@Dao
interface OfflineDao {
    @Query("SELECT * FROM tracks WHERE isCached = 1 ORDER BY cachedTimestamp DESC")
    fun observeCachedTracks(): Flow<List<TrackEntity>>

    @Query("SELECT * FROM tracks WHERE isCached = 1 ORDER BY cachedTimestamp DESC")
    suspend fun getCachedTracksList(): List<TrackEntity>

    @Query("SELECT id FROM tracks WHERE isCached = 1")
    suspend fun getCachedTrackIds(): List<String>

    @Query("UPDATE tracks SET isCached = :cached, cachedTimestamp = :timestamp WHERE id = :id")
    suspend fun markTrackCached(id: String, cached: Boolean, timestamp: Long = System.currentTimeMillis())

    @Query("UPDATE tracks SET isCached = 0, cachedTimestamp = 0 WHERE isCached = 1")
    suspend fun clearAllCachedTrackFlags()

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertCachedPlaylist(playlist: CachedPlaylistEntity)

    @Query("SELECT * FROM cached_playlists ORDER BY updatedAt DESC")
    fun observeCachedPlaylists(): Flow<List<CachedPlaylistEntity>>

    @Query("SELECT * FROM cached_playlists ORDER BY updatedAt DESC")
    suspend fun getCachedPlaylistsList(): List<CachedPlaylistEntity>

    @Query("SELECT * FROM tracks WHERE isDownloaded = 1 OR isCached = 1 ORDER BY title ASC")
    suspend fun getAllOfflineTracksList(): List<TrackEntity>

    @Query("SELECT * FROM cached_playlists WHERE id = :playlistId LIMIT 1")
    suspend fun getCachedPlaylist(playlistId: String): CachedPlaylistEntity?

    @Query("SELECT trackId FROM cached_playlist_tracks WHERE playlistId = :playlistId ORDER BY position ASC")
    suspend fun getPlaylistTrackIds(playlistId: String): List<String>

    @Query(
        """
        SELECT t.* FROM tracks t
        INNER JOIN cached_playlist_tracks cpt ON t.id = cpt.trackId
        WHERE cpt.playlistId = :playlistId
        ORDER BY cpt.position ASC
        """
    )
    suspend fun getTracksForCachedPlaylist(playlistId: String): List<TrackEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertPlaylistTrackRefs(refs: List<CachedPlaylistTrackEntity>)

    @Query("DELETE FROM cached_playlist_tracks WHERE playlistId = :playlistId")
    suspend fun deletePlaylistTrackRefs(playlistId: String)

    @Query("DELETE FROM cached_playlists WHERE id = :playlistId")
    suspend fun deleteCachedPlaylist(playlistId: String)

    @Query("SELECT COUNT(*) FROM cached_playlist_tracks WHERE trackId = :trackId")
    suspend fun countPlaylistReferences(trackId: String): Int

    @Transaction
    suspend fun replacePlaylistTrackRefs(playlistId: String, refs: List<CachedPlaylistTrackEntity>) {
        deletePlaylistTrackRefs(playlistId)
        if (refs.isNotEmpty()) {
            insertPlaylistTrackRefs(refs)
        }
    }
}

@Entity(tableName = "playlist_covers")
data class PlaylistCoverEntity(
    @PrimaryKey val playlistId: String, // ownerId_id
    val localCoverPath: String,
    val updatedAt: Long = System.currentTimeMillis()
)

@Entity(tableName = "pending_downloads")
data class PendingDownloadEntity(
    @PrimaryKey val id: String, // ownerId_id
    val trackId: Long,
    val ownerId: Long,
    val title: String,
    val artist: String,
    val duration: Int,
    val streamUrl: String,
    val coverUrl: String?,
    val albumTitle: String?,
    val isExplicit: Boolean,
    val lyricsId: Long?,
    val accessKey: String?,
    val isLiked: Boolean,
    val subfolder: String? = null,
    val createdAt: Long = System.currentTimeMillis(),
    val retryCount: Int = 0,
    val lastError: String? = null
)

@Dao
interface PendingDownloadDao {
    @Query("SELECT * FROM pending_downloads ORDER BY createdAt ASC")
    suspend fun getAllPending(): List<PendingDownloadEntity>

    @Query("SELECT COUNT(*) FROM pending_downloads")
    fun observePendingCount(): Flow<Int>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(item: PendingDownloadEntity)

    @Query("DELETE FROM pending_downloads WHERE id = :id")
    suspend fun deleteById(id: String)

    @Query("UPDATE pending_downloads SET retryCount = retryCount + 1, lastError = :error WHERE id = :id")
    suspend fun incrementRetry(id: String, error: String?)

    @Query("DELETE FROM pending_downloads")
    suspend fun clearAll()
}

fun PendingDownloadEntity.toTrack(): Track = Track(
    id = trackId,
    ownerId = ownerId,
    title = title,
    artist = artist,
    duration = duration,
    streamUrl = streamUrl,
    coverUrl = coverUrl,
    albumTitle = albumTitle,
    isExplicit = isExplicit,
    lyricsId = lyricsId,
    accessKey = accessKey,
    isLiked = isLiked
)

fun Track.toPendingDownload(subfolder: String? = null, lastError: String? = null): PendingDownloadEntity =
    PendingDownloadEntity(
        id = fullId,
        trackId = id,
        ownerId = ownerId,
        title = title,
        artist = artist,
        duration = duration,
        streamUrl = streamUrl,
        coverUrl = coverUrl,
        albumTitle = albumTitle,
        isExplicit = isExplicit,
        lyricsId = lyricsId,
        accessKey = accessKey,
        isLiked = isLiked,
        subfolder = subfolder,
        lastError = lastError
    )

@Dao
interface PlaylistCoverDao {
    @Query("SELECT * FROM playlist_covers")
    suspend fun getAll(): List<PlaylistCoverEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(cover: PlaylistCoverEntity)

    @Query("DELETE FROM playlist_covers WHERE playlistId = :playlistId")
    suspend fun delete(playlistId: String)
}

data class TrackCoverTuple(
    @ColumnInfo(name = "id") val id: String,
    @ColumnInfo(name = "coverUrl") val coverUrl: String?
)

@Dao
interface TrackDao {
    @Query("SELECT id, coverUrl FROM tracks WHERE coverUrl IS NOT NULL AND coverUrl != ''")
    suspend fun getAllCachedCovers(): List<TrackCoverTuple>

    @Query("SELECT * FROM tracks WHERE isDownloaded = 1 ORDER BY title ASC")
    fun getDownloadedTracks(): Flow<List<TrackEntity>>

    @Query("SELECT * FROM tracks WHERE isDownloaded = 1 ORDER BY title ASC")
    suspend fun getDownloadedTracksList(): List<TrackEntity>

    @Query("SELECT * FROM tracks WHERE isLiked = 1 ORDER BY title ASC")
    suspend fun getLikedTracksList(): List<TrackEntity>

    @Query(
        """
        SELECT * FROM tracks
        WHERE title LIKE '%' || REPLACE(REPLACE(REPLACE(:query, '\', '\\'), '%', '\%'), '_', '\_') || '%' ESCAPE '\'
           OR artist LIKE '%' || REPLACE(REPLACE(REPLACE(:query, '\', '\\'), '%', '\%'), '_', '\_') || '%' ESCAPE '\'
        ORDER BY title ASC LIMIT 50
        """
    )
    suspend fun searchTracks(query: String): List<TrackEntity>

    @Query("SELECT * FROM tracks WHERE lastPlayedTimestamp > 0 ORDER BY lastPlayedTimestamp DESC LIMIT 100")
    fun getHistoryTracks(): Flow<List<TrackEntity>>

    @Query("SELECT * FROM tracks WHERE id = :id LIMIT 1")
    suspend fun getTrackById(id: String): TrackEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertOrUpdate(track: TrackEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(tracks: List<TrackEntity>)

    @Query("UPDATE tracks SET isDownloaded = 0, localFilePath = NULL WHERE id = :id")
    suspend fun removeDownload(id: String)

    @Query("UPDATE tracks SET isLiked = :isLiked WHERE id = :id")
    suspend fun updateLike(id: String, isLiked: Boolean)

    @Query("UPDATE tracks SET coverUrl = :coverUrl WHERE id = :id")
    suspend fun updateCover(id: String, coverUrl: String)

    @Query("UPDATE tracks SET coverUrl = NULL WHERE isDownloaded = 0")
    suspend fun clearCachedTrackCovers()
}

private val MIGRATION_1_2 = object : Migration(1, 2) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("DROP TABLE IF EXISTS cover_cache")
    }
}

private val MIGRATION_2_3 = object : Migration(2, 3) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("UPDATE tracks SET coverUrl = NULL WHERE isDownloaded = 0")
    }
}

private val MIGRATION_3_4 = object : Migration(3, 4) {
    override fun migrate(db: SupportSQLiteDatabase) {
        // Очищаем потенциально некорректные обложки из сторонних плейлистов,
        // чтобы они подгрузились заново строго по правилам v1.0.48
        db.execSQL("UPDATE tracks SET coverUrl = NULL WHERE isDownloaded = 0")
    }
}

private val MIGRATION_4_5 = object : Migration(4, 5) {
    override fun migrate(db: SupportSQLiteDatabase) {
        // Сбрасываем кэш обложек для чистой строгой иерархии v1.0.50
        db.execSQL("UPDATE tracks SET coverUrl = NULL WHERE isDownloaded = 0")
    }
}

private val MIGRATION_5_6 = object : Migration(5, 6) {
    override fun migrate(db: SupportSQLiteDatabase) {
        // Очищаем кэш старых обложек из ВК для перехода на официальные HD-обложки Apple iTunes
        db.execSQL("UPDATE tracks SET coverUrl = NULL WHERE isDownloaded = 0")
    }
}

private val MIGRATION_6_7 = object : Migration(6, 7) {
    override fun migrate(db: SupportSQLiteDatabase) {
        // Сброс некорректно сопоставленных сборников и караоке для строгого отбора
        db.execSQL("UPDATE tracks SET coverUrl = NULL WHERE isDownloaded = 0")
    }
}

private val MIGRATION_7_8 = object : Migration(7, 8) {
    override fun migrate(db: SupportSQLiteDatabase) {
        // Очищаем ошибочно привязанные обложки для треков с фиктивными именами (Unknown artist / Untitled)
        db.execSQL("UPDATE tracks SET coverUrl = NULL WHERE LOWER(artist) LIKE '%unknown%' OR LOWER(title) LIKE '%untitled%' OR LOWER(artist) = '' OR LOWER(title) = ''")
    }
}

private val MIGRATION_8_9 = object : Migration(8, 9) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS track_lyrics (
                trackId TEXT NOT NULL PRIMARY KEY,
                plainText TEXT,
                syncedLyrics TEXT,
                isInstrumental INTEGER NOT NULL DEFAULT 0,
                fetchedTimestamp INTEGER NOT NULL DEFAULT 0
            )
            """.trimIndent()
        )
    }
}

private val MIGRATION_9_10 = object : Migration(9, 10) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("CREATE INDEX IF NOT EXISTS index_tracks_isDownloaded ON tracks(isDownloaded)")
        db.execSQL("CREATE INDEX IF NOT EXISTS index_tracks_isLiked ON tracks(isLiked)")
        db.execSQL("CREATE INDEX IF NOT EXISTS index_tracks_lastPlayedTimestamp ON tracks(lastPlayedTimestamp)")
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS playlist_covers (
                playlistId TEXT NOT NULL PRIMARY KEY,
                localCoverPath TEXT NOT NULL,
                updatedAt INTEGER NOT NULL DEFAULT 0
            )
            """.trimIndent()
        )
    }
}

private val MIGRATION_10_11 = object : Migration(10, 11) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS pending_downloads (
                id TEXT NOT NULL PRIMARY KEY,
                trackId INTEGER NOT NULL,
                ownerId INTEGER NOT NULL,
                title TEXT NOT NULL,
                artist TEXT NOT NULL,
                duration INTEGER NOT NULL,
                streamUrl TEXT NOT NULL,
                coverUrl TEXT,
                albumTitle TEXT,
                isExplicit INTEGER NOT NULL DEFAULT 0,
                lyricsId INTEGER,
                accessKey TEXT,
                isLiked INTEGER NOT NULL DEFAULT 0,
                subfolder TEXT,
                createdAt INTEGER NOT NULL DEFAULT 0,
                retryCount INTEGER NOT NULL DEFAULT 0,
                lastError TEXT
            )
            """.trimIndent()
        )
    }
}

private val MIGRATION_11_12 = object : Migration(11, 12) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE tracks ADD COLUMN isCached INTEGER NOT NULL DEFAULT 0")
        db.execSQL("ALTER TABLE tracks ADD COLUMN cachedTimestamp INTEGER NOT NULL DEFAULT 0")
        db.execSQL("CREATE INDEX IF NOT EXISTS index_tracks_isCached ON tracks(isCached)")
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS cached_playlists (
                id TEXT NOT NULL PRIMARY KEY,
                playlistId INTEGER NOT NULL,
                ownerId INTEGER NOT NULL,
                title TEXT NOT NULL,
                description TEXT,
                coverUrl TEXT,
                localCoverPath TEXT,
                isAlbum INTEGER NOT NULL DEFAULT 0,
                trackCount INTEGER NOT NULL DEFAULT 0,
                updatedAt INTEGER NOT NULL DEFAULT 0
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS cached_playlist_tracks (
                playlistId TEXT NOT NULL,
                trackId TEXT NOT NULL,
                position INTEGER NOT NULL,
                PRIMARY KEY(playlistId, trackId)
            )
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS index_cpt_playlistId ON cached_playlist_tracks(playlistId)")
        db.execSQL("CREATE INDEX IF NOT EXISTS index_cpt_trackId ON cached_playlist_tracks(trackId)")
    }
}

@Database(
    entities = [
        TrackEntity::class,
        LyricsEntity::class,
        PlaylistCoverEntity::class,
        PendingDownloadEntity::class,
        CachedPlaylistEntity::class,
        CachedPlaylistTrackEntity::class
    ],
    version = 12,
    exportSchema = true
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun trackDao(): TrackDao
    abstract fun lyricsDao(): LyricsDao
    abstract fun playlistCoverDao(): PlaylistCoverDao
    abstract fun pendingDownloadDao(): PendingDownloadDao
    abstract fun offlineDao(): OfflineDao

    companion object {
        @Volatile
        private var INSTANCE: AppDatabase? = null

        fun getInstance(context: Context): AppDatabase {
            return INSTANCE ?: synchronized(this) {
                val instance = Room.databaseBuilder(
                    context.applicationContext,
                    AppDatabase::class.java,
                    "vk_tracks.db"
                )
                    .addMigrations(
                        MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5,
                        MIGRATION_5_6, MIGRATION_6_7, MIGRATION_7_8, MIGRATION_8_9,
                        MIGRATION_9_10, MIGRATION_10_11, MIGRATION_11_12
                    )
                    .build()
                INSTANCE = instance
                instance
            }
        }
    }
}
