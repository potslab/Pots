package com.pusios.pots.ui.media

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.ModalBottomSheetProperties
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.pusios.pots.media.AudioFlow
import com.pusios.pots.media.AudioSheetGroup
import com.pusios.pots.media.MediaKind
import com.pusios.pots.media.MediaModel
import com.pusios.pots.media.audioFlowGroups
import com.pusios.pots.media.audioPriceLabel
import com.pusios.pots.media.isLocalTts
import com.pusios.pots.media.localTtsDisplayName
import com.pusios.pots.media.modelDisplayName
import com.pusios.pots.ui.handCursor

/**
 * Search of the model sheet (plan W6): case-insensitive `contains` over the id,
 * its human label, `note` and `task`. A blank query keeps the whole list.
 */
internal fun filterModels(models: List<MediaModel>, query: String): List<MediaModel> {
    val needle = query.trim()
    if (needle.isEmpty()) return models
    return models.filter { model ->
        model.id.contains(needle, ignoreCase = true) ||
            modelDisplayName(model.id).contains(needle, ignoreCase = true) ||
            model.note?.contains(needle, ignoreCase = true) == true ||
            model.task?.contains(needle, ignoreCase = true) == true
    }
}

/** The human label of a catalog model row: local engines keep their friendly name. */
internal fun modelRowTitle(model: MediaModel): String = if (model.isLocalTts) localTtsDisplayName(model.id) else modelDisplayName(model.id)

/**
 * Bottom sheet listing image, video and audio models with price badges and a
 * search field (plan W6, spec §14). The selected row uses the theme's
 * `primaryContainer` and carries `selected` semantics.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun MediaModelSheet(
    models: List<MediaModel>,
    kind: MediaKind,
    audioFlow: AudioFlow,
    hasSunoHistory: Boolean,
    selectedAudioOpts: Map<String, String>,
    selectedImageModelId: String,
    selectedVideoModelId: String,
    selectedTtsModelId: String,
    selectedMusicModelId: String,
    onSelectImage: (String) -> Unit,
    onSelectVideo: (String) -> Unit,
    onSelectAudio: (String) -> Unit,
    onDismiss: () -> Unit,
    onTextFieldFocusChanged: (Boolean) -> Unit = {},
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        properties = ModalBottomSheetProperties(shouldDismissOnBackPress = true, shouldDismissOnClickOutside = true),
    ) {
        MediaModelSheetContent(
            models = models,
            kind = kind,
            audioFlow = audioFlow,
            hasSunoHistory = hasSunoHistory,
            selectedAudioOpts = selectedAudioOpts,
            selectedImageModelId = selectedImageModelId,
            selectedVideoModelId = selectedVideoModelId,
            selectedTtsModelId = selectedTtsModelId,
            selectedMusicModelId = selectedMusicModelId,
            onSelectImage = onSelectImage,
            onSelectVideo = onSelectVideo,
            onSelectAudio = onSelectAudio,
            onDismiss = onDismiss,
            onTextFieldFocusChanged = onTextFieldFocusChanged,
            initialFocusRequester = null,
            modifier = Modifier.fillMaxHeight(0.85f).navigationBarsPadding().overlayEscape(onDismiss),
        )
    }
}

/** The sheet's content, separable from the sheet for layout tests (plan W9). */
@Composable
internal fun MediaModelSheetContent(
    models: List<MediaModel>,
    kind: MediaKind,
    audioFlow: AudioFlow,
    hasSunoHistory: Boolean,
    selectedAudioOpts: Map<String, String>,
    selectedImageModelId: String,
    selectedVideoModelId: String,
    selectedTtsModelId: String,
    selectedMusicModelId: String,
    onSelectImage: (String) -> Unit,
    onSelectVideo: (String) -> Unit,
    onSelectAudio: (String) -> Unit,
    onDismiss: () -> Unit,
    onTextFieldFocusChanged: (Boolean) -> Unit = {},
    initialFocusRequester: FocusRequester? = null,
    modifier: Modifier = Modifier,
) {
    var query by rememberSaveable { mutableStateOf("") }
    val searchFocus = initialFocusRequester ?: remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { searchFocus.requestFocus() } }

    val isAudioKind = kind == MediaKind.Audio || kind == MediaKind.Music
    val listState = rememberLazyListState()

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .semantics { paneTitle = "Модели" },
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                "Модели",
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.weight(1f).semantics { heading() },
            )
            IconButton(onClick = onDismiss, modifier = Modifier.size(44.dp).handCursor()) {
                Icon(Icons.Filled.Close, contentDescription = "Закрыть")
            }
        }
        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 44.dp)
                .focusRequester(searchFocus)
                .onFocusChanged { onTextFieldFocusChanged(it.isFocused) }
                .semantics { contentDescription = "Поиск моделей" },
            placeholder = { Text("Поиск по названию и описанию") },
            leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
            trailingIcon = if (query.isNotEmpty()) {
                {
                    IconButton(onClick = { query = "" }, modifier = Modifier.size(44.dp).handCursor()) {
                        Icon(Icons.Filled.Clear, contentDescription = "Очистить поиск")
                    }
                }
            } else {
                null
            },
            singleLine = true,
            shape = RoundedCornerShape(14.dp),
        )
        Spacer(Modifier.size(8.dp))
        LazyColumn(
            state = listState,
            modifier = Modifier.weight(1f, fill = false).fillMaxWidth(),
            contentPadding = PaddingValues(bottom = 24.dp),
        ) {
            if (isAudioKind) {
                val groups = audioFlowGroups(models, audioFlow, hasSunoHistory).map { (group, list) ->
                    group to filterModels(list, query)
                }.filter { (_, list) -> list.isNotEmpty() }
                groups.forEach { (group, groupModels) ->
                    val selectedId = when (group) {
                        AudioSheetGroup.Voice -> selectedTtsModelId
                        else -> selectedMusicModelId
                    }
                    item(key = "header-${group.name}") { ModelSheetHeader(group.title) }
                    items(groupModels, key = { "${group.name}-${it.id}" }) { model ->
                        val selected = model.id == selectedId
                        ModelSheetRow(
                            model = model,
                            selected = selected,
                            priceLabel = audioPriceLabel(model, if (selected) selectedAudioOpts else emptyMap()),
                            onClick = { onSelectAudio(model.id) },
                        )
                    }
                }
                if (groups.isEmpty()) {
                    item(key = "empty") {
                        Text(
                            text = if (query.isBlank()) "Каталог пуст — обнови его в настройках сервисов или проверь сеть" else "Модели не найдены",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(vertical = 24.dp),
                        )
                    }
                }
            } else {
                val base = models.filter { it.kind == kind }
                val filtered = filterModels(base, query)
                val selectedId = if (kind == MediaKind.Video) selectedVideoModelId else selectedImageModelId
                val current = base.firstOrNull { it.id == selectedId }
                if (query.isBlank() && current != null) {
                    item(key = "header-current") { ModelSheetHeader("Текущая модель") }
                    item(key = "current-${current.id}") {
                        ModelSheetRow(
                            model = current,
                            selected = true,
                            onClick = { if (kind == MediaKind.Video) onSelectVideo(current.id) else onSelectImage(current.id) },
                        )
                    }
                    item(key = "header-all") { ModelSheetHeader("Все модели") }
                }
                items(filtered, key = { "row-${it.id}" }) { model ->
                    ModelSheetRow(
                        model = model,
                        selected = model.id == selectedId,
                        onClick = { if (kind == MediaKind.Video) onSelectVideo(model.id) else onSelectImage(model.id) },
                    )
                }
                if (filtered.isEmpty()) {
                    item(key = "empty") {
                        Text(
                            text = if (query.isBlank()) "Каталог пуст — обнови его в настройках сервисов или проверь сеть" else "Модели не найдены",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(vertical = 24.dp),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ModelSheetHeader(title: String) {
    Text(
        title,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.onSurface,
        modifier = Modifier.padding(top = 12.dp, bottom = 6.dp).semantics { heading() },
    )
}

@Composable
private fun ModelSheetRow(
    model: MediaModel,
    selected: Boolean,
    onClick: () -> Unit,
    priceLabel: String? = null,
) {
    val title = modelRowTitle(model)
    val subtitle = model.note?.takeIf { it.isNotBlank() } ?: model.task?.takeIf { it.isNotBlank() } ?: model.unit?.takeIf { it.isNotBlank() }
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = 6.dp)
            .handCursor()
            .clickable(role = Role.Button, onClick = onClick)
            .semantics {
                this.selected = selected
                role = Role.Button
                contentDescription = title
                stateDescription = if (selected) "выбрана" else "не выбрана"
            },
        shape = RoundedCornerShape(12.dp),
        color = if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
    ) {
        Row(Modifier.padding(horizontal = 12.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(
                    title,
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (selected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                subtitle?.let { line ->
                    Text(
                        line,
                        style = MaterialTheme.typography.labelSmall,
                        color = if (selected) MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.8f) else MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Spacer(Modifier.width(8.dp))
            PriceBadge(model, emphasized = selected, labelOverride = priceLabel)
            if (selected) {
                Spacer(Modifier.width(8.dp))
                Icon(
                    Icons.Filled.Check,
                    contentDescription = "Выбрана",
                    tint = MaterialTheme.colorScheme.onPrimaryContainer,
                    modifier = Modifier.size(18.dp),
                )
            }
        }
    }
}

@Composable
private fun PriceBadge(model: MediaModel, emphasized: Boolean, labelOverride: String? = null) {
    val label = labelOverride ?: when {
        model.priceUnavailable -> "цена недоступна"
        model.fromRub != null -> "от ${model.fromRub} ₽" + (model.unit?.let { " · $it" } ?: "")
        else -> model.unit ?: ""
    }
    if (label.isEmpty()) return
    Surface(
        shape = RoundedCornerShape(8.dp),
        color = if (emphasized) {
            MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.12f)
        } else {
            MaterialTheme.colorScheme.secondaryContainer
        },
    ) {
        Text(
            label,
            style = MaterialTheme.typography.labelSmall,
            color = if (emphasized) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSecondaryContainer,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
        )
    }
}
