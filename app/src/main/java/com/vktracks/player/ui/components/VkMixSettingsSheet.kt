package com.vktracks.player.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.vktracks.player.data.model.VkMixCategory
import com.vktracks.player.data.model.VkMixOption
import com.vktracks.player.data.model.VkMixSettings
import com.vktracks.player.data.model.VkMixSettingsSchema
import com.vktracks.player.ui.theme.AppleRed

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun VkMixSettingsSheet(
    currentSettings: VkMixSettings,
    schema: VkMixSettingsSchema?,
    isLoading: Boolean,
    errorMessage: String?,
    onLoadSettings: (forceRefresh: Boolean) -> Unit,
    onApply: (VkMixSettings) -> Unit,
    onDismiss: () -> Unit
) {
    var draftSettings by remember(currentSettings) { mutableStateOf(currentSettings) }

    LaunchedEffect(Unit) {
        if (schema == null && !isLoading) {
            onLoadSettings(false)
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surface,
        dragHandle = { BottomSheetDefaults.DragHandle() },
        modifier = Modifier.navigationBarsPadding()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp)
                .verticalScroll(rememberScrollState())
        ) {
            Text(
                text = schema?.title?.ifBlank { "Настройки VK mix" } ?: "Настройки VK mix",
                fontSize = 22.sp,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = schema?.subtitle?.takeIf { it.isNotBlank() }
                    ?: "Настройте поток под ваше текущее настроение и предпочтения",
                fontSize = 13.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            Spacer(modifier = Modifier.height(20.dp))

            when {
                isLoading && (schema == null || schema.categories.isEmpty()) -> {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 36.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        CircularProgressIndicator(color = AppleRed)
                    }
                }

                schema == null || schema.categories.isEmpty() -> {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text(
                            text = errorMessage ?: "Настройки потока недоступны",
                            fontSize = 14.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(modifier = Modifier.height(12.dp))
                        OutlinedButton(
                            onClick = { onLoadSettings(true) },
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Text("Повторить")
                        }
                    }
                }

                else -> {
                    schema.categories.forEachIndexed { index, category ->
                        MixCategorySection(
                            category = category,
                            selectedOptionId = draftSettings.selectedOptions[category.id],
                            onOptionClick = { option ->
                                draftSettings = draftSettings.toggleOption(category.id, option)
                            }
                        )
                        if (index != schema.categories.lastIndex) {
                            Spacer(modifier = Modifier.height(18.dp))
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(28.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                TextButton(
                    onClick = { draftSettings = draftSettings.cleared() },
                    enabled = draftSettings.selectedOptions.isNotEmpty()
                ) {
                    Text("Сбросить", color = MaterialTheme.colorScheme.onSurfaceVariant)
                }

                Button(
                    onClick = {
                        onApply(draftSettings)
                        onDismiss()
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = AppleRed),
                    shape = RoundedCornerShape(14.dp),
                    contentPadding = PaddingValues(horizontal = 24.dp, vertical = 12.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.PlayArrow,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Слушать", fontWeight = FontWeight.Bold, fontSize = 15.sp)
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun MixCategorySection(
    category: VkMixCategory,
    selectedOptionId: String?,
    onOptionClick: (VkMixOption) -> Unit
) {
    val sectionTitle = category.title.ifBlank {
        if (category.type == "hidden_button_horizontal_group") {
            "Дополнительно (отключите другие настройки)"
        } else {
            ""
        }
    }
    if (sectionTitle.isNotEmpty()) {
        Text(
            text = sectionTitle,
            fontSize = 14.sp,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.85f),
            modifier = Modifier.padding(bottom = 10.dp)
        )
    }

    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        category.options.forEach { option ->
            val isSelected = selectedOptionId == option.id
            val showRasterIcon = !option.iconUrl.isNullOrBlank() &&
                !option.iconUrl.endsWith(".json", ignoreCase = true)

            Surface(
                modifier = Modifier
                    .clip(RoundedCornerShape(12.dp))
                    .clickable { onOptionClick(option) },
                color = if (isSelected) AppleRed else MaterialTheme.colorScheme.surfaceVariant,
                shape = RoundedCornerShape(12.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp)
                ) {
                    if (showRasterIcon) {
                        AsyncImage(
                            model = option.iconUrl,
                            contentDescription = null,
                            contentScale = ContentScale.Fit,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                    }
                    Text(
                        text = option.title,
                        fontSize = 13.sp,
                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                        color = if (isSelected) Color.White else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}
