package com.vktracks.player.data.model

import androidx.compose.runtime.Immutable

enum class TrackRestriction(val code: Int, val description: String) {
    NONE(0, ""),
    ARTIST_DECISION(1, "Изъято правообладателем"),
    GEO(2, "Недоступно в регионе"),
    SUBSCRIPTION(3, "Требуется подписка"),
    REPLACEMENT(4, "Заменено"),
    SOON(5, "Скоро появится"),
    LABEL_DECISION(10, "Изъято лейблом"),
    UNKNOWN(-1, "Недоступно");

    companion object {
        fun from(code: Int): TrackRestriction = entries.firstOrNull { it.code == code } ?: if (code > 0) UNKNOWN else NONE
    }
}

@Immutable
data class Track(
    val id: Long,
    val ownerId: Long,
    val title: String,
    val artist: String,
    val duration: Int, // seconds
    val streamUrl: String,
    val coverUrl: String? = null,
    val albumTitle: String? = null,
    val isExplicit: Boolean = false,
    val lyricsId: Long? = null,
    val accessKey: String? = null,
    val isLiked: Boolean = false,
    val localFilePath: String? = null,
    val restriction: TrackRestriction = TrackRestriction.NONE,
    val restrictionText: String? = null,
    val isCached: Boolean = false
) {
    val fullId: String get() = "${ownerId}_${id}"
    val isLocal: Boolean get() = !localFilePath.isNullOrEmpty()
    val isRestricted: Boolean get() = restriction != TrackRestriction.NONE || (streamUrl.isEmpty() && !isLocal && !isCached && duration > 0)
    val displayRestriction: String get() = restrictionText?.takeIf { it.isNotBlank() } ?: restriction.description.takeIf { it.isNotEmpty() } ?: "Недоступно"
}

@Immutable
data class Playlist(
    val id: Long,
    val ownerId: Long,
    val title: String,
    val description: String? = null,
    val coverUrl: String? = null,
    val count: Int = 0,
    val accessKey: String? = null,
    val isAlbum: Boolean = false,
    val year: Int? = null,
    val mainArtist: String? = null
) {
    val fullId: String get() = "${ownerId}_${id}"
}

fun Int.toTrackCountString(): String {
    val rem100 = this % 100
    val rem10 = this % 10
    val word = when {
        rem100 in 11..19 -> "треков"
        rem10 == 1 -> "трек"
        rem10 in 2..4 -> "трека"
        else -> "треков"
    }
    return "$this $word"
}

@Immutable
data class LyricLine(
    val beginMs: Long,
    val endMs: Long,
    val text: String
)

@Immutable
data class Lyrics(
    val plainText: List<String> = emptyList(),
    val lines: List<LyricLine> = emptyList(),
    val isInstrumental: Boolean = false
) {
    val isSynchronized: Boolean get() = lines.isNotEmpty()
}

@Immutable
data class AppUpdateInfo(
    val versionCode: Int,
    val versionName: String,
    val downloadUrl: String,
    val mirrorUrl: String? = null,
    val changelog: String,
    val sha256: String? = null
)

@Immutable
data class Artist(
    val id: String,
    val name: String,
    val photoUrl: String? = null
)

@Immutable
data class ArtistDetail(
    val artist: Artist,
    val popularTracks: List<Track> = emptyList(),
    val albums: List<Playlist> = emptyList(),
    val bio: String? = null
)

@Immutable
data class SearchResult(
    val tracks: List<Track> = emptyList(),
    val playlists: List<Playlist> = emptyList(),
    val artists: List<Artist> = emptyList()
)

@Immutable
data class StreamMix(
    val id: String,
    val title: String,
    val subtitle: String? = null,
    val imageUrl: String? = null,
    val images: List<String> = emptyList(),
    val actionUrl: String? = null,
    val mixType: String = "general" // "artist", "genre", "personal", "algorithm"
)

@Immutable
data class CatalogButtonItem(
    val id: String,
    val title: String,
    val url: String? = null,
    val iconUrl: String? = null,
    val colorHex: String? = null
)

@Immutable
data class CatalogBlock(
    val id: String,
    val title: String,
    val subtitle: String? = null,
    val layoutName: String = "slider",
    val dataType: String = "",
    val mixes: List<StreamMix> = emptyList(),
    val buttons: List<CatalogButtonItem> = emptyList(),
    val playlists: List<Playlist> = emptyList(),
    val tracks: List<Track> = emptyList(),
    val nextFrom: String? = null
)

enum class RadioStation(
    val id: String,
    val title: String,
    val subtitle: String,
    val streamUrl: String,
    val logoUrl: String
) {
    STUDIO_21(
        id = "radio_studio_21",
        title = "Studio 21",
        subtitle = "Hip-Hop & R&B • Прямой эфир",
        streamUrl = "https://icecast-studio21.cdnvideo.ru/S21cl_1r",
        logoUrl = "https://studio21.ru/_nuxt/img/disk.2bba1d4.png"
    ),
    RADIO_RECORD(
        id = "radio_record",
        title = "Radio Record",
        subtitle = "Dance Radio • Прямой эфир",
        streamUrl = "https://radiorecord.hostingradio.ru/rr_main96.aacp",
        logoUrl = "https://www.radiorecord.ru/upload/stations_images/record_image600_colored_fill.png"
    );

    fun toTrack(): Track = Track(
        id = id.hashCode().toLong(),
        ownerId = 0,
        title = title,
        artist = subtitle,
        duration = 0,
        streamUrl = streamUrl,
        coverUrl = logoUrl,
        albumTitle = "Онлайн-радио"
    )
}

@Immutable
data class VkMixOption(
    val id: String,
    val title: String,
    val iconUrl: String? = null,
    val selected: Boolean = false
)

@Immutable
data class VkMixCategory(
    val id: String,
    val title: String,
    val type: String = "button_horizontal_group",
    val options: List<VkMixOption> = emptyList()
)

@Immutable
data class VkMixSettingsSchema(
    val title: String = "VK mix",
    val subtitle: String = "",
    val categories: List<VkMixCategory> = emptyList()
)

@Immutable
data class VkMixSettings(
    val mixId: String = DEFAULT_MIX_ID,
    val entityId: String? = null,
    val selectedOptions: Map<String, String> = emptyMap(), // categoryId -> optionId
    val selectedLabels: Map<String, String> = emptyMap()   // categoryId -> optionTitle
) {
    val activeFilterLabels: List<String>
        get() = selectedLabels.entries
            .filter { (catId, label) -> !selectedOptions[catId].isNullOrBlank() && label.isNotBlank() }
            .map { it.value }

    fun toggleOption(categoryId: String, option: VkMixOption): VkMixSettings {
        val currentOption = selectedOptions[categoryId]
        return if (currentOption == option.id) {
            copy(
                selectedOptions = selectedOptions - categoryId,
                selectedLabels = selectedLabels - categoryId
            )
        } else {
            copy(
                selectedOptions = selectedOptions + (categoryId to option.id),
                selectedLabels = selectedLabels + (categoryId to option.title)
            )
        }
    }

    fun cleared(): VkMixSettings = copy(
        selectedOptions = emptyMap(),
        selectedLabels = emptyMap()
    )

    companion object {
        const val DEFAULT_MIX_ID = "common"

        fun fromSchemaDefaults(mixId: String, schema: VkMixSettingsSchema): VkMixSettings {
            val opts = LinkedHashMap<String, String>()
            val labels = LinkedHashMap<String, String>()
            for (category in schema.categories) {
                val preselected = category.options.firstOrNull { it.selected } ?: continue
                opts[category.id] = preselected.id
                labels[category.id] = preselected.title
            }
            return VkMixSettings(
                mixId = mixId.ifBlank { DEFAULT_MIX_ID },
                selectedOptions = opts,
                selectedLabels = labels
            )
        }

        /** Формирует параметр `options` для `audio.getStreamMixAudios`: `{"catId":["optId"]}`. */
        fun encodeOptionsJson(options: Map<String, String>): String? {
            val validEntries = options.entries.filter { it.key.isNotBlank() && it.value.isNotBlank() }
            if (validEntries.isEmpty()) return null
            return validEntries.joinToString(prefix = "{", postfix = "}", separator = ",") { (k, v) ->
                "\"${escapeJsonString(k)}\":[\"${escapeJsonString(v)}\"]"
            }
        }

        /** Проверяет, пора ли подгружать следующую порцию треков VK Mix. */
        fun shouldPrefetchNextBatch(queueSize: Int, currentIndex: Int, threshold: Int = 3): Boolean {
            if (queueSize <= 0 || currentIndex < 0 || currentIndex >= queueSize) return false
            return (queueSize - 1 - currentIndex) <= threshold
        }

        private fun escapeJsonString(value: String): String {
            val sb = StringBuilder(value.length)
            for (ch in value) {
                when (ch) {
                    '\\' -> sb.append("\\\\")
                    '"' -> sb.append("\\\"")
                    '\n' -> sb.append("\\n")
                    '\r' -> sb.append("\\r")
                    '\t' -> sb.append("\\t")
                    else -> sb.append(ch)
                }
            }
            return sb.toString()
        }
    }
}

@Immutable
data class AudiosPage(
    val tracks: List<Track> = emptyList(),
    val totalCount: Int = 0,
    val rawCount: Int = 0
)

data class AudioPaginationResult(
    val tracks: List<Track>,
    val newlyAdded: List<Track>,
    val nextOffset: Int,
    val hasMore: Boolean
)

object AudioPaginationHelper {
    fun mergePage(
        existing: List<Track>,
        currentOffset: Int,
        page: AudiosPage,
        pageSize: Int = 100
    ): AudioPaginationResult {
        if (page.rawCount <= 0) {
            return AudioPaginationResult(
                tracks = existing,
                newlyAdded = emptyList(),
                nextOffset = currentOffset,
                hasMore = false
            )
        }
        val nextOffset = currentOffset + page.rawCount
        val existingIds = existing.map { it.fullId }.toHashSet()
        val distinctNew = page.tracks.filter { existingIds.add(it.fullId) }
        val merged = when {
            existing.isEmpty() -> distinctNew
            distinctNew.isEmpty() -> existing
            else -> existing + distinctNew
        }
        val hasMore = when {
            page.totalCount > 0 && nextOffset >= page.totalCount -> false
            currentOffset > 0 && page.rawCount < pageSize -> false
            else -> true
        }
        return AudioPaginationResult(
            tracks = merged,
            newlyAdded = distinctNew,
            nextOffset = nextOffset,
            hasMore = hasMore
        )
    }
}
