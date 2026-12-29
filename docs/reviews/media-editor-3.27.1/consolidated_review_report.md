# Pots 3.27.1 — консолидированный отчёт EGM-ревью медиа-редактора

- **Дата:** 2026-12-29
- **Карточка:** `t_0cf93570` (EGM-аудит UX/UI медиа-редактора, план исправлений для Kodi)
- **Документ:** `docs/designs/media-editor-ux-3.27.1.md` — **v7** (1860 строк, 2026-12-29;
  v6 после 5 раундов EGM + точечные правки по ревью Linus — `resolve_v6.md`)
- **Ветка/worktree:** `feat/3.27.1-egm`, `/run/media/al/ARCHIVE/code/pusi/apps/pots-3271-egm`,
  HEAD `5a7c89dcdc03` (merge `t_6d2bf09f` + `t_869c0cf9`; код приложения не менялся)
- **Эталон UX:** `docs/design/media-expansion/pots-media-ux-spec.md` (v4, 2026-11-13)
- **Протокол:** EGM Goldfish, линзы `zoom_out+comprehension`, `design_critic+style`,
  `structural+codebase_details`, `implementation_readiness`; по 2 свежих subagent на раунд
  (`delegate_task`), отчёты — `round1/`…`round5/`, карты закрытия — `resolve_v1.md`…`resolve_v5.md`.

## 1. Сходимость и статус ревью

| Раунд | Линзы | Blocker | Major | Minor | Отчёт |
|---|---|---|---|---|---|
| R1 | zoom_out + comprehension / design_critic + style | 2 | 21 | 18 | `round1/*.md` |
| R2 | structural + codebase_details / implementation_readiness | 1 | 11 | 12 | `round2/*.md` |
| R3 | structural + codebase_details / implementation_readiness | 0 | 7 | 12 | `round3/*.md` |
| R4 | zoom_out + comprehension / design_critic + style | 0 | 10 | 12 | `round4/*.md` |
| R5 | structural + codebase_details / implementation_readiness | 0 | 7 | 13 | `round5/*.md` |

- **Все находки раундов 1–5 закрыты** в v2…v6 и зафиксированы в `resolve_v1.md`…`resolve_v5.md`
  (либо переведены в осознанное решение: OQ-10 — zip «с медиа» вынесен из 3.27.1).
  Остаточные дефекты, найденные ревью Linus (раунд 1, docs-only), закрыты в v7 —
  `resolve_v6.md`: §6.5 `newProject()` под единое правило сохранения, критерий 14 без zip,
  выбор единственных вариантов (иконки `KeyboardDoubleArrowUp/Down`, `fileOpDone`,
  `weight(1f, fill = false)`), числа сходимости в `resolve_v5.md`.
- **Blocker'ы не воспроизводились после R2** (R2-I-B-1 `MediaModel.name/provider` → чистая
  `modelDisplayName(id)`, §6.2/W6).
- **Лимит протокола — 5 раундов — достигнут.** Раунд 5 дал 0 Blocker и 7 Major; все 7
  закрыты в v6 (остатки — в v7), но **6-й раунд для подтверждения «2 последовательных
  чистых раундов» не проводился**. По условиям карточки это требует решения владельца:
  - **рекомендация Archi:** принять v7 как достаточный — все находки закрыты, правки
    точечные и проверены по коду; либо (по желанию) одним внеочередным раундом
    подтвердить чистоту v7 перед передачей плана Kodi.
- **Reviewer status:** ревью Linus (раунд 1, линза `artifact`, docs-only) — `request_changes`
  29.12.2026 (1 остаток Major + 3 Minor); дефекты закрыты в v7 (`resolve_v6.md`), запрошено
  повторное ревью; ветка локальная, push не выполнялся.
- **Ограничения проверки:** приложение не запускалось, скриншоты не снимались (статический
  аудит по коду и Compose-тестам); визуальные факты (светлая тема, контраст, реальные
  жесты на Android) помечены в документе как требующие офлайн-проверки Kodi/Linus.

## 2. Приоритизированный план исправлений для Kodi

Полная спецификация — `docs/designs/media-editor-ux-3.27.1.md`, раздел
`## Detailed Implementation Plan`, пакеты **W0–W13** с файлами, сигнатурами и тестами;
критерии приёмки — §9 (1–17). Трассировка «находка → исправление» — через `resolve_v*.md`
и таблицы в §9 плана.

### P0 — блокеры удобства/стабильности (без них релиз 3.27.1 не закрывать)

| # | Исправление | Пакеты | Ключевые файлы/символы | Критерии | Находки-источники |
|---|---|---|---|---|---|
| P0-1 | Единый стек оверлеев `MediaOverlayStack` (17 значений), `PlatformBackHandler`/Escape, `MediaFullScreenOverlay`, `MediaProjectSheet` → `ModalBottomSheet` | W1, W2 | `MediaOverlayStack.kt`, `MediaOverlayStackSaver.kt`, `MediaFullScreenOverlay.kt`, `MediaStudioScreenFull.kt` | 1, 2, 3 | R1-B-1, R1-M-6, R2-S-M-*, R4-Z-M-4 |
| P0-2 | Текст: тап по фону = отмена без коммита; `✓` = `closeTextEditor(true)`; пустой слой не создаётся; выделение снимается при `Delete` | W3 | `MediaStudioScreenFull.kt:230,547-550`, `MediaTextPanel.kt`, `MediaStudioViewModel.applyAction` | 3 | R1-B-1, R2-I-M-* |
| P0-3 | Undo/redo: снимки `List<CanvasLayer>` (30), транзакции `beginTransform/endTransform`, `beginTextEdit/finishTextEdit`, `beginErase/endErase`; генерация слой НЕ пушит undo (правило в инварианте 3) | W2 | `MediaUndo.kt`, `MediaStudioViewModel.kt`, `MediaCanvas.kt`, `MediaDock.kt` (кнопки 44dp) | 4 | R1-B-2, R1-M-4, R2-S-M-* |
| P0-4 | Генерация: статус-строка `ActiveGeneration` («Идёт генерация: <модель>»), карточка ошибки `MediaGenerationErrorUi` с миниатюрой промпта, «Повторить»/«Другая модель»/«Скрыть», лимит промпта (`limitDialog` + `limitDialogSeenPrompt`) | W4, W6 | `MediaStudioTopBar.kt`, `MediaDock.kt`, `MediaCanvas.kt`, `MediaStudioScreenFull.kt`, `MediaModelSheet.kt`, `MediaModels.kt` (`modelDisplayName`) | 4, 5, 6, 13 | R1-M-1, R2-I-B-1, R4-DC-M-5, R4-Z-N-2 |
| P0-5 | Проекты: `activeProjectId`, автосохранение в файл открытого проекта, «Сохранить копию» (`saveProjectNow`, новая запись активна), `duplicateProject(id)`, переименование/удаление с подтверждением, `newProject`-правило, миниатюра (`projectCovers`), ошибка неизвестной версии (`UnsupportedVersion` → «Формат не поддерживается»), `MediaProjectSheet` на `ModalBottomSheet` | W7 | `MediaStudioViewModel.kt:1148-1218` (+ `activeProjectId`, `projectCovers`, `duplicateProject`, `renameProject`), `MediaProjectSheet.kt`, `MediaStudioScreenFull.kt:909-938` | 7, 8 | R1-M-2, R1-M-3, R2-I-M-*, R4-DC-M-3, R4-DC-M-4, R4-DC-N-4, R5-SC-M-1, R5-I-M2, R5-I-M6 |
| P0-6 | Порядок слоёв и тулбар: «Выше/Ниже» — шаг ±1 (`movedBy`), «Наверх/Вниз» в overflow `layerToolbarActions` (`MediaCanvas.kt:885-936`); действия 44/48dp не ломают `t_869c0cf9` | W5 | `MediaStudioModels.kt`, `MediaStudioViewModel.applyAction` (`:1416-1433`), `MediaCanvas.kt` | 9 | R1-M-*, R5-I-M3 |
| P0-7 | Аудио-слой на канвасе: карточка с плеером/длительностью/громкостью, transform отключён | W8 | `MediaCanvas.kt`, `MediaStudioScreenFull.kt` | 11 | R2-*, R3-* |
| P0-8 | Размещение новых слоёв в видимой области: `MediaCanvasGeometry.kt` (`autoPlacePosition`, `layerSizePx`, `CanvasFrame`), `setCanvasViewport`, оба пути вставки (`addElement`, `importFromGallery`), `importProject` сохраняет координаты | W11 | `MediaStudioViewModel.kt` (`:1240-1256`, `:1587-1599`), `MediaStudioScreenFull.kt:204,209` | 12 | R1-M-3, R5-I-M4 |
| P0-9 | Файловые операции: `isFileOpRunning`/`fileOpError` только для suspend-записи на устройство, ошибки `mediaErrorInfo`/`mediaStorageError` по §8, seam `fileSaver` в конструкторе VM для тестов | W12 | `MediaStudioViewModel.kt` ctor (`:137-156`), `exportProjectToDevice`/`exportActiveProjectToDevice`, `MediaErrors.kt:41,82` | 13 | R4-Z-M-3, R5-I-M5 |

### P1 — доступность, адаптивность, тема, единообразие

| # | Исправление | Пакеты | Файлы | Критерии | Находки |
|---|---|---|---|---|---|
| P1-1 | 44 dp хит-боксы всех иконок-кнопок (капсула, док, закрытия, строки), `handCursor()` на desktop, `contentDescription`, `Role.*`, `stateDescription`, фокус/возврат фокуса, `isTextFieldFocused` (один `MutableState` в `MediaStudioScreenFull`), `paneTitle`, `heading()` | W10 (+W1 колбэки) | `MediaStudioScreenFull.kt`, `MediaStudioTopBar.kt`, `MediaDock.kt`, `MediaLayersPanel.kt`, `MediaProjectSheet.kt`, все шиты/диалоги | 10 | R1-M-8, R1-DC-*, R4-Z-M-2, R4-Z-N-4, R4-Z-N-5, R5-I-m2..m4 |
| P1-2 | Адаптивность: брейкпоинты ≥600 / 420–599 / <420 dp, ёмкость капсулы 320dp (72 + 3×44 + overflow), матрица «ширина → видимые кнопки» | W4 | `MediaStudioTopBar.kt`, `MediaStudioScreenFull.kt` | 4 | R1-M-7 |
| P1-3 | Тема: убрать хардкод-цвета (кноб `MediaLayersPanel.kt:525`, scrim → `MediaFullScreenOverlay(scrimAlpha=0.55f)`), allowlist §6.9 (база 21 литерал в 8 файлах → те же категории), проверка светлой/тёмной темы | W9, W13 | `MediaDrawMode.kt:58-64`, `MediaTextPanel.kt:62`, `MediaFullScreenOverlay.kt` | 14, 15 | R1-M-9, R4-Z-N-1, R5-SC-* |
| P1-4 | Иконки: `MediaIcons.kt` (7 иконок из §9, `MediaRedoIcon`, `MediaRecenterIcon`), исключения для существующих Material, `MediaIconsTest` | W0 | `MediaIcons.kt`, `MediaStudioTopBar.kt`, `MediaCanvas.kt`, `MediaDock.kt`, `MediaProjectSheet.kt` | 16 | R2-I-*, R4-DC-N-3 |
| P1-5 | Шиты параметров/аспекта/голоса/клон/промпта на единый стек и 44 dp, `MediaParamSheet`/`MediaAspectRatioSheet`/`MediaVoiceSheet`/`MediaVoiceCloneSheet` в W1; `MediaPromptSheet.kt:82-90` — только `Ctrl+Enter` | W1, W6, W10 | `MediaPromptSheet.kt`, `MediaParamSheet.kt`, `MediaAspectRatioSheet.kt`, `MediaVoiceSheet.kt`, `MediaVoiceCloneSheet.kt` | 1, 10, 17 | R4-Z-M-1, R4-Z-N-3, R5-SC-N-4 |
| P1-6 | Заголовки/уровни шитов и диалогов, `Semantics`, `testTag`-ы для UI-тестов, `AlertDialog` для подтверждений (`ProjectDialog`, `limitDialog` — явные исключения инварианта 1) | W6, W7, W10 | `MediaStudioScreenFull.kt`, `MediaProjectSheet.kt`, `MediaExportDialog.kt`, `MediaCanvasPromptDialog.kt` | 1, 10 | R4-Z-M-4, R5-I-m1..m6 |

### P2 — документация, полировка, отложенное

| # | Что | Пакеты | Файлы | Критерии |
|---|---|---|---|---|
| P2-1 | `docs/features/media-studio.md`: recenter (двойной тап + кнопка %), стек оверлеев/Back, undo/redo, проекты, статус генерации, карточка ошибки, 44 dp, Key Files (`MediaOverlayStack.kt`, `MediaOverlayStackSaver.kt`, `MediaFullScreenOverlay.kt`, `MediaIcons.kt`, `MediaUndo.kt`, `MediaCanvasGeometry.kt`), Last verified | W13 | `docs/features/media-studio.md` | 17 |
| P2-2 | Пустые состояния (канвас, слои, поиск моделей), `MediaHistorySheet` 44dp, плееры/лайтбокс, `MediaExportDialog` шахматка | W9, W10 | `MediaStudioScreenFull.kt`, `MediaLayersPanel.kt`, `MediaModelSheet.kt`, `MediaHistorySheet.kt`, `MediaCanvas.kt` | 5, 10 |
| P2-3 | Мелкое: склонение длительности, «N активных» не вводить, `MediaDock` лимит-счётчик, иконки overflow «Наверх/Вниз» (`KeyboardDoubleArrowUp/Down` из списков исключений) | W4, W6, W10 | — | 4, 6 |
| P2-4 | **Вне 3.27.1 (OQ-10):** zip «со связанными медиа» для проектов — нет multiplatform-zip в commonMain | — | — | OQ-10 |

## 3. Тесты (обязательные для приёмки)

- **commonTest:** `MediaOverlayStackTest`, `MediaUndoHistoryTest`, `MediaIconPathsTest`/
  `MediaIconsTest`, `MediaModelLabelTest`, `MediaStudioPlacementTest` (чистые функции
  `autoPlacePosition`/`layerSizePx`), `MediaLayerActionsTest` (`movedBy`), `uniqueCopyName`.
- **desktopTest (Compose):** `MediaStudioTopBarUiTest`, `MediaDockUiTest`,
  `MediaLayersPanelUiTest`, `MediaTextSelectionUiTest`, `MediaStudioUndoUiTest`,
  `MediaStudioProjectsViewModelTest`, `MediaProjectSheetUiTest`,
  `MediaModelSheetUiTest`, `MediaPromptLimitUiTest`, `MediaStudioPlacementViewModelTest`,
  `MediaStudioProjectIsolationWiringTest`, `MediaTextEditViewModelTest`,
  `MediaGenerationStateViewModelTest`, `MediaProjectFileOpsUiTest`,
  `MediaOverlayBackTest` (Escape/Back), обновить `MediaCanvasToolbarUiTest`,
  `MediaCanvasToolbarGeometryTest`, `MediaStudioProjectWiringTest`.
- **Команды проверки:** `./gradlew :composeApp:desktopTest --tests '*Media*'`,
  `./gradlew spotlessCheck`, `./gradlew :androidApp:assembleFossDebug`,
  `./gradlew :composeApp:compileKotlinDesktop`.

## 4. Критерии приёмки 3.27.1 (сводно из §9 дизайн-документа)

1. Один источник модальных поверхностей — `MediaOverlayStack` (17 значений), Back/Escape
   закрывает верхний оверлей; `limitDialog`/`projectDialog`/`isTextFieldFocused` — явные
   исключения (§7 инв. 1), внутренний `PlatformBackHandler` в `MediaFullScreenOverlay`
   потребляет событие (§7 инв. 2).
2. `MediaProjectSheet` — `ModalBottomSheet`; высота студии не меняется при открытии.
3. Текст: тап по фону = отмена без коммита, `✓` = `closeTextEditor(true)`, пустой не
   создаётся, удаление снимает выделение.
4. Топбар/док: брейкпоинты и ёмкость капсулы, «Идёт генерация: <модель>»,
   `stateDescription` единого регистра.
5. Пустые состояния с подсказкой и CTA; счётчик лимита промпта.
6. Лимит промпта: диалог «Текст длиннее лимита выбранной модели» с «Обрезать до лимита»/
   «Оставить текст», однократность по `limitDialogSeenPrompt`.
7. Проекты: миниатюра/плейсхолдер, «Открыт», диалоги, кнопки ≥44 dp; автосохранение в
   файл открытого проекта; `newProject` (именованный — перезапись, `ACTIVE_ID` —
   `saveProjectNow`); `projectCovers`; импорт неизвестной версии → `UnsupportedVersion`
   («Формат не поддерживается»).
8. Строки проектов/истории/моделей — `LazyColumn` + поиск.
9. Порядок слоёв: «Выше/Ниже» на шаг, «Наверх/Вниз» в overflow; число действий тулбара
   не меняется.
10. Доступность: 44 dp, `contentDescription`, `Role.*`, `stateDescription`, фокус и
    возврат фокуса, `isTextFieldFocused`, `paneTitle`, `heading()`.
11. Аудио-слой: карточка с плеером, transform отключён.
12. Размещение: `autoPlacePosition`/`layerSizePx`/`CanvasFrame`, оба пути вставки,
    импорт сохраняет координаты.
13. Файловые операции: `isFileOpRunning`/`fileOpError` только у suspend-записи на
    устройство; ошибки §8; карточка ошибки с миниатюрой промпта (`promptPreview`).
14. Тема: хардкод только по allowlist §6.9; светлая/тёмная проверены офлайн.
15. Allowlist: база 21 литерал / 8 файлов → те же категории; точный список «файл:линия»
    в W13.
16. Иконки: 7 новых + `MediaRedoIcon`/`MediaRecenterIcon`, исключения
    `PlayArrow/OpenInNew/Edit/Delete/Image/Movie/MusicNote/KeyboardDoubleArrowUp/Down`.
17. Документация обновлена, Key Files актуальны.

## 5. Что остаётся за рамками (и почему)

- **OQ-1…OQ-9:** отмена генерации (нет контракта отмены), полная локализация строк
  (composeResources RU/EN), перемещение аудио-карточки, боковая панель слоёв ≥840 dp,
  оптимизация перерисовки канваса/инструментальный FPS, полная миграция 32 SVG-иконок,
  полный focus trap на desktop.
- **OQ-10:** zip «со связанными медиа» — нет multiplatform-zip в commonMain; решение
  владельца — отдельная карточка.
- Визуальные факты и жесты на Android: приложение в этой карточке не запускалось;
  проверка — офлайн Kodi/Linus на устройстве.
- Изменение кода приложения: эта карточка — только дизайн/отчёты; реализация — Kodi
  (отдельная карточка, ссылаться на `docs/designs/media-editor-ux-3.27.1.md` v7 §
  `Detailed Implementation Plan`).

## 6. Открытые вопросы к владельцу

1. **Сходимость при cap 5:** принять v7 как достаточный (рекомендация Archi) или
   заказать один внеочередной раунд подтверждения чистоты v7 перед передачей Kodi?
2. **OQ-10 (zip с медиа):** подтвердить перенос в отдельную карточку после 3.27.1.
3. **OQ-1…OQ-9:** подтвердить/скорректировать объём «вне 3.27.1» (§10 документа).

## 7. Артефакты

- `docs/designs/media-editor-ux-3.27.1.md` (v7, 1860 строк)
- `docs/reviews/media-editor-3.27.1/round1..round5/*.md` (10 отчётов)
- `docs/reviews/media-editor-3.27.1/resolve_v1.md` … `resolve_v6.md` (`resolve_v6.md` — правки по ревью Linus)
- `docs/reviews/media-editor-3.27.1/consolidated_review_report.md` (этот файл)
