package com.vktracks.player

import com.vktracks.player.data.local.CachedPlaylistEntity
import com.vktracks.player.data.local.toEntityPreserveDefaults
import com.vktracks.player.data.local.toPlaylist
import com.vktracks.player.data.local.toTrack
import com.vktracks.player.data.model.Track
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OfflineCacheMapperTest {

    @Test
    fun cachedPlaylistPrefersLocalCoverWhenOffline() {
        val entity = CachedPlaylistEntity(
            id = "100_50",
            playlistId = 50L,
            ownerId = 100L,
            title = "Дорожный микс",
            description = "Для трассы",
            coverUrl = "https://cdn.vk.com/cover.jpg",
            localCoverPath = "file:///data/user/0/com.vktracks.player/files/covers/offline_pl_100_50.jpg",
            isAlbum = false,
            trackCount = 24
        )
        val playlist = entity.toPlaylist()
        assertEquals("100_50", playlist.fullId)
        assertEquals("Дорожный микс", playlist.title)
        assertEquals(24, playlist.count)
        assertEquals("file:///data/user/0/com.vktracks.player/files/covers/offline_pl_100_50.jpg", playlist.coverUrl)

        val fallback = entity.copy(localCoverPath = null).toPlaylist()
        assertEquals("https://cdn.vk.com/cover.jpg", fallback.coverUrl)
    }

    @Test
    fun trackEntityRoundTripPreservesCachedFlag() {
        val original = Track(
            id = 42L,
            ownerId = 7L,
            title = "Offline Song",
            artist = "Artist",
            duration = 200,
            streamUrl = "",
            isCached = true
        )
        val entity = original.toEntityPreserveDefaults().copy(isCached = true)
        val restored = entity.toTrack()

        assertTrue(restored.isCached)
        assertFalse(restored.isRestricted)
        assertEquals("7_42", restored.fullId)
    }
}
