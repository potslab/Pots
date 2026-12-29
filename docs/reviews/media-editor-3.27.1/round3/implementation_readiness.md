# EGM Goldfish review — раунд 3 — implementation_readiness

- **Дата:** 2026-12-29
- **Документ:** `docs/designs/media-editor-ux-3.27.1.md` (v3, 1707 строк)
- **Линза:** implementation_readiness
- **Прошлый раунд:** `round2/implementation_readiness.md`; правки — `resolve_v2.md`
- **Проверено по коду:** `media/MediaProject.kt:154-163,250-305` (`MediaProjectFile`, `MediaProjectMeta`, `MediaProjectStore.save/load/list/delete`),
  `media/MediaErrors.kt:41,82` (`mediaErrorInfo(cause)`, `mediaStorageError()`),
  `media/MediaModels.kt:94-130` (`MediaModel`: `id/kind/unit/note/task/...`, нет `name`/`provider`),
  `ui/media/MediaStudioViewModel.kt:263-273,1148-1224,1198-1207` (`params`/`setParam`/`resetParams`, `saveProjectNow`/`newProject`/`deleteProject`/`exportProject`/`exportActiveProject`/`importProject`, `Uuid.random().toString()`),
  `ui/media/MediaStudioScreenFull.kt:207-307,925,933` (локальные флаги; `saveFileToDevice` для проекта — в UI),
  `Platform.kt:120` (`expect suspend fun saveFileToDevice`),
  `MediaStudioProjectWiringTest.kt:49-116` (фикстура VM), `composeApp/build.gradle.kts:109` (`compose.material.icons.extended`),
  `material3-desktop-1.10.0-alpha05.jar` (`javap -v`: 2-арг `(boolean, boolean)` не `@Deprecated`, 1-арг `(boolean)` — `@Deprecated`).

## Закрытие находок раунда 2

| ID | Severity | Статус | Доказательство (строка v3) |
|---|---|---|---|
| R2-I-B-1 | Blocker | да | `MediaModel.name`/`provider` отсутствуют (§6.2:495-499, W6:1358-1360); `modelDisplayName` задана чисто; `filterModels` по `id/displayName/note/task` (W6:1352-1357); «вторая строка `note ?: task ?: unit`» (W6:1361-1362), поля есть в `MediaModel`; секции аудио / без секций image-video (W6:1354-1357); чип (W6:1290), критерии 4 (845), 6 (855-862). Остаток — путь файла (см. R3-I-M-2) |
| R2-I-M-1 | Major | да | W0:1060-1079 (`MediaIcons.kt` через `ImageVector.Builder` по паттерну `EraserIcon`; path-данные коммитятся, вики рантайм не нужна); исключения `Icons.AutoMirrored.Filled.Redo`/`Icons.Filled.CenterFocusStrong`, зависимость `build.gradle.kts:109` подтверждена; `MediaIconsTest` (1076-1078); W13:1642-1650, критерий 16:916-926. Остаток — необъявленные `MediaRedoIcon`/`MediaRecenterIcon` (R3-I-N-1) |
| R2-I-M-2 | Major | да | §6.4:571-610: `ActiveGeneration(jobId, modelId, startedAtMs)` + `currentActiveGeneration`, `MediaGenerationErrorUi` + `lastGenerationError` + `dismissGenerationError(jobId)`, `isFileOpRunning`/`fileOpError`/`clearFileOpError()`; сигнатуры `MediaGenerationStatusRow(generation, elapsedLabel, onOpenHistory)` (573) и `MediaCanvasErrorCard(error, onRetry, onAnotherModel, onDismiss)` (593-594); «локальный remember/history» удалены. Остаток по владельцу файловых операций — R3-I-M-4 |
| R2-I-M-3 | Major | да | Единая пара `beginTextEdit(id)`/`finishTextEdit(keep: Boolean)` (§6.1:397, §6.3:516, W2:1187, W3:1255-1256); `endTextEdit*`/`closeTextEdit(keep)`/`commitUndoGroup` в тексте отсутствуют (grep: только UI-обёртка `closeTextEditor(keep)` — допустимо); `UndoEntry`/`DeletedInfo`/`lastDeleted` (§6.3:529,552-554; W2:1175,1206-1208); `txnDepth`/`closeOpenTransaction()` (§6.3:538-543); токен `delete:<id>:<nonce>` (551, W2:1205) |
| R2-I-M-4 | Major | да | §6.1:387-393: `MediaOverlayStack` без Compose, отдельный `MediaOverlayStackSaver.kt` (`listSaver<MediaOverlayStack, String>`, формат `name|arg`, неизвестные пропускаются, arg → null, глубина ≤2), `rememberSaveable(saver = MediaOverlayStackSaver)` (W1:1086-1092), тест `MediaOverlayStackSaverTest` (816, 1159) |
| R2-I-M-5 | Major | да | «Тестовый харнесс VM»:1041-1056: чистые части — `commonTest`; `MediaStudioVmFixture` из `MediaStudioProjectWiringTest.kt:60-90` (сверено с кодом: `StandardTestDispatcher`, `Dispatchers.setMain`, временный `user.home`, `AppSettings(MapSettings())`, `OfflineMediaProvider`, `MediaGenerationRepository(…, scope)`, `MediaHistoryStore(…, persistDispatcher = testDispatcher) { "" }`, `MediaStudioViewModel(…, enhancer = { it })`, `runTest`+`runCurrent`); UI-тесты — `runComposeUiTest` + `Box(requiredSize)`; переименования `MediaStudioUndoViewModelTest`/`MediaStudioProjectsViewModelTest` (825, 863) |
| R2-I-M-6 | Major | да | «Target Scope и порядок работ»:1012-1029 — 14 пакетов W0–W13 (`W | файлы | тесты | зависит от`); этапы A–D:1031-1039 с выходами; W14 отсутствует (grep: 0 совпадений). Остатки allowlist — R3-I-M-1, R3-I-N-3 |
| R2-I-M-7 | Major | да | §6.2:486-488 (`BoxWithConstraints.maxWidth`, явный запрет `LocalConfiguration`), W4:1281-1282, W9:1485-1486, критерии 4:842-844 и 9:874-876 (`Box(Modifier.requiredSize(w,h))`, `*Content`); в тексте `LocalConfiguration` — только в запретах (grep: 3 совпадения, все «не LocalConfiguration»/«без LocalConfiguration») |
| R2-I-N-1 | Minor | да | Критерий 14:906-908 — без дублей (`MediaOverlayStack.kt`, `MediaFullScreenOverlay.kt`, `MediaIcons.kt`, `MediaUndo.kt`). Ниточка: в Key Files не добавлены `MediaOverlayStackSaver.kt`/`MediaCanvasGeometry.kt` (R3-I-N-6) |
| R2-I-N-2 | Minor | да | Критерий 16:916-921 и W10:1551-1555 — правило «кликабельные контролы изменяемых файлов с `handCursor()`; исключения `BasicTextField`/`OutlinedTextField`; проверка — ревью diff»; `MediaUndoShortcutTest` (desktopTest, 921, W10:1561) |
| R2-I-N-3 | Minor | да | §6.3:557-567 и W11:1574-1589: `autoPlacePosition(sizePx, index, viewportPx, offsetPx)`, fallback `viewportPx == IntSize.Zero → index*32`, центр/каскад/кламп `coerceAtLeast(0f)`, `setCanvasViewport`, `MediaCanvasGeometry.kt`, критерий 12:890-895. Ниточка: leftover «(или в MediaStudioModels.kt)» в Target Scope W11 (R3-I-N-2) |
| R2-I-N-4 | Minor | да | §6.7:680-685 — только `AlertDialog` с двумя действиями; W6:1372-1380 — `limitDialog: String?`, сброс при смене `prompt`, без авто-обрезки; альтернативы Snackbar нет |
| R2-I-N-5 | Minor | да | W7:1401 и W12:1618-1619 — `mediaStorageError()`/`mediaErrorInfo(cause)` из `media/MediaErrors.kt:41,82` (сигнатуры сверены с кодом); критерий 13:900 |
| R2-I-N-6 | Minor | да | Критерий 2:827, W2:1237-1238 (`addStroke = 1`, `beginErase/endErase + несколько eraseStrokesAt = 1`); W3:1271-1274 `MediaTextEditViewModelTest` (`finishTextEdit(false)` откат всех полей, 1 цикл = 1 запись undo); критерий 3:838-839 |
| R2-I-N-7 | Minor | да | W1:1126-1131 — 2-арг `ModalBottomSheetProperties(shouldDismissOnBackPress = true, shouldDismissOnClickOutside = true)`; `javap -v` подтверждает: `(ZZ)V` без `Deprecated`, `@Deprecated` только у `(Z)V` (`Replaced with additional shouldDismissOnScrimClick param constructor`) |

Все 15 находок раунда 2 закрыты в тексте v3 (0 не подтверждено).

## Новые находки

### R3-I-M-1 — `MediaPromptSheet.kt` (и ревир флагов в W1) вне Target Scope

- **Severity:** Major
- **Scope:** Target Scope, строка W1 (1017); W1:1112-1113, 1122-1124; §6.1:458-459
- **Guidance:** W1 предписывает убрать Escape-обработку в `MediaPromptSheet` (1112-1113) и заменить «существующие локальные флаги» на `stack.contains(X)` для `MediaParamSheet`/`MediaAspectRatioSheet`/`MediaVoiceSheet`/`MediaVoiceCloneSheet`/`MediaPromptSheet` (1122-1124). В таблице Target Scope строка W1 перечисляет только `MediaStudioScreenFull.kt`, `MediaProjectSheet.kt`, `MediaExportDialog.kt`, `MediaCanvasPromptDialog.kt`, редакторы и `ChatScreen.kt`. `MediaPromptSheet.kt` не входит **ни в один** W-пакет (W6/W9/W10/W13 его тоже не перечисляют), а `MediaParamSheet/AspectRatioSheet/VoiceSheet/VoiceCloneSheet` появляются лишь в W6/W9 — то есть правки W1 этапа A выходят за разрешённый список файлов W1 (write-allowlist Фазы 5 заблокирует). Добавить `MediaPromptSheet.kt` (и листы, чьи флаги реально переводятся в W1) в строку W1 таблицы, либо перенести их ревир в W9 и убрать из W1.

### R3-I-M-2 — путь/пакет `MediaModels.kt` для `modelDisplayName`

- **Severity:** Major
- **Scope:** W6 (1022, 1358-1360), §6.2:495-499, преамбула плана (1006-1007), §1 (45-48)
- **Guidance:** В W6/Target Scope указан `MediaModels.kt` без пути, `modelDisplayName` велено положить «в `MediaModels.kt`», при этом реальный `MediaModels.kt` с `MediaModel` лежит в `com/pusios/pots/media/MediaModels.kt` (не в `ui/media/`), а преамбула плана (1006-1008) и границы §1 (45-48) ограничивают правки каталогом `ui/media/`. Неоднозначно: создать новый `ui/media/MediaModels.kt` (и дублировать имя файла/пакета) или изменить `media/MediaModels.kt` (тогда нужно расширить границу §1 и добавить файл в Target Scope с полным путём). Зафиксировать полный путь и пакет, например `ui/media/MediaModelLabel.kt` или `media/MediaModels.kt` явным исключением.

### R3-I-M-3 — несуществующие API-имена в W6/W7/W12

- **Severity:** Major
- **Scope:** W6:1364-1367, W7:1399-1410, W12:1616
- **Guidance:** План ссылается на отсутствующие в коде символы:
  - W6: `viewModel.paramsOf(mode, audioFlow)` / `viewModel.currentParams` — в VM есть только `val params: StateFlow<Map<String, String>>` (`MediaStudioViewModel.kt:264`) и `setParam/resetParams`; для `hadParams` нужно `viewModel.params.value.isNotEmpty()` (или `params.collectAsState().value`).
  - W7: типы `MediaProject` (`load(id): MediaProject?`, `list(): List<MediaProject>`, `uniqueCopyName(base, existing: List<MediaProject>)`) не существуют — реальные типы `MediaProjectFile` (`MediaProject.kt:154`) и `MediaProjectMeta` (`:247`); `list()` возвращает `List<MediaProjectMeta>`.
  - W7: `mediaProjectId()` не существует; id генерируется в VM как `Uuid.random().toString()` (`MediaStudioViewModel.kt:1150,1218`), функции генерации id в `MediaProject.kt` нет. Зафиксировать `Uuid.random().toString()` (или вынести `internal fun newProjectId()` в `MediaProject.kt` и указать это).
  - W12: `exportCurrentProject` не существует; в VM есть `exportProject(id)` и `exportActiveProject()` (`:1198-1207`).
  Исправить имена в тексте, чтобы сигнатуры были буквально компилируемыми.

### R3-I-M-4 — граница владения и точка `suspend` для `isFileOpRunning`/`fileOpError`

- **Severity:** Major
- **Scope:** §6.4:599-610, W12:1613-1623, критерий 13:896-901
- **Guidance:** §6.4/W12 объявляют владельцем файловых операций VM и требуют обернуть в `isFileOpRunning` `exportCurrentProject`/`exportProject` с вызовом `saveFileToDevice`. По коду: `exportProject`/`exportActiveProject` (`MediaStudioViewModel.kt:1198-1207`) синхронные и файл не пишут; `saveFileToDevice` — `expect suspend fun` (`Platform.kt:120`), вызов экспорта проекта живёт в UI (`MediaStudioScreenFull.kt:925,933`); `importProject(bytes)` (`:1210`) тоже синхронный, чтение файла — в UI. Не сказано, нужно ли переносить `saveFileToDevice` в VM (как в `:722,1810,1861`), вводить новый suspend-метод VM (`exportProjectToDevice`) или держать флаг в UI-обёртке. Без этого Kodi примет решение сам, а `MediaProjectFileOpsUiTest` («состояние загрузки видно при `isFileOpRunning = true`») не сможет наблюдать флаг для синхронных store-операций (`saveProjectNow`/`renameProject`/`duplicateProject` выставляют и снимают флаг в пределах одного кадра). Указать явно: какие операции асинхронные (export→device, import read), где вызывается `saveFileToDevice`, и что для синхронных store-операций индикатор не показывается (или сделать их `suspend` через `withContext`).

### R3-I-N-1 — `MediaRedoIcon`/`MediaRecenterIcon` упомянуты, но не объявлены

- **Severity:** Minor
- **Scope:** W0:1071-1078, W2:1227, W13:1643
- **Guidance:** W0 перечисляет 5 создаваемых `ImageVector`-объектов (`MediaUndoIcon`, `MediaProjectsIcon`, `MediaProjectSaveIcon`, `MediaErrorIcon`, `MediaWarningIcon`) и говорит, что redo/recenter — Material-иконки напрямую. Но тест `MediaIconsTest` (1078), `MediaDock` (W2:1227) и W13 (1643) используют символы `MediaRedoIcon`/`MediaRecenterIcon`. Либо добавить в W0 объявление `internal val MediaRedoIcon: ImageVector = Icons.AutoMirrored.Filled.Redo` и `MediaRecenterIcon = Icons.Filled.CenterFocusStrong` (тогда тест и W2/W13 консистентны), либо заменить ссылки на Material-иконки.

### R3-I-N-2 — W11 Target Scope оставляет выбор файла открытым

- **Severity:** Minor
- **Scope:** Target Scope W11 (1027), W11:1574
- **Guidance:** «создать `MediaCanvasGeometry.kt` (или в `MediaStudioModels.kt`)» — остаточная альтернатива против zero-decision (resolve_v2 R2-I-N-3 фиксировал `MediaCanvasGeometry.kt`; W13:1654 и преамбула тоже рассчитывают на отдельный файл). Убрать «(или …)».

### R3-I-N-3 — тесты, упомянутые в W-пакетах, не перечислены в Target Scope

- **Severity:** Minor
- **Scope:** Target Scope W3 (1019), W4 (1020), W7 (1023)
- **Guidance:** W3:1271 вводит `MediaTextEditViewModelTest`, W4:1319 — `MediaGenerationStateViewModelTest`, W7:1454-1455 — commonTest для `uniqueCopyName`; в столбце «Тесты» этих строк они отсутствуют. Дополнить списки, иначе allowlist тестов расходится с текстом пакета.

### R3-I-N-4 — у `MediaFullScreenOverlay` нет параметра прозрачности scrim

- **Severity:** Minor
- **Scope:** W1:1137-1141, W1:1143-1144, §6.6:669-671, §6.9:741-742
- **Guidance:** Сигнатура зафиксирована как `MediaFullScreenOverlay(onDismiss, dismissOnTap, content)` с жёстким `Color.Black.copy(alpha = 0.55f)`, но тут же требуется лайтбокс со scrim 0.92 (и §6.9 говорит «scrim 0.55–0.92»). Добавить `scrimAlpha: Float = 0.55f` в сигнатуру и явно указать `scrimAlpha = 0.92f` для лайтбокса.

### R3-I-N-5 — двойное владение диалогом удаления проекта (W2 vs W7)

- **Severity:** Minor
- **Scope:** W2:1229-1230, W7:1437-1444
- **Guidance:** W2 (этап A) говорит «`MediaProjectSheet.kt`: удаление → `AlertDialog` с именем», а W7 (этап B) назначает единственным владельцем диалогов `MediaStudioScreenFull` (`ProjectDialog`, рендер в корневом `Box`). Убрать из W2 строку про AlertDialog удаления (оставить ссылку на W7) либо явно указать, что W2 её не реализует.

### R3-I-N-6 — Key Files в критерии 14 неполон

- **Severity:** Minor
- **Scope:** Критерий 14:906-908 vs W13:1651-1654
- **Guidance:** W13 добавляет в `docs/features/media-studio.md` Key Files `MediaOverlayStackSaver.kt` и `MediaCanvasGeometry.kt`, критерий 14 перечисляет только `MediaOverlayStack.kt`, `MediaFullScreenOverlay.kt`, `MediaIcons.kt`, `MediaUndo.kt`. Синхронизировать список в критерии 14.

## Вердикт

**ACCEPT** — все находки раунда 2 закрыты в тексте v3, блокеров нет; 4 мажора (allowlist W1, путь `MediaModels.kt`, несуществующие API-имена, граница владения файловыми операциями) и 6 миноров требуют точечных правок текста до передачи Kodi.
