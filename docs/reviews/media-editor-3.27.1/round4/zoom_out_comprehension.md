# EGM Goldfish review — раунд 4 — zoom_out + comprehension

- **Дата:** 2026-12-29
- **Документ:** `docs/designs/media-editor-ux-3.27.1.md` (ревизия v4, 1738 строк)
- **Линзы:** zoom_out (Skeptical Architect) + comprehension (Naive Reader)
- **Репозиторий:** `/run/media/al/ARCHIVE/code/pusi/apps/pots-3271-egm`, ветка `feat/3.27.1-egm`, HEAD `5a7c89dcdc03` (совпадает с шапкой, строка 5)
- **Вход:** `round3/implementation_readiness.md`, `round3/structural_codebase_details.md`, `resolve_v3.md`
- **Проверено по коду:** `MediaPromptSheet.kt:62-102` (ModalBottomSheet, `onPreviewKeyEvent` :82 — только Ctrl+Enter),
  `MediaCanvas.kt:344-369,714-736,1040-1073` (плейсхолдер `GenerationSkeleton` — на корневом `Box`, вне `graphicsLayer` слоя),
  `MediaStudioScreenFull.kt:269-306,859-885,1033,1064,1068` (локальные флаги, лайтбокс-scrim 0.92),
  `MediaDock.kt:81` (`OutlinedTextField` промпта), `MediaStudioViewModel.kt:1198-1227` (`exportProject(id): Pair<String, ByteArray>?`, `exportActiveProject()`, `importProject(bytes)`),
  grep по документу: `exportCurrentProject`/`mediaProjectId`/`paramsOf`/`currentParams`/`W14` — 0 совпадений, `scrimAlpha` — 3.

## Парафраз

### What this proposes

Документ фиксирует UX/UI-долг медиа-редактора Pots (18 находок UX-01…UX-18) и предлагает целевую модель
из 11 инвариантов и план из 14 пакетов W0–W13 (этапы A–D): один стек оверлеев `MediaOverlayStack` как
единственный источник модальности, Back/Escape на каждый кадр, глобальный undo/redo канваса на снимках
(глубина 30, транзакции), коммит текста при любом уходе из редактора, удаление с токеном и снекбаром,
`MediaProjectSheet` → `ModalBottomSheet` с «Дублировать»/«Переименовать»/подтверждением удаления/бейджем
«Открыт», шит моделей с поиском/секциями/`modelDisplayName`, статус-строка и карточка ошибки генерации
(владелец состояния — VM), файловые операции с `isFileOpRunning`/`fileOpError`, тач-цели ≥ 44.dp, семантика,
фокус/шорткаты/hover/`handCursor`, `allowlist` хардкод-цветов и обновление `docs/features/media-studio.md`.
Код приложения в этой карточке не меняется — результат передаётся Kodi.

### How the existing system works, per this document

Студия — взвешенный ребёнок колонки чата (`ChatScreen.kt:1269,1425-1427`); `MediaStudioScreenFull` держит
локальные флаги поверхностей (`showModelSheet`, `showHistory`, `showProjects`, `showExpandedPrompt`,
`openParam`, `canvasPromptOpen`, `lightboxUrl`, `editAudioElement`, …) и монтирует шиты/диалоги/редакторы
соседями `Scaffold`, поэтому `MediaProjectSheet` сжимает студию; `PlatformBackHandler` в `ui/media` нет.
Undo глобального нет, удаление слоя/проекта мгновенное, тап по фону и выбор другого слоя закрывают
текстовый редактор без коммита, у топбара шеврон и кнопки 36.dp, у шитов фиксированные высоты 520/280.dp,
ошибки §8 приходят снекбаром, файловые операции в UI вызывают `saveFileToDevice` (suspend, `Platform.kt:120`),
`MediaProjectStore` (`media/MediaProject.kt:260-303`) работает с `MediaProjectFile`/`MediaProjectMeta` и
`ACTIVE_ID`, id проектов — `Uuid.random().toString()` в VM (`MediaStudioViewModel.kt:1150,1218`).

## 1. Закрытие находок раунда 3

| ID R3 | Severity | Закрыта в v4 | Доказательство v4 |
|---|---|---|---|
| R3-S-M-1 | Major | да | Шапка:3 «Статус: v4», :11-13 история v1→v4 со ссылкой на `resolve_v3.md`; HEAD `:5` = факт |
| R3-C-M-1 | Major | да | W7:1420-1424: `save(id: String, project: MediaProjectFile): Boolean`, `load(id): MediaProjectFile?`, `list(): List<MediaProjectMeta>`, `delete(id): Boolean`, диапазон `media/MediaProject.kt:260-303`; преамбула :1014-1018 перечисляет типы |
| R3-C-M-2 / R3-I-N-4 | Major | да | `MediaFullScreenOverlay(..., scrimAlpha: Float = 0.55f, ...)` W1:1152-1153; лайтбокс `dismissOnTap = true, scrimAlpha = 0.92f` :1160; §6.6:671 «scrim 0.55–0.92»; §6.9:739 |
| R3-C-N-1 | Minor | да | `Uuid.random().toString()` W7:1433; `mediaProjectId` — 0 совпадений |
| R3-C-N-2 / R3-I-M-3 (W6) | Major | да | W6:1385 `hadParams = viewModel.params.value.isNotEmpty()`; `paramsOf`/`currentParams` — 0 совпадений |
| R3-I-M-1 | Major | да (частично, см. M-новое №2) | Target Scope W1:1028 включает `MediaPromptSheet.kt`, `MediaParamSheet.kt`, `MediaAspectRatioSheet.kt`, `MediaVoiceSheet.kt`, `MediaVoiceCloneSheet.kt`; W1:1161-1165 повторяет |
| R3-I-M-2 | Major | частично | Преамбула :1014-1018 разрешает `media/MediaModels.kt`; **§1:44-49 всё ещё ограничивает границы `ui/media/`** (см. Major №5) |
| R3-I-M-3 (W7/W12) | Major | да | `MediaProject` → `MediaProjectFile`/`MediaProjectMeta` (W7:1420-1422); `exportCurrentProject` — 0 совпадений, W12:1643-1652 `exportActiveProjectToDevice()`/`exportProjectToDevice(id)` |
| R3-I-M-4 | Major | частично | W12:1636-1654 переписан (sync store-операции без индикатора; `viewModelScope.launch` + `finally`; вызовы `MediaStudioScreenFull.kt:925,933` заменены); **§6.4:601-612 и критерий 13:903-905 не обновлены** (см. Major №3) |
| R3-I-N-1 | Minor | да | W0:1076-1089: все семь имён включая `MediaRedoIcon`/`MediaRecenterIcon`; `MediaIconsTest` :1091-1093 |
| R3-I-N-2 / R3-S-N-2 | Minor | да | Target Scope W11:1038 «создать `MediaCanvasGeometry.kt`» без «или»; W11:1597 |
| R3-I-N-3 | Minor | да | Target Scope W3:1030 `MediaTextEditViewModelTest`, W4:1031 `MediaGenerationStateViewModelTest`; W7-тест `uniqueCopyName` :1477-1478 |
| R3-I-N-5 | Minor | да | W2:1250-1251 ссылается на W7 `ProjectDialog`; владелец — `MediaStudioScreenFull` (W7:1460-1467) |
| R3-I-N-6 / R3-S-N-1 | Minor | да | Критерий 14:911-913 и W13:1683-1685 — 6 файлов, совпадают |
| R3-S-N-3 | Minor | да | §6.2:481-485: 72 + 3×44 + 44 = 248 ≤ 320, чип модели во втором ряду |
| R3-C-N-3 | Minor | да (числа спорны, см. Minor) | §6.9:737-740 база 21/8 → цель 21/9; критерий 15:915-920 разводит базу/цель |

**Итог:** из 16 строк таблицы закрыто 14 полностью; 2 закрыты частично (R3-I-M-2 — не тронут §1; R3-I-M-4 — не тронуты §6.4 и критерий 13).

## 2. Внутренняя согласованность, замеченная при чтении

- §6.1 (правила стека) ↔ §9.1: `push(Models)` при `[Export, CanvasPrompt]` → `[Models]`, `push(TextEditor)` при модальном → no-op,
  глубина ≤ 2 — согласовано; saver-код W1:1102-1106 (`take(2)`, `name?.let`) покрывает перечисленные в критерии 1 кейсы.
- §6.2 матрица ширины ↔ критерий 4 ↔ W4: 320 / 393 / ≥600 dp, «Журнал» в overflow на < 420 — согласовано.
- §6.3 ↔ §9.2 ↔ W2: `beginTransform/endTransform`, `beginTextEdit/finishTextEdit`, `beginErase/endErase`, `delete:<id>:<nonce>`, `clearUndoHistory` — согласовано;
  `applyProject` очищает историю (W2:1234), `openProject` применяет проект (§3.4) — цепочка корректна.
- §6.3 ↔ §9.3 ↔ W3: `onTapBackground` → `closeTextEditor(true)` + `select(null)`, `onSelect(other)` → коммит + выбор — согласовано.
- §6.4 ↔ W4/W12: `ActiveGeneration`/`MediaGenerationErrorUi`/`currentActiveGeneration`/`lastGenerationError`/`dismissGenerationError` совпадают дословно.
- §6.7 ↔ критерий 13 ↔ W6: диалог лимита с двумя действиями, счётчик, отсутствие авто-обрезки — согласовано (но см. Minor о `limitDialog`).
- §6.9 ↔ критерий 15 ↔ W13: категории allowlist совпадают; итоговые числа — см. Minor.
- W0 ↔ критерий 16 ↔ W13: семь имён иконок и исключения (`Redo`, `CenterFocusStrong`) согласованы.
- Трассируемость :1690-1712 покрывает UX-01…UX-18 и §0/§9.

## 3. Новые находки

### R4-Z-M-1 — W10 не может выполнить критерий 10: файлы шитов/диалогов вне его Target Scope

- **Severity:** Major
- **Scope:** Target Scope W10:1037; W10:1558-1566; §6.8:704-711; критерий 10:885-890
- **Guidance:** §6.8/W10 требуют начальный фокус (`FocusRequester` на поиске/первом поле/«Закрыть») для **каждого** шита и диалога
  и `paneTitle`/`heading()`. В списке файлов W10 только `MediaCanvas`, `MediaLayersPanel`, `MediaDrawMode`, `MediaTextPanel`,
  `MediaDock`, `MediaStudioTopBar`, `MediaAudioPlayer`, `MediaVideoPlayer`, `MediaStudioScreenFull`. Ни одного файла шита/диалога
  (`MediaModelSheet`, `MediaHistorySheet`, `MediaProjectSheet`, `MediaExportDialog`, `MediaCanvasPromptDialog`, `MediaParamSheet`,
  `MediaAspectRatioSheet`, `MediaVoiceSheet`, `MediaVoiceCloneSheet`, `MediaPromptSheet`) во владении W10 нет — `FocusRequester` на контенте
  оверлея вне разрешённого списка файлов (write-allowlist Фазы 5 заблокирует, та же проблема, что R3-I-M-1). Либо добавить эти файлы в
  строку W10, либо перенести инициализацию фокуса в пакеты-владельцы (W1/W6/W7/W9) и оставить W10 только флаг шорткатов и триггеры возврата.

### R4-Z-M-2 — `isTextFieldFocused`: инверсия зависимостей W6→W10 и неучтённые текстовые поля промпта

- **Severity:** Major
- **Scope:** W6:1372; W10:1567-1573, Target Scope W10:1037; §6.8:712-716; §6.9:734-736; код: `MediaDock.kt:81`, `MediaPromptSheet.kt:75`
- **Guidance:** Две проблемы в одном узле:
  1. W6 (этап C) предписывает `onTextFieldFocusChanged` в `MediaModelSheet` «из W10 (флаг шорткатов)», но `isTextFieldFocused`
     вводится в W10 (этап D, W10 зависит от W6), а `MediaModelSheet.kt` отсутствует в Target Scope W10 — передать колбэк из
     `MediaStudioScreenFull` (W10) в `MediaModelSheet` нечем, файл вне allowlist W10 и уже вне зависимости W6.
  2. §6.8:712-716 перечисляет только `MediaTextPanel` и поле поиска `MediaModelSheet`, тогда как §6.9:734-736 требует «шорткаты
     отключены, когда фокус в текстовом поле». Поле промпта в доке (`MediaDock.kt:81`, `OutlinedTextField`) и расширенный промпт
     (`MediaPromptSheet.kt:75`) — текстовые поля; по букве модели `Ctrl+Z` в них уйдёт в undo канваса вместо нативной отмены поля.
     Добавить эти поля в список источников флага (с владельцем пакета: `MediaDock.kt` — W4/W10, `MediaPromptSheet.kt` — W1/W9)
     и зафиксировать в критерии 16.

### R4-Z-M-3 — §6.4 и критерий 13 противоречат W12 по составу `isFileOpRunning`

- **Severity:** Major
- **Scope:** §6.4:601-612; критерий 13:903-905; W12:1640-1652
- **Guidance:** §6.4 по-прежнему утверждает, что `exportActiveProject`, `exportProject`, `saveProjectNow`, `importProject`
  «оборачивают файловую запись так, что `isFileOpRunning = true` на время операции» и что «у инициирующей кнопки —
  `disabled`/`CircularProgressIndicator` при `isFileOpRunning`». W12:1640-1642 прямо снимает индикатор с синхронных
  store-вызовов (`saveProjectNow`/`duplicateProject`/`renameProject`/`deleteProject`, `importProject(bytes)`) и оставляет
  `isFileOpRunning` только у suspend-операций с устройством (новые `exportProjectToDevice`/`exportActiveProjectToDevice`,
  `saveToGallery`, `exportToGallery`, `exportCanvasToGallery`). Критерий 13:903-905 проверяет индикатор загрузки для
  «импорт/экспорт/**сохранение**» — противоречит W12. Привести §6.4 и критерий 13 к формулировке W12 (что индикатор только
  у операций с устройством, а у sync-сохранений — §8-ошибка без индикатора).

### R4-Z-M-4 — Инвариант 1 («единственный источник — стек, локальных флагов нет») нарушен планом W6/W7

- **Severity:** Major
- **Scope:** §7 инвариант 1:756-758; W6:1397 (`var limitDialog`); W7:1460-1467 (`var projectDialog`, `ProjectDialog`); §6.1 enum:402-404; критерий 1:823-824
- **Guidance:** Инвариант 1 говорит: «Единственный источник — `MediaOverlayStack`; локальных флагов открытых поверхностей нет»,
  глубина ≤ 2, единственная вложенная пара — `Export → CanvasPrompt`. Но W6 вводит локальный `limitDialog: String?` (AlertDialog над
  любым шитом), W7 — локальный `projectDialog: ProjectDialog?` (AlertDialog над `Projects`, отдельное окно). В `MediaOverlay` для них
  нет записей, в стеке они не отражаются, глубина «диалог поверх `Projects`» = 2 вне описанной пары. Критерий 1 (и
  `MediaStudioOverlayWiringTest`) требует проверять «локальных флагов нет» по списку символов — эти два имени вызовут ровно такой флаг.
  Либо явно вывести транзиентные `AlertDialog`-подтверждения из-под инварианта 1 (правка инварианта: «кроме вложенных AlertDialog
  подтверждения, владелец — `MediaStudioScreenFull`, Back обрабатывает окно диалога»), либо внести их в стек/энум и правила глубины.

### R4-Z-M-5 — §1 «Границы изменений» противоречат плану (ChatScreen.kt, media/MediaModels.kt)

- **Severity:** Major
- **Scope:** §1:44-49; W1:1028 (`ui/chat/ChatScreen.kt`); W6:1033 + преамбула :1014-1018 (`media/MediaModels.kt`)
- **Guidance:** R3-I-M-2 закрыл путь только в преамбуле плана; §1 по-прежнему говорит: «Границы изменений для реализации:
  `composeApp/src/commonMain/kotlin/com/pusios/pots/ui/media/`, новые ресурсы иконок, тесты, `docs/features/media-studio.md`».
  План же меняет `ui/chat/ChatScreen.kt` (W1) и `media/MediaModels.kt` (W6) — оба вне заявленных границ. Свежий читатель
  (линза comprehension) по §1 заключит, что эти файлы трогать нельзя. Дописать в §1 оба пути с обоснованием (передача
  `onExitStudio` + `modelDisplayName` в `media/MediaModels.kt`) и синхронизировать с преамбулой.

### R4-Z-N-1 — Allowlist-числа §6.9/критерия 15 не выводятся из собственных правил

- **Severity:** Minor
- **Scope:** §6.9:737-740; критерий 15:915-921; §3.7:265-276; код: `MediaStudioScreenFull.kt:1033,1064,1068`, `MediaVideoEditorSheet.kt:436`
- **Guidance:** База считается поштучно (1064 и 1068 — два литерала; `EraserIcon` 394/408/417 — три), а новый scrim
  `MediaFullScreenOverlay` описан как «(0.55/0.92)», но в арифметике учитывается как **один** (`21 + 1 = 22`, `−1 кноб = 21`).
  Кроме того, при переносе редакторов/лайтбокса в `MediaFullScreenOverlay` существующие литералы scrim в
  `MediaStudioScreenFull.kt:1033` (0.92) и `MediaVideoEditorSheet.kt:436` (0.55) исчезают из базы, и целевое число
  становится 20–21 в 9 файлах, а не 21. W13 требует «grep-проверку allowlist» — grep даст 22–23. Зафиксировать: сколько именно
  литералов остаётся в `MediaFullScreenOverlay.kt` (default 0.55f + вызов 0.92f = 2) и что старые scrim-литералы удаляются;
  пересчитать цель (или перейти на проверку «только перечисленные категории» без точного счётчика).

### R4-Z-N-2 — `limitDialog`: ключи `LaunchedEffect` противоречат правилу «сброс при prompt change»

- **Severity:** Minor
- **Scope:** W6:1397-1402; §6.7:682-687
- **Guidance:** `LaunchedEffect(mode, audioFlow, currentModel?.id)` с условием `limitDialog != currentModel?.id` не перезапускается
  при изменении текста: после закрытия (`limitDialog = null`) диалог не вернётся даже если текст изменить — «сброс при prompt
  change» недостижим; если же добавить `prompt` в ключи, диалог будет всплывать на каждый символ, пока текст длиннее лимита.
  Нужен явный флаг «показано для смены модели» (например `limitDialogShownFor: String?`, сбрасываемый не на каждое изменение,
  а на смену модели), либо убрать оговорку о сбросе и записать «показывается один раз на смену модели».

### R4-Z-N-3 — W1/§6.1 предписывают убрать Escape-обработку, которой в `MediaPromptSheet` нет

- **Severity:** Minor
- **Scope:** §6.1:459-460; W1:1161; код: `MediaPromptSheet.kt:82-90`
- **Guidance:** В коде `onPreviewKeyEvent` в `MediaPromptSheet` обрабатывает только `Ctrl+Enter` (`:84-89`), Escape-ветки нет —
  остаток исходной посылки R3-I-M-1. Формулировка «убрать `onPreviewKeyEvent`/Escape-обработку (:82), оставить Ctrl+Enter»
  описывает несуществующее поведение; достаточно «`onPreviewKeyEvent` оставить без изменений (только Ctrl+Enter)».

### R4-Z-N-4 — Ключи `stateDescription` для генерации разного регистра в §6.4/§9 и §6.8

- **Severity:** Minor
- **Scope:** §6.4:586; §6.8:699; критерий 4:853-854; W4:1313-1314
- **Guidance:** §6.4/W4 и критерий 4 требуют «`stateDescription = "Идёт генерация: <модель>"`», §6.8 — «идёт генерация: <модель>»
  (со строчной). Тесты (`MediaDockUiTest`, `MediaAccessibilityUiTest`) будут сверять точную строку — зафиксировать один литерал.

### R4-Z-N-5 — Список триггеров возврата фокуса не покрывает Prompt/Param/Aspect/Voice/VoiceClone и «Другая модель»

- **Severity:** Minor
- **Scope:** §6.8:704-708; W10:1558-1563; критерий 10:888-889
- **Guidance:** §6.8 обещает «возврат фокуса на кнопку-источник при закрытии», но перечисляет только кнопки топбара
  (Импорт/Модели/Проекты/Журнал/overflow) и «Журнал» дока/статус-строки. Для `Prompt`/`Param`/`Aspect`/`Voice`/`VoiceClone`
  (открываются из дока и чипов), а также `Models`, открытого кнопкой «Другая модель» карточки ошибки, триггер не назван.
  Критерий 10 тестирует только перечисленные — формально проходит, но поведение модели неполно. Дописать «иначе фокус
  остаётся на корне/последнем триггере» либо расширить список.

### R4-Z-N-6 — Мелкие расхождения перечней

- **Severity:** Minor
- **Scope:** §10:946 (в §6.1 enum 17 значений), W12:1644 (`exportProject(id): Pair<String, ByteArray>`), W2:1029/1250 (`MediaProjectSheet.kt` без изменений)
- **Guidance:** Три точечных расхождения: (а) «для 16 поверхностей» в §10 против 17 значений `MediaOverlay` (§6.1:402-404);
  (б) W12 ссылается на `exportProject(id): Pair<String, ByteArray>`, фактическая сигнатура
  `MediaStudioViewModel.kt:1198` — nullable `Pair<String, ByteArray>?`, `exportProjectToDevice` обязан обработать `null`
  (проект удалён) через §8-ошибку; (в) в Target Scope W2:1029 остался `MediaProjectSheet.kt`, хотя после R3-I-N-5 единственное
  упоминание в W2 — «логика/состояние — W7», реальной правки нет — убрать файл из W2, чтобы allowlist совпадал с текстом.

## Вердикт

**НЕ ACCEPT.** Блокеров нет; раунд 3 закрыт на 14/16 (2 частично: §1 не обновлён, §6.4/критерий 13 не обновлены).
В v4 появились 5 новых Major (W10 без файлов шитов/диалогов для критерия 10; `isTextFieldFocused` — инверсия W6→W10
и неучтённые prompt-поля; §6.4/критерий 13 vs W12 по `isFileOpRunning`; инвариант 1 vs локальные `limitDialog`/`projectDialog`;
§1 vs план по `ChatScreen.kt`/`media/MediaModels.kt`) и 6 Minor. Все лечатся точечными правками текста без смены архитектуры.
