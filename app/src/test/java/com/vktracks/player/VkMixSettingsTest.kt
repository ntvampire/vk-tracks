package com.vktracks.player

import com.vktracks.player.data.model.VkMixCategory
import com.vktracks.player.data.model.VkMixOption
import com.vktracks.player.data.model.VkMixSettings
import com.vktracks.player.data.model.VkMixSettingsSchema
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VkMixSettingsTest {

    @Test
    fun encodeOptionsJsonSerializesServerFormatWithArrayValues() {
        assertNull(VkMixSettings.encodeOptionsJson(emptyMap()))
        assertNull(VkMixSettings.encodeOptionsJson(mapOf("" to "hiphop", "mood" to "")))

        val encoded = VkMixSettings.encodeOptionsJson(
            linkedMapOf(
                "genre" to "hip_hop",
                "mood" to "energetic"
            )
        )
        assertEquals("{\"genre\":[\"hip_hop\"],\"mood\":[\"energetic\"]}", encoded)
    }

    @Test
    fun toggleAndFromSchemaDefaultsManageSelectionsCorrectly() {
        val hipHop = VkMixOption(id = "hip_hop", title = "Хип-хоп", selected = false)
        val rock = VkMixOption(id = "rock", title = "Рок", selected = true)
        val schema = VkMixSettingsSchema(
            title = "VK mix",
            categories = listOf(
                VkMixCategory(id = "genre", title = "Жанр", options = listOf(hipHop, rock))
            )
        )

        val defaults = VkMixSettings.fromSchemaDefaults("common", schema)
        assertEquals(mapOf("genre" to "rock"), defaults.selectedOptions)
        assertEquals(listOf("Рок"), defaults.activeFilterLabels)

        val switched = defaults.toggleOption("genre", hipHop)
        assertEquals(mapOf("genre" to "hip_hop"), switched.selectedOptions)
        assertEquals(listOf("Хип-хоп"), switched.activeFilterLabels)

        val unselected = switched.toggleOption("genre", hipHop)
        assertTrue(unselected.selectedOptions.isEmpty())
        assertTrue(unselected.activeFilterLabels.isEmpty())
    }

    @Test
    fun shouldPrefetchNextBatchRespectsRemainingQueueThreshold() {
        assertFalse(VkMixSettings.shouldPrefetchNextBatch(queueSize = 0, currentIndex = 0))
        assertFalse(VkMixSettings.shouldPrefetchNextBatch(queueSize = 10, currentIndex = 2, threshold = 3))
        assertTrue(VkMixSettings.shouldPrefetchNextBatch(queueSize = 10, currentIndex = 6, threshold = 3))
        assertTrue(VkMixSettings.shouldPrefetchNextBatch(queueSize = 2, currentIndex = 0, threshold = 3))
        assertTrue(VkMixSettings.shouldPrefetchNextBatch(queueSize = 2, currentIndex = 1, threshold = 3))
    }
}
