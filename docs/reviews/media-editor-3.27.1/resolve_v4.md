# EGM resolve — раунд 4 → v5

- **Дата:** 2026-12-29
- **Документ:** `docs/designs/media-editor-ux-3.27.1.md` (v4 → v5)
- **Отчёты:** `round4/zoom_out_comprehension.md`, `round4/design_critic_style.md`
- **Сверено по коду/спеке:** `MediaPromptSheet.kt:65-90` (ModalBottomSheet,
  `onPreviewKeyEvent` обрабатывает только Ctrl+Enter), `MediaDock.kt:81` (поле
  промпта), `MediaStudioViewModel.kt:1198` (`exportProject` nullable),
  `MediaStudioViewModel.kt:1148-1160, 1218` (`saveProjectNow`/`importProject`),
  `MediaStudioScreenFull.kt:925,933` (`saveFileToDevice` в `scope.launch`),
  `docs/design/media-expansion/pots-media-ux-spec.md` §8 (миниатюра промпта в
  карточке ошибки) и §12 (миниатюра первого элемента/кадра, zip «со связанными
  медиа», импорт неизвестной версии → «Формат не поддерживается»).

## Закрытие находок раунда 4

| ID | Severity | Что сделано в v5 | Статус |
|---|---|---|---|
| R4-Z-M-1 | Major | Target Scope W10 дополнен файлами шитов/диалогов: `MediaModelSheet.kt`, `MediaHistorySheet.kt`, `MediaProjectSheet.kt`, `MediaExportDialog.kt`, `MediaCanvasPromptDialog.kt`, `MediaPromptSheet.kt`, `MediaParamSheet.kt`, `MediaAspectRatioSheet.kt`, `MediaVoiceSheet.kt`, `MediaVoiceCloneSheet.kt`; зависимости W10 — W4, W6, W7, W9. Критерий 10 покрыт allowlist. | Закрыто |
| R4-Z-M-2 | Major | §6.8: источник `isTextFieldFocused` — один `MutableState` в `MediaStudioScreenFull`; `onFocusChanged` подключается в `MediaTextPanel`, поиске `MediaModelSheet`, поле промпта `MediaDock` (`:81`) и `MediaPromptSheet` (`:75`); колбэк `onTextFieldFocusChanged` объявляется в W1 (не создаёт зависимость W6→W10); W6-строка обновлена («колбэк объявлен в W1, подключение — W10»). W10 включает MediaModelSheet/MediaDock/MediaPromptSheet. | Закрыто |
| R4-Z-M-3 / R4-DC-M-2 | Major | §6.4 «Файловые операции» переписан: `isFileOpRunning`/индикатор — только у suspend-записей на устройство (`exportProjectToDevice`, `exportActiveProjectToDevice`, `saveToGallery`, `exportToGallery`, `exportCanvasToGallery`); синхронные store-операции (`saveProjectNow`/`duplicateProject`/`renameProject`/`deleteProject`/`importProject(bytes)`) флаг не выставляют; ошибки — `mediaErrorInfo(cause)`/`mediaStorageError()`; критерий 13 приведён к тому же. Противоречие §6.4 ↔ W12 ↔ критерий 13 снято. | Закрыто |
| R4-Z-M-4 / R4-DC-M-1 | Major | §7 инвариант 1: `MediaOverlayStack` — единственный источник модальных поверхностей (17 значений enum); явно перечислены исключения-подтверждения `limitDialog` (W6) и `projectDialog`/`ProjectDialog` (W7), а также `isTextFieldFocused` (W10) — в стек не входят, сброс гарантирован закрытием экрана. Критерий 1 и W1 (`MediaPromptSheet`) ссылаются на эти исключения; W1-таблица заменяет `canvasPromptOpen → CanvasPrompt`. | Закрыто |
| R4-Z-M-5 | Major | §1 «Границы изменений» приведены к преамбуле плана: разрешены `ui/media/`, `media/MediaModels.kt` (только `modelDisplayName`; `MediaModel`/`MediaErrorInfo` не меняются), `ui/chat/ChatScreen.kt` (передача `onExitStudio`), тесты, `docs/features/media-studio.md`; прочее не меняется. | Закрыто |
| R4-DC-M-3 | Major | §6.5: автосохранение (`saveActiveSnapshot`) пишет в `activeProjectId`: для открытого именованного проекта — перезапись его файла, иначе `ACTIVE_ID`; `saveProjectNow`/`importProject` переключают `activeProjectId` на новый id; `newProject` сохраняет текущее в `activeProjectId` перед очисткой. S2/W7/критерий 7 включают тест «правки после `openProject(id)` видны при повторном открытии». | Закрыто |
| R4-DC-M-4 | Major | §6.5/W7: строка проекта — миниатюра 48×48.dp (первый элемент: `decodeToImageBitmap` или плейсхолдер `Image`/`Movie`/`MusicNote`); zip «со связанными медиа» — `exportProjectBundle(id)`, `exportActiveProjectBundle()`, `importProjectBundle(bytes)` (JSON v3 + файлы элементов из app-storage); импорт неизвестной `schemaVersion` → карточка §8 «Формат не поддерживается» с текстом про версию. Критерий 7 и тесты W7 дополнены. | Закрыто |
| R4-DC-M-5 | Major | §6.4: `MediaGenerationErrorUi(jobId, modelId, info, promptPreview)` (`entry.prompt.take(120)`); `MediaCanvasErrorCard` показывает миниатюру промпта (2 строки, `Surface(surfaceVariant)`, `ellipsis`) — требование §8 спеки; критерий 13 обновлён. | Закрыто |
| R4-DC-N-1 | Minor | §6.8: `InkSwatch`/`WidthPreset` — `Role.RadioButton`, `ModeSegment` — `Role.Tab`, остальные кастомные кликабельные (`слои`, `OpacityRail`, чипы) — `Role.Button`; согласовано с W10/критерием 10. | Закрыто |
| R4-DC-N-2 / R4-Z-N-1 | Minor | §6.9/критерий 15/W13: убраны взаимоисключающие числа; база 21/8, цель — «те же категории − кноб + scrim `MediaFullScreenOverlay.kt`», точный список «файл:линия» фиксируется в W13 после правок. | Закрыто |
| R4-DC-N-3 | Minor | Критерий 16/W0/W13: в исключения добавлены `PlayArrow`/`OpenInNew` (плеер), `Icons.Filled.Edit`/`Delete` (строка проекта), `Image`/`Movie`/`MusicNote` (плейсхолдеры миниатюр). | Закрыто |
| R4-DC-N-4 | Minor | §6.5/W7/критерий 7: кнопка в шапке переименована в «Сохранить копию» (`saveProjectNow()`, новая запись становится активной); «Дублировать» в строке = `duplicateProject(id)` (активный не меняется). Две разные семантики разведены подписями и тестами. | Закрыто |
| R4-DC-N-5 | Minor | Остаточные «или» в §6.3/§6.4/W1/W8/W12 вычищены (выбраны: `MediaFullScreenOverlay`/`MediaProjectSheet`, VM-владелец, `AlertDialog`, `prefetch`-таймер). | Закрыто |
| R4-DC-N-6 | Minor | §7 инвариант 2: у полноэкранных оверлеев Back обрабатывает внутренний `PlatformBackHandler` в `MediaFullScreenOverlay` (потребляет событие), корневой — fallback и при потреблении не вызывается; двойного закрытия нет. | Закрыто |
| R4-Z-N-2 | Minor | W6: состояние `limitDialogSeenPrompt: String?`; `LaunchedEffect(mode, audioFlow, currentModel?.id, prompt)` показывает диалог только при `limitDialogSeenPrompt != prompt`; ключи/сброс согласованы. | Закрыто |
| R4-Z-N-3 | Minor | W1/§6.1: отмечено, что в коде `MediaPromptSheet.kt:82-90` обрабатывается только `Ctrl+Enter`, Escape-ветки нет — проверить и не добавлять; `onTextFieldFocusChanged` прокидывается. | Закрыто |
| R4-Z-N-4 | Minor | Единый регистр `stateDescription`: «Идёт генерация: <модель>» (§6.4, §6.8, критерий 4). | Закрыто |
| R4-Z-N-5 | Minor | Список триггеров возврата фокуса (§6.8, критерий 10): кнопки топбара (5), «Журнал» дока, чипы дока (модели/параметры/аспект/голос), «Другая модель» карточки ошибки. | Закрыто |
| R4-Z-N-6 | Minor | §10: «17 поверхностей» вместо 16; W12: `exportProject(id): Pair<String, ByteArray>?` (nullable, `MediaStudioViewModel.kt:1198`); W2 Target Scope без `MediaProjectSheet.kt`. | Закрыто |

## Изменённые разделы v5

- Шапка (v5, история ревизий).
- §1 (границы изменений).
- §6.2 (ёмкость капсулы), §6.3 (подтверждение без «или»), §6.4 (карточка ошибки с
  миниатюрой промпта; файловые операции — suspend-only индикатор), §6.5 (автосохранение
  в `activeProjectId`, «Сохранить копию», миниатюра, zip «с медиа», версия импорта),
  §6.8 (роли, триггеры фокуса, источники `isTextFieldFocused`, регистр строки статуса),
  §6.9 (allowlist база/цель).
- §7: инварианты 1 (исключения-подтверждения) и 2 (Back в `MediaFullScreenOverlay`).
- §9: критерии 1, 7, 10, 13, 14, 15, 16.
- §10: «17 поверхностей».
- `## Detailed Implementation Plan`: Target Scope (W2, W10), W1 (PromptSheet,
  `canvasPromptOpen`), W6 (`limitDialogSeenPrompt`, колбэк фокуса), W7 (автосохранение,
  bundle, «Сохранить копию», миниатюра, тесты), W12 (`exportProject` nullable), W13
  (итоговый allowlist, ревью diff).

## Открытые вопросы

Без изменений: OQ-1…OQ-9 (§10). Решение о расхождении с §12 «2 чистых раунда при
cap 5» — см. `consolidated_review_report.md`, раздел «Сходимость и ограничения».
