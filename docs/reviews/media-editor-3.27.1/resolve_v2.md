# EGM resolve — раунд 2 → v3

- **Дата:** 2026-12-29
- **Документ:** `docs/designs/media-editor-ux-3.27.1.md` (v2 → v3)
- **Отчёты:** `round2/structural_codebase_details.md`, `round2/implementation_readiness.md`
- **Проверено по коду:** `MediaModels.kt:95-130` (нет `name`/`provider`),
  `media/MediaErrors.kt:41` `fun mediaErrorInfo(cause: Throwable): MediaErrorInfo`,
  `:82` `fun mediaStorageError(): MediaErrorInfo`,
  `material3-desktop-1.10.0-alpha05.jar` (`javap -v`): 2-арг конструктор
  `ModalBottomSheetProperties(boolean, boolean)` не deprecated, 1-арг — deprecated,
  `MediaStudioProjectWiringTest.kt:60-90` (фикстура VM), `MediaProject.kt:250-420`
  (`MediaProjectStore`), `MediaDrawMode.kt:58-64`, `MediaTextPanel.kt:62`.

## Закрытие находок раунда 2

| ID | Severity | Что сделано в v3 | Статус |
|---|---|---|---|
| R2-I-B-1 | Blocker | `MediaModel.name`/`provider` удалены из документа. Введена чистая функция `modelDisplayName(id: String): String` (§6.2, W6): `id.split('-', '_')` → слова с заглавной + словарь аббревиатур (`gpt→GPT, tts→TTS, stt→STT, hd→HD, api→API, ai→AI`), пустой id → `""`; `MediaModel` не меняется. Чип модели (§6.2, W4) — `modelDisplayName(currentModel?.id)`. `filterModels` (W6) — по `id`, `modelDisplayName(id)`, `note`, `task`; вторая строка строки модели — `model.note ?: model.task ?: model.unit`; секции image/video — без секций, порядок каталога; аудио — по `audioFlowModels` («Голос»/«Музыка»/«Эффекты»). Критерии 4 и 6 переписаны под это. | Закрыто |
| R2-I-M-1 | Major | W0 переписан: `MediaIcons.kt` (commonMain) — `ImageVector`-объекты `MediaUndoIcon`/`MediaProjectsIcon`/`MediaProjectSaveIcon`/`MediaErrorIcon`/`MediaWarningIcon`, собранные через `ImageVector.Builder` из path-данных SVG набора §9 (паттерн `EraserIcon` `MediaDrawMode.kt:385-422`); в репо коммитится готовый Kotlin-файл, рантайм-зависимости от вики нет, ветка «если вики недоступна» удалена. Исключения — `Icons.AutoMirrored.Filled.Redo`, `Icons.Filled.CenterFocusStrong`; зависимость `material-icons-extended` подтверждена (`composeApp/build.gradle.kts:109`, классы есть в jar 1.7.3). Тест `MediaIconsTest`. W13 и критерий 16 обновлены. | Закрыто |
| R2-I-M-2 | Major | Владелец состояния — VM (§6.4, W4, W12): `data class ActiveGeneration(jobId: String, modelId: String, startedAtMs: Long)` + `val currentActiveGeneration: StateFlow<ActiveGeneration?>`; `data class MediaGenerationErrorUi(jobId: String, modelId: String, info: MediaErrorInfo)` + `val lastGenerationError: StateFlow<MediaGenerationErrorUi?>` + `dismissGenerationError(jobId)`; `val isFileOpRunning: StateFlow<Boolean>`, `val fileOpError: StateFlow<MediaErrorInfo?>`, `clearFileOpError()`. Правила сброса описаны (§6.4); «или локальный remember / или из history» удалены. Сигнатуры `MediaGenerationStatusRow(generation, elapsedLabel, onOpenHistory)` и `MediaCanvasErrorCard(error: MediaGenerationErrorUi, …)` зафиксированы. | Закрыто |
| R2-I-M-3 | Major | Одна сигнатура текстовой транзакции — `beginTextEdit(id)` / `finishTextEdit(keep: Boolean)` (§6.1, §6.3, W2, W3); `endTextEdit()`/`endTextEdit(commit)`/`closeTextEdit(keep)`/`commitUndoGroup()` удалены. Объявлены `UndoEntry(elements, selectedId, token)` и `DeletedInfo(layerId, title, token)` + `lastDeleted: StateFlow<DeletedInfo?>`. Правило `txnDepth`/`closeOpenTransaction()` (§6.3): `begin*`/`end*` парные; `select`, `applyAction`, `finishTextEdit`, `undo`/`redo` закрывают открытую транзакцию; отменённый системой жест закрывается `endTransform()`/`endErase()`. `deleteToken = "delete:$id:$nonce"`. | Закрыто |
| R2-I-M-4 | Major | `MediaOverlayStack.kt` — без Compose; saver вынесен в отдельный `MediaOverlayStackSaver.kt` (Compose runtime, `listSaver`, формат `"${overlay.name}|${arg.orEmpty()}"`, неизвестные имена пропускаются, глубина обрезается до 2), `rememberSaveable(saver = MediaOverlayStackSaver)`; тест `MediaOverlayStackSaverTest`. | Закрыто |
| R2-I-M-5 | Major | Описан тестовый харнесс (§ «Тестовый харнесс VM»): чистые части — `commonTest`; VM-тесты — `desktopTest` с фикстурой `MediaStudioVmFixture` (вынесена из `MediaStudioProjectWiringTest.kt:60-90`: `StandardTestDispatcher`, `Dispatchers.setMain`, временный `user.home`, `AppSettings(MapSettings())`, `OfflineMediaProvider`, `MediaGenerationRepository(…, scope)`, `MediaHistoryStore(…, persistDispatcher = testDispatcher) { "" }`, `MediaStudioViewModel(…, enhancer = { it })`, `runTest` + `runCurrent`). `MediaStudioUndoTest`/`MediaStudioProjectsTest` переименованы в `MediaStudioUndoViewModelTest`/`MediaStudioProjectsViewModelTest` в desktopTest. | Закрыто |
| R2-I-M-6 | Major | В начале `## Detailed Implementation Plan` добавлена таблица **Target Scope** на 14 пакетов: `W | файлы (создать/изменить) | тесты (создать/обновить) | зависит от` + «Этапы A–D» с выходом по критериям. | Закрыто |
| R2-I-M-7 | Major | Источник ширины/высоты — только `BoxWithConstraints` (`maxWidth`/`maxHeight`), `LocalConfiguration` удалён из W4/W9/критериев 4/9; тесты рендерят в `Box(Modifier.requiredSize(w, h))`; контент шитов/диалогов вынесен в `*Content`-composable (W9). | Закрыто |
| R2-I-N-1 | Minor | Дубль `MediaOverlayStack.kt` в Key Files (критерий 14) удалён, список Key Files дополнен новыми файлами. | Закрыто |
| R2-I-N-2 | Minor | Критерий 16/W10: выбран `MediaUndoShortcutTest` (desktopTest); grep-формулировка заменена правилом «кликабельные контролы изменяемых файлов — с `handCursor()`; исключения: `BasicTextField`/`OutlinedTextField`; проверка — ревью diff по списку файлов W10». | Закрыто |
| R2-I-N-3 | Minor | W11/§6.3: `internal fun autoPlacePosition(sizePx: IntSize, index: Int, viewportPx: IntSize, offsetPx: Offset): Offset` (px); `index = elements.size` до добавления; формула центра/каскада/клампа `coerceAtLeast(0f)`; fallback `viewportPx == IntSize.Zero` → `index * 32f`; `setCanvasViewport(viewportPx, offsetPx)` в VM; файл `MediaCanvasGeometry.kt`; тесты чистой функции + VM. | Закрыто |
| R2-I-N-4 | Minor | W6/§6.7: оставлен только `AlertDialog` (альтернатива `Snackbar` удалена), состояние `limitDialog: String?` описано. | Закрыто |
| R2-I-N-5 | Minor | Указаны реальные хелперы: `mediaErrorInfo(cause: Throwable): MediaErrorInfo` (`media/MediaErrors.kt:41`), `mediaStorageError(): MediaErrorInfo` (`media/MediaErrors.kt:82`); W7/W12 обновлены. | Закрыто |
| R2-I-N-6 | Minor | Критерий 2 и W2: добавлены ассерты «`addStroke` = 1 запись», «`beginErase`/`endErase` + несколько `eraseStrokesAt` = 1»; критерий 3 и W3: VM-тест `MediaTextEditViewModelTest` (откат всех полей при `finishTextEdit(false)`, один цикл = 1 запись undo). | Закрыто |
| R2-I-N-7 | Minor | W1: зафиксировано, что используется 2-аргументный `ModalBottomSheetProperties(shouldDismissOnBackPress = true, shouldDismissOnClickOutside = true)`; `javap -v` подтверждает: он не `@Deprecated`, deprecated только 1-аргументный (`Replaced with additional shouldDismissOnScrimClick param constructor`), deprecation-warning не будет. | Закрыто |

## Закрытие остатков структурного раунда 2

| ID | Severity | Что сделано в v3 | Статус |
|---|---|---|---|
| R2-S-M-1 | Major | Все ссылки на несуществующий пакет `W14` заменены на `W13` (§3.7/§9/§11/трассировка); W13 — реальный пакет (тема, иконки, доки, офлайн-чек-лист). | Закрыто |
| R2-S-M-2 | Major | §5 S1 приведён к §6.3/§6.6/§7/§9.3: ✓, тап по фону, выбор другого слоя, Back/Escape — коммит; × — откат к снимку и удаление созданного в сессии слоя. Противоречие «× коммитит» устранено. | Закрыто |
| R2-S-M-3 | Major | §6.1 переписан: полный набор правил стека (пустой/модальный/`Export`/`CanvasPrompt`; `push(TextEditor)` при модальном — no-op; `push(x)` при `TextEditor` → `[x]` с предварительным `finishTextEdit(true)`; `push(CanvasPrompt)` при `[Export, CanvasPrompt]` — no-op; `push(x)` при `[Export, CanvasPrompt]` → `[x]`; глубина ≤ 2; `pop(expected)` идемпотентен). Таблица замены 16 флагов на кадры стека (W1). | Закрыто |
| R2-S-M-4 / R1-M-9 | Major | §3.7: полная инвентаризация — 21 хардкод-литерал в 8 файлах, включая `DRAW_COLORS` (5, `MediaDrawMode.kt:59-63`) и `TextInkColors` (3, `MediaTextPanel.kt:62`). §6.9 allowlist покрывает все категории (палитры чернил, фон экспорта, шахматка, `EraserIcon`, scrim/лайтбокс, новый `MediaFullScreenOverlay`), кноб прозрачности переводится на `colorScheme`; критерий 15 обновлён на 21/8. | Закрыто |
| R2-S-N-1 | Minor | Ссылки `ChatScreen.kt:1263` → `:1269` (стр. 61, 78, UX-01). | Закрыто |
| R2-S-N-2 | Minor | `onSelect :560-568` → `:558` (UX-04, W3); остальные ссылки сверены. | Закрыто |
| R2-S-N-3 | Minor | `MediaProjectSheet` кнопки шапки: «+» `:65`, «×» `:68`. | Закрыто |
| R2-S-N-4 | Minor | W0 получил тесты (`MediaIconsTest`) и приёмку (критерий 16 + `compileKotlinDesktop`). | Закрыто |
| R2-S-N-5 | Minor | `MediaFullScreenOverlay` scrim 0.55/0.92 включён в allowlist §6.9 (критерий 15); W13 «по W0–W12»; в трассировку добавлена строка `§0/§9 (иконки) → W0, W13`. | Закрыто |

## Изменённые разделы v3

- Шапка/§0: без изменений (эталон, sha256, глоссарий).
- §3.7: инвентаризация цветов 21/8 + категории; UX-01/UX-04 ссылки строк.
- §5 S1: семантика ×.
- §6.1: правила стека, saver, `onExitStudio` по умолчанию, Back/Escape/ModalBottomSheetProperties.
- §6.2: `modelDisplayName`, `BoxWithConstraints` как источник ширины.
- §6.3: `finishTextEdit`, `UndoEntry`/`DeletedInfo`, `txnDepth`/`closeOpenTransaction`, `autoPlacePosition`.
- §6.4: VM-владельцы `ActiveGeneration`/`MediaGenerationErrorUi`/`isFileOpRunning`/`fileOpError`.
- §6.6: `modelDisplayName`, `note/task/unit`, секции.
- §6.7: только `AlertDialog`, `limitDialog`.
- §6.8: `isTextFieldFocused` (в `MediaStudioScreenFull`), триггеры фокуса.
- §6.9: полный allowlist 21/8.
- §9: критерии 1–4, 6, 7, 9, 10, 12–16 переписаны под API/харнесс.
- `## Detailed Implementation Plan`: Target Scope (14 пакетов), этапы A–D, тестовый харнесс, W0–W13, трассировка (+`§0/§9 → W0, W13`).

## Открытые вопросы

Без изменений: OQ-1…OQ-9 (§10). Новых вопросов, требующих решения пользователя, раунд 2 не добавил.
