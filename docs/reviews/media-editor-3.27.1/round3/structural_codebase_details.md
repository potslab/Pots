# EGM Goldfish Review — раунд 3: structural + codebase_details

- **Дата:** 2026-12-29
- **Раунд:** 3
- **Роли:** structural, codebase_details
- **Документ:** `docs/designs/media-editor-ux-3.27.1.md` (ревизия v3, 1707 строк)
- **Репозиторий:** `/run/media/al/ARCHIVE/code/pusi/apps/pots-3271-egm`, ветка `feat/3.27.1-egm`
- **Вход:** `resolve_v2.md`, `round2/structural_codebase_details.md`, `round2/implementation_readiness.md`
- **Проверено:** 24 находки раунда 2 (15 из `implementation_readiness`, 9 из `structural`+`codebase_details`), ~15 утверждений о коде (`MediaModels.kt`, `media/MediaErrors.kt`, `media/MediaProject.kt`, `MediaStudioViewModel.kt`, `MediaStudioScreenFull.kt`, `MediaProjectSheet.kt`, `MediaDrawMode.kt`, `MediaTextPanel.kt`, `ChatScreen.kt`, `MediaStudioProjectWiringTest.kt`, `composeApp/build.gradle.kts`, `gradle/libs.versions.toml`).

## 1. Проверка закрытия находок раунда 2

| ID R2 | Severity | Закрыта в v3 | Доказательство v3 (раздел/строки) |
|---|---|---|---|
| R2-I-B-1 | Blocker | да | §6.2:495–499 (`modelDisplayName(id)`, словарь аббревиатур), §6.6:655–662 (`filterModels` по `id`/`modelDisplayName`/`note`/`task`; вторая строка `note ?: task ?: unit`), W6:1352–1368, §9 п.4/6:844–862. Поля `MediaModel.unit/note/task` и `audioFlowModels` подтверждены (`MediaModels.kt:95–130`, `media/MediaModels.kt`) |
| R2-I-M-1 | Major | да | W0:1060–1079 (`MediaIcons.kt`, `ImageVector.Builder`, паттерн `EraserIcon` `MediaDrawMode.kt:384–422`), `material-icons-extended` подтверждён (`composeApp/build.gradle.kts:109`), fallback-ветка удалена, добавлены `MediaIconsTest` и «Приёмка» |
| R2-I-M-2 | Major | да | §6.4:575–609 (`ActiveGeneration`, `MediaGenerationErrorUi`, `isFileOpRunning`, `fileOpError`, `dismissGenerationError`, `clearFileOpError`), W4:1291–1300, W12:1605–1623; «или локальный remember» удалены |
| R2-I-M-3 | Major | да | §6.1:397, §6.3:516–519,533–543 (`beginTextEdit`/`finishTextEdit(keep)`, `UndoEntry`, `DeletedInfo`, `txnDepth`/`closeOpenTransaction`), W2:1183–1214. Устаревшие `endTextEdit`/`closeTextEdit(`/`commitUndoGroup` в документе отсутствуют (найдено только UI-обёртка `closeTextEditor`, W3:1256) |
| R2-I-M-4 | Major | да | §6.1:388–393, W1:1086–1092 (`MediaOverlayStackSaver.kt`, `listSaver`, формат `name\|arg`, `.take(2)`, `MediaOverlayStackSaverTest`) |
| R2-I-M-5 | Major | да | «Тестовый харнесс VM»:1041–1056 (фикстура `MediaStudioVmFixture` из `MediaStudioProjectWiringTest.kt:60–90`, `StandardTestDispatcher`/`setMain`, временный `user.home`, `OfflineMediaProvider`, `MediaStudioViewModel(..., enhancer = { it })`). Фикстура сверена: `MediaStudioProjectWiringTest.kt:58–90` |
| R2-I-M-6 | Major | да | «Target Scope и порядок работ»:1012–1039 (14 пакетов W0–W13, создать/изменить, тесты, зависимости, этапы A–D) |
| R2-I-M-7 | Major | да | §6.2:486–488 (`BoxWithConstraints.maxWidth`), W4:1281–1282, W9:1485–1506, критерии 4/9:841–880 (`requiredSize`, `*Content`); `LocalConfiguration` остался только в отрицаниях |
| R2-I-N-1 | Minor | да | §9 п.14:907–908, дубль `MediaOverlayStack.kt` убран |
| R2-I-N-2 | Minor | да | §9 п.16:916–921 (правило `handCursor`+исключения, один тест `MediaUndoShortcutTest`), W10:1551–1555 |
| R2-I-N-3 | Minor | да (с остатком) | §6.3:557–567, W11:1574–1592 (`autoPlacePosition(IntSize, Int, IntSize, Offset)`, `setCanvasViewport`). Остаток: в таблице Target Scope (W11:1027) всё ещё «создать `MediaCanvasGeometry.kt` (или в `MediaStudioModels.kt`)» — см. R3-S-N-2 |
| R2-I-N-4 | Minor | да | §6.7:680–685, W6:1372–1381 — только `AlertDialog`, состояние `limitDialog` |
| R2-I-N-5 | Minor | да | §6.4:605–606, W7:1401–1402, W12:1618–1619; `mediaErrorInfo(cause): MediaErrorInfo` (`media/MediaErrors.kt:41`), `mediaStorageError(): MediaErrorInfo` (`:82`) подтверждены |
| R2-I-N-6 | Minor | да | §9 п.2:827–829 (штрих/стирание = 1 запись), §9 п.3:835–840 и W3:1271–1274 (`MediaTextEditViewModelTest`, откат полей при `finishTextEdit(false)`) |
| R2-I-N-7 | Minor | да | §6.1:448–451, W1:1125–1131 (2-арг `ModalBottomSheetProperties`, deprecation только у 1-арг) |
| R2-S-M-1 | Major | да | `W14` в документе не встречается (0 совпадений); §6.9:748, §8:802, §11:975,978 ссылаются на W13/W0 |
| R2-S-M-2 | Major | да | §5 S1:335–337: коммит — ✓/фон/другой слой/Back/Escape; × — откат; согласовано с §6.3:516–519, §6.6:673–674, §9.3:835–840 |
| R2-S-M-3 | Major | да | §6.1:419–442: полный набор правил (глубина 2, `[Export, CanvasPrompt]`, `push(x)` при `CanvasPrompt` → `[x]`, `push(TextEditor)` при модальном → no-op); W1:1155–1158 покрывает все кейсы |
| R2-S-M-4 | Major | да | §3.7:264–276 (21 литерал, 8 файлов: `DRAW_COLORS` 5 `MediaDrawMode.kt:58–63`, `TextInkColors` 3 `MediaTextPanel.kt:62`, scrim, экспорт, шахматка, `EraserIcon` 3, кноб), §6.9:735–744, §9.15:910–915 (21/8); `DRAW_COLORS`/`TextInkColors`/`EraserIcon` подтверждены кодом |
| R2-S-N-1 | Minor | да | `ChatScreen.kt:1269` (строки 61, 78, 302), `MediaProjectSheet.kt:65,68` (строки 175–176) сверены с кодом |
| R2-S-N-2 | Minor | да | `onSelect` указан `:558-568` (строки 134, 260, 305) — диапазон точен, начало :558 |
| R2-S-N-3 | Minor | да | §3.4:175–176 «+» `:65`, «×» `:68` |
| R2-S-N-4 | Minor | да | W0:1076–1079 (тесты + приёмка) |
| R2-S-N-5 | Minor | **частично** | §6.9/§8/§11 на W13/W0; трассировка:1663 добавлена строка `§0/§9 (иконки) → W0, W13`. Но W13:1651 по-прежнему «по W0–W12» (сам W13 не входит), а строки UX-03/08/17/18 в трассировке W0 не упоминают |

**Итог по раунду 2:** закрыто 23 из 24; частично — 1 Minor (`R2-S-N-5`). Незакрытых Blocker/Major раунда 2 нет.

## 2. Проверка фактов v3 против кода

| Утверждение v3 | file:line (факт) | Итог |
|---|---|---|
| `MediaModel`: `id, kind, unit, note, task` (нет `name`/`provider`) | `media/MediaModels.kt:95–130` (`unit: String?`, `note: String?`, `task: String?`) | Подтверждено |
| `audioFlowModels` — существующее деление аудио | `media/MediaModels.kt` (импортируется `MediaStudioViewModel.kt:50`, `MediaStudioScreenFull.kt:64`) | Подтверждено |
| `mediaErrorInfo(cause): MediaErrorInfo` `:41`, `mediaStorageError(): MediaErrorInfo` `:82` | `media/MediaErrors.kt:41`, `:82` | Подтверждено точно |
| `MediaProjectStore` (`media/MediaProject.kt:250-420`): `save(id, project): Boolean`, `load(id): MediaProject?`, `list(): List<MediaProject>`, `delete(id): Boolean` | `media/MediaProject.kt:260–305` (файл 305 строк); `save(id: String, project: MediaProjectFile): Boolean` `:268`, `load(id): MediaProjectFile?` `:274`, `list(): List<MediaProjectMeta>` `:281`, `delete(id): Boolean` `:292` | **Типы неверны, диапазон строк выходит за файл** (R3-C-M-1) |
| `mediaProjectId()` / «существующая функция генерации id в `MediaProject.kt`» (W7:1409–1411) | В `MediaProject.kt` функции нет; id генерируются `Uuid.random().toString()` в VM (`:1150`, `:1218`) | **Non-existent reference** (R3-C-N-1) |
| `viewModel.paramsOf(mode, audioFlow)` / `viewModel.currentParams` (W6:1364–1366) | Нет; есть `val params: StateFlow<Map<String, String>>` (`MediaStudioViewModel.kt:264`) и `fun resetParams()` (`:268`) | **Non-existent helpers, «или»** (R3-C-N-2) |
| `MediaStudioViewModel`: `repeat` :653, `placeOnCanvas` :736, `isGenerationBusy` :758, `setDraft` :1036, `saveProjectNow` :1148, `openProject` :1162, `newProject` :1175, `deleteProject` :1189, `importProject` :1210, `addElement` :1240, `select` :1315, `applyAction` :1416, `importFromGallery` :1587, `addEditedAudioElement` :1610 | все строки совпали | Подтверждено |
| `newProject()` сохраняет текущий через `saveProjectNow()` и очищает | `MediaStudioViewModel.kt:1175–1187` | Подтверждено |
| `MediaDrawMode.kt`: `DRAW_COLORS` 5 (`:59-63`), `EraserIcon` (`:394,408,417`) | `DRAW_COLORS` объявлен `:58`, литералы 59–63; `EraserIcon` `:384`, `Color.Black` :394,408,417 | Подтверждено (старт палитры :58, не :59 — косметика) |
| `MediaTextPanel.kt`: `TextInkColors` `:62`, `FocusRequester` `:37,89,94` | `:62` (`3` цвета), `:37` import, `:89` remember; `leave` `:95` | Подтверждено |
| `MediaProjectSheet.kt`: «Проекты» `:63`, «+» `:65`, «×» `:68`, `LazyColumn(height(280.dp))` `:92` | `:63`, `:65` (`IconButton(onNewProject)`), `:68` (`IconButton(onDismiss)`), `:92` | Подтверждено точно |
| `ChatScreen.kt:1269` (`Column(fillMaxSize)`), `isMediaOpen` `:1001`, вес студии `:1425-1427` | `:1269`, `:1001` (`var isMediaOpen by rememberSaveable`), `:1425–1427` | Подтверждено |
| `MediaStudioScreenFull.kt`: `closeTextEditor` `:230-254`, `onTapBackground` `:547-552`, `onSelect` `:558` | `:230` (`val closeTextEditor: (Boolean) -> Unit`), `:547`, `:558` | Подтверждено |
| `composeApp/build.gradle.kts:109` `material-icons-extended`; `libs.versions.toml:14-15` (`1.12.2`, `1.10.0-alpha05`) | `build.gradle.kts:109`, `libs.versions.toml:14–15` | Подтверждено |
| `MediaStudioProjectWiringTest.kt:60-90` — фикстура VM | `:58–90` (`setMain`, временный `user.home`, `newViewModel()` :71–83) | Подтверждено |

## 3. Новые находки раунда 3

| ID | Severity | § | Суть | Доказательство | Требование |
|---|---|---|---|---|---|
| R3-S-M-1 | Major | Шапка:3,11–12 | Метаданные ревизии не обновлены под v3: строка 3 — «**Статус:** v2 (дизайн-документ после раунда 1…)», история ревизий заканчивается v2 («v2 — закрыты находки раунда 1»). Документ — ревизия v3 (`resolve_v2.md`: v2 → v3), шапка противоречит фактическому состоянию и не упоминает раунд 2/`resolve_v2.md` | Строки 3, 11–12; `resolve_v2.md:1–4` | Обновить шапку: «Статус: v3», история — «v3 — закрыты находки раунда 2 (`resolve_v2.md`)»; дата/HEAD освежить при необходимости |
| R3-C-M-1 | Major | W7:1398–1402,1406–1413; §6.5:628–637 | Типы `MediaProjectStore` указаны неверно: `load(id): MediaProject?`, `list(): List<MediaProject>`, `existing: List<MediaProject>` — типа `MediaProject` в коде нет; фактически `MediaProjectFile?` (`:274`) и `List<MediaProjectMeta>` (`:281`). Диапазон `media/MediaProject.kt:250-420` невалиден — файл 305 строк, класс занимает `:260–305`. `renameProject`/`uniqueCopyName` и тесты, написанные по этим сигнатурам, не скомпилируются | `media/MediaProject.kt:154` (`MediaProjectFile`), `:247` (`MediaProjectMeta`), `:260–305` | Заменить типы на `MediaProjectFile`/`MediaProjectMeta`, диапазон на `:260–305` |
| R3-C-M-2 | Major | W1:1137–1144; §6.1:467–469; §6.6:669–671; §6.9:741–742 | Сигнатура `MediaFullScreenOverlay(onDismiss, dismissOnTap = false, content)` не имеет параметра прозрачности scrim, но тот же раздел требует для лайтбокса scrim 0.92 при захардкоженном `Color.Black.copy(alpha = 0.55f)` в `Box`. Редакторы (0.55) и лайтбокс (0.92) через одну сигнатуру не реализуются; §6.9 ссылается на «те же константы/allowlist», которых в плане нет | W1:1137–1140 (`Box(...background(Color.Black.copy(alpha = 0.55f)))`, при этом :1143–1144 «лайтбокс — dismissOnTap = true, scrim 0.92»); §6.6:669 «scrim 0.55–0.92» | Добавить параметр `scrimAlpha: Float = 0.55f` (лайтбокс — `0.92f`) либо две константы `OVERLAY_SCRIM = 0.55f`/`LIGHTBOX_SCRIM = 0.92f`, зафиксированные в §6.9/критерии 15 |
| R3-C-N-1 | Minor | W7:1409–1411 | `duplicateProject` ссылается на `mediaProjectId()` / «существующую функцию генерации id в `MediaProject.kt`» — такой функции нет; id генерируется в VM через `Uuid.random().toString()` (`saveProjectNow` :1150, `importProject` :1218) | `media/MediaProject.kt` (0 совпадений `mediaProjectId`); `MediaStudioViewModel.kt:1150,1218` | Заменить на `Uuid.random().toString()` (как в `saveProjectNow`/`importProject`) |
| R3-C-N-2 | Minor | W6:1364–1366 | `hadParams = viewModel.paramsOf(mode, audioFlow).isNotEmpty()` «(или `viewModel.currentParams.isNotEmpty()`)» — обоих членов VM не существует; есть `viewModel.params: StateFlow<Map<String, String>>` (`:264`). Остаточное «или» + несуществующие имена; критерий 6:860–861 уже задаёт `params.isNotEmpty()` | `MediaStudioViewModel.kt:264,268`; поиск `paramsOf`/`currentParams` — 0 | Зафиксировать одно выражение: `val hadParams = viewModel.params.value.isNotEmpty()` до вызова `select*` |
| R3-C-N-3 | Minor | §6.9:735–742; §9.15:910–914 | Учёт литералов: allowlist заявлен как «21 литерал в 8 файлах», но в него же добавлен новый `MediaFullScreenOverlay.kt` (scrim). После W1 grep-счётчик станет 22+/9, а критерий 15 требует проверку по allowlist «21 в 8» — базовая величина и целевая не разведены | Строки 735–742, 910–914 | Указать явно: «до изменений 21/8; после W1 допустимо 22/9 за счёт `MediaFullScreenOverlay.kt` (scrim)» |
| R3-S-N-1 | Minor | §9.14:907–908 vs W13:1651–1654 | Список Key Files в критерии 14 (`MediaOverlayStack.kt`, `MediaFullScreenOverlay.kt`, `MediaIcons.kt`, `MediaUndo.kt`) не совпадает с W13 (добавить также `MediaOverlayStackSaver.kt`, `MediaCanvasGeometry.kt` — 6 файлов) | Строки 907–908; 1652–1654 | Синхронизировать перечень Key Files в критерии 14 с W13 |
| R3-S-N-2 | Minor | Target Scope W11:1027 | Остаточное «или» в пути файла: «создать `MediaCanvasGeometry.kt` (или в `MediaStudioModels.kt`)» — вопреки `resolve_v2` (файл `MediaCanvasGeometry.kt`) и правилу «каждый путь — Create/Modify/Delete»; W11:1574 создаёт именно `MediaCanvasGeometry.kt` | Строки 1027, 1574 | Убрать альтернативу из Target Scope: «создать `MediaCanvasGeometry.kt`» |
| R3-S-N-3 | Minor | §6.2:480–483 | Арифметика ёмкости капсулы на 320dp: «при Потсике 72dp и трёх кнопках 44dp + overflow 44dp + чип модели (max width 140dp) капсула помещается» — 72 + 4×44 + 140 = 388 > 320. Чип модели по §3.2:115–116 живёт во втором ряду (скролле), а не в капсуле; без чипа 72 + 176 = 248 ≤ 320 | Строки 480–483; §3.2:115–117 | Убрать чип из расчёта ёмкости капсулы (или явно указать, что он во втором ряду) |

## 4. Вердикт

**НЕ ACCEPT.** Незакрытых находок раунда 2 уровня Blocker/Major нет (закрыто 23/24, один Minor `R2-S-N-5` частично). Однако в v3 есть **3 новых Major**:
- `R3-S-M-1` — шапка документа всё ещё объявляет «Статус: v2» и историю без v3/раунда 2;
- `R3-C-M-1` — W7 ссылается на несуществующий тип `MediaProject` в сигнатурах `MediaProjectStore` (`MediaProjectFile`/`MediaProjectMeta`) и невалидный диапазон `MediaProject.kt:250-420` (файл 305 строк);
- `R3-C-M-2` — сигнатура `MediaFullScreenOverlay` не позволяет задать scrim 0.92 для лайтбокса (`0.55f` захардкожен, параметра нет).

Плюс 6 новых Minor (`R3-C-N-1` `mediaProjectId()` не существует; `R3-C-N-2` `paramsOf`/`currentParams` не существуют + «или»; `R3-C-N-3` счётчик allowlist 21/8 vs новый scrim; `R3-S-N-1` Key Files в критерии 14; `R3-S-N-2` остаток «или» в пути W11; `R3-S-N-3` арифметика ёмкости капсулы). Итого: 0 Blocker, 3 Major, 6 Minor новых.
