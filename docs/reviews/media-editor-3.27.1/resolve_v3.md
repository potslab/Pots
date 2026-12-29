# EGM resolve — раунд 3 → v4

- **Дата:** 2026-12-29
- **Документ:** `docs/designs/media-editor-ux-3.27.1.md` (v3 → v4)
- **Отчёты:** `round3/structural_codebase_details.md`, `round3/implementation_readiness.md`
- **Проверено по коду:** `media/MediaProject.kt` (305 строк; `MediaProjectStore`
  :260-303, `save(id, project: MediaProjectFile): Boolean`, `load(id):
  MediaProjectFile?`, `list(): List<MediaProjectMeta>`, `delete(id)`; `ACTIVE_ID`
  :303; типы `MediaProjectFile` :154, `MediaProjectMeta` :247);
  `MediaStudioViewModel.kt` (`params` :264, `saveProjectNow` :1148-1160
  `Uuid.random().toString()` :1150, `importProject` :1218, `exportProject` :1198,
  `exportActiveProject` :1204, `saveToGallery` :711-722, `exportToGallery` :1806,
  `exportCanvasToGallery` :1857); `MediaStudioScreenFull.kt:925,933`
  (`saveFileToDevice` в `scope.launch`); `MediaPromptSheet.kt:65,82`
  (`ModalBottomSheet`, `onPreviewKeyEvent`).

## Закрытие находок раунда 3

| ID | Severity | Что сделано в v4 | Статус |
|---|---|---|---|
| R3-S-M-1 | Major | Шапка: статус v4, история ревизий v1→v2→v3→v4 со ссылкой на `resolve_v3.md`. | Закрыто |
| R3-C-M-1 | Major | W7: сигнатуры `MediaProjectStore` исправлены на реальные: `save(id: String, project: MediaProjectFile): Boolean`, `load(id: String): MediaProjectFile?`, `list(): List<MediaProjectMeta>`, `delete(id: String): Boolean`; ссылка на `media/MediaProject.kt:260-303` (файл 305 строк, прежний диапазон `:250-420` убран); `uniqueCopyName` принимает `List<MediaProjectMeta>`; в преамбуле плана перечислены типы `MediaProjectFile`/`MediaProjectMeta`. | Закрыто |
| R3-C-M-2 / R3-I-N-4 | Major | `MediaFullScreenOverlay` получил параметр `scrimAlpha: Float = 0.55f`; лайтбокс вызывает с `dismissOnTap = true, scrimAlpha = 0.92f`; §6.9/критерий 15 учитывают новый scrim. | Закрыто |
| R3-C-N-1 | Minor | `mediaProjectId()` удалён: W7 `duplicateProject` использует `Uuid.random().toString()` (как `saveProjectNow` :1150 и `importProject` :1218). | Закрыто |
| R3-C-N-2 / R3-I-M-3 | Major (в части W6) | W6: `paramsOf()/currentParams` заменены на `viewModel.params.value.isNotEmpty()` (`params: StateFlow<Map<String,String>>`, `MediaStudioViewModel.kt:264`), остаточное «или» убрано. | Закрыто |
| R3-I-M-1 | Major | Target Scope W1 и W1-текст: добавлены `MediaPromptSheet.kt` (убрать Escape, флаг → `stack.contains(Prompt)`), `MediaParamSheet.kt`, `MediaAspectRatioSheet.kt`, `MediaVoiceSheet.kt`, `MediaVoiceCloneSheet.kt` (флаги → `stack.contains(X)`). Write-allowlist W1 полный. | Закрыто |
| R3-I-M-2 | Major | Преамбула `## Detailed Implementation Plan`: явно указано, что из `media/` меняется только `MediaModels.kt` (`modelDisplayName`, `MediaModel` не меняется), а `MediaErrors.kt`/`MediaProject.kt` читаются; пути в Target Scope — `ui/media` по умолчанию, `MediaModels.kt` — `media/MediaModels.kt`. | Закрыто |
| R3-I-M-3 (W7/W12) | Major | `MediaProject` → `MediaProjectFile`/`MediaProjectMeta`; `mediaProjectId()` → `Uuid.random().toString()`; `exportCurrentProject` → `exportActiveProject` (W12: `exportActiveProjectToDevice` внутри вызывает `exportActiveProject(): Pair<String, ByteArray>`). | Закрыто |
| R3-I-M-4 | Major | W12 переписан под реальную архитектуру: синхронные локальные store-операции (`saveProjectNow`/`duplicateProject`/`renameProject`/`deleteProject`/`importProject(bytes)`) индикатор не показывают; `isFileOpRunning`/`fileOpError` — только для suspend-операций с устройством (`viewModelScope.launch`: новые `exportProjectToDevice(id)`, `exportActiveProjectToDevice()`, существующие `saveToGallery` :711-722, `exportToGallery` :1806, `exportCanvasToGallery` :1857), `finally { _isFileOpRunning.value = false }`; вызовы `saveFileToDevice` в `MediaStudioScreenFull.kt:925,933` заменены на VM-функции; успех — событие для снекбара UI. | Закрыто |
| R3-I-N-1 | Minor | W0: объявлены все семь имён, включая `MediaRedoIcon` (`Icons.AutoMirrored.Filled.Redo`) и `MediaRecenterIcon` (`Icons.Filled.CenterFocusStrong`); `MediaIconsTest` проверяет их. | Закрыто |
| R3-I-N-2 | Minor | Target Scope W11: `(или в MediaStudioModels.kt)` удалено — создаётся `MediaCanvasGeometry.kt`; `MediaStudioModels.kt` указан в изменить (W5/W11 не конфликтуют). | Закрыто |
| R3-I-N-3 | Minor | Target Scope: W3 +`MediaTextEditViewModelTest`, W4 +`MediaGenerationStateViewModelTest`; W7-тест `uniqueCopyName` (commonTest) остаётся в описании пакета. | Закрыто |
| R3-I-N-4 | Minor | См. R3-C-M-2: `scrimAlpha` параметр `MediaFullScreenOverlay`. | Закрыто |
| R3-I-N-5 | Minor | W2: `AlertDialog` удаления проекта заменён ссылкой на W7 `ProjectDialog` (единственный владелец — `MediaStudioScreenFull`). | Закрыто |
| R3-I-N-6 / R3-S-N-1 | Minor | Критерий 14 и W13: Key Files включают `MediaOverlayStack.kt`, `MediaOverlayStackSaver.kt`, `MediaFullScreenOverlay.kt`, `MediaIcons.kt`, `MediaUndo.kt`, `MediaCanvasGeometry.kt`; `Last verified` обновляется. | Закрыто |
| R3-S-N-2 | Minor | См. R3-I-N-2. | Закрыто |
| R3-S-N-3 | Minor | §6.2: арифметика капсулы исправлена — в строке капсулы Потсик 72 + 3×44 + overflow 44 = 248dp ≤ 320dp; чип модели вынесен во второй ряд (ряд чипов, `heightIn(min = 44.dp)`, горизонтальный скролл). | Закрыто |
| R3-C-N-3 | Minor | §6.9/критерий 15: явно разведены база (21 литерал в 8 файлах) и цель (21 литерал в 9 файлах: −кноб `MediaLayersPanel.kt:525`, +scrim `MediaFullScreenOverlay.kt`). | Закрыто |

## Изменённые разделы v4

- Шапка (v4, история ревизий).
- §6.2 (ёмкость капсулы, второй ряд чипов).
- §6.9 (база/цель allowlist).
- §9: критерии 14, 15.
- `## Detailed Implementation Plan`: преамбула (пакеты `media/`), Target Scope (W1, W3, W4, W11), W0, W1 (MediaPromptSheet, scrimAlpha, PromptSheet-текст), W2 (ссылка на W7), W6 (`params.value`), W7 (типы store, `Uuid.random`), W12 (файловые операции), W13 (Key Files).

## Открытые вопросы

Без изменений: OQ-1…OQ-9 (§10).
