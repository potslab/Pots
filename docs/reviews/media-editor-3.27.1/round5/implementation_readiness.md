# EGM Review — implementation_readiness — раунд 5

- **Дата:** 2026-12-29
- **Линза:** implementation_readiness (Pragmatic Tech Lead / zero-decision)
- **Документ:** `docs/designs/media-editor-ux-3.27.1.md` (v5, 1817 строк)
- **Эталон:** `implementation-readiness-standard.md` (Target Scope, Actionable Steps, Test Plan, Zero-Decision Rule)
- **Вход:** `resolve_v4.md`, `round4/zoom_out_comprehension.md`, `round4/design_critic_style.md`, `round3/implementation_readiness.md`
- **Репозиторий:** `/run/media/al/ARCHIVE/code/pusi/apps/pots-3271-egm`, ветка `feat/3.27.1-egm`
- **Режим:** только новые Blocker/Major или незакрытые находки; Minor — реальные пробелы

## 1. Проверка по коду (8 контрольных точек из задания)

| # | Утверждение v5 | Код | Итог |
|---|---|---|---|
| 1 | `MediaProjectStore` API и типы (`save/load/list/delete`, `MediaProjectFile`/`MediaProjectMeta`, `ACTIVE_ID`, `UnsupportedVersion`) — W7 | `media/MediaProject.kt:260-304` (`load` → `MediaProjectFile?`, `list()` → `List<MediaProjectMeta>`, `delete` → `Boolean`), `:247-252` (`MediaProjectMeta(id,name,updatedAtMs,elementCount)` — **без первого элемента/миниатюры**), `:303` `ACTIVE_ID="active"`, `:169-182` `CorruptFile`/`UnsupportedVersion` (detail «Проект создан версией $found схемы…») | подтверждено; миниатюра проекта не имеет источника данных (M2), текст ошибки в §6.5:678 не совпадает с кодом (m8) |
| 2 | `mediaErrorInfo(cause)` / `mediaStorageError()` — §6.4, W7, W12 | `media/MediaErrors.kt:41`, `:82` | подтверждено |
| 3 | `params: StateFlow<Map<String,String>>` (:264), `saveProjectNow` (:1148-1160), `exportProject(id)` nullable (:1198), `exportActiveProject` (:1204), `importProject` `Uuid` (:1218), `viewModelScope.launch` (:711, :1806-1861), `setDraft` (:1036), `repeat` (:653); **`canvasViewport`/`canvasOffset`/`sizePx`/`layerSize` в VM** | всё перечисленное есть, кроме **`canvasViewport`, `canvasOffset`, `sizePx`, `layerSize`** — grep по `ui/media/` = 0; размеры слоёв считает только `canvasLayerBox(layer, frame, measurer, fonts)` (`CanvasRenderer.kt:408`, нужны `Painter`/`TextMeasurer`); `canvasViewport`/`canvasOffset` — локальное состояние `MediaStudioScreenFull.kt:204,209` | API в W11 не существует (M4) |
| 4 | `MediaStudioScreenFull.kt:925,933` — `scope.launch { saveFileToDevice(...) }` | `:921-928` (`exportProject?.let { saveFileToDevice }`), `:931-936` (`exportActiveProject`) | подтверждено; на desktop `saveFileToDevice` открывает `FileKit.openFileSaver` (`Platform.jvm.kt:251-254`) — тест без seam невозможен (M5) |
| 5 | `MediaDock.kt:81` — поле промпта `OutlinedTextField`; `MediaPromptSheet.kt:75` — `OutlinedTextField`, `:82-90` — только Ctrl+Enter, `:65` — `ModalBottomSheet` | совпадает построчно | подтверждено |
| 6 | `MediaStudioProjectWiringTest.kt:60-90` — фикстура `MediaStudioVmFixture` (`StandardTestDispatcher`, `Dispatchers.setMain`, temp `user.home`, `MediaGenerationRepository(OfflineMediaProvider(), scope)`, `MediaHistoryStore`, `MediaStudioViewModel(appSettings,apiKeyProvider,instanceIdProvider,repository,history,enhancer)`) | `:60-90` совпадает; `MediaStudioViewModel` ctor `:137-156`; но `OfflineMediaProvider` — `private class` на `:214`, вне диапазона `:60-90` (m7); в ctor нет seam для `saveFileToDevice` (M5) | подтверждено с оговорками |
| 7 | `composeApp/build.gradle.kts:109` — `compose.material.icons.extended` | `:108` icons.core, `:109` icons.extended; в файле нет ни okio, ни kotlinx-io, ни zip-библиотеки | подтверждено; **zip в commonMain нечем реализовать** (M1) |
| 8 | W5: `LayerToolbarGeometry.layerToolbarActions` — числа действий `t_869c0cf9` | `LayerToolbarGeometry.kt` — только `LayerToolbarMetrics/Layout/Placement`, `layerScreenAabb`, `planLayerToolbar`, `placeLayerToolbar`; `layerToolbarActions(...)` живёт в `MediaCanvas.kt:885` (подписи «Выше/Ниже по слоям» рядом, `:911-914`) | имя/файл неверны, `MediaCanvas.kt` вне Target Scope W5 (M3) |

Дополнительно проверено: `decodeToImageBitmap` (`Platform.kt:118`), `readAppStorageBytes`/`writeAppStorageBytes` (`Platform.kt:59,62`), `OfflineMediaProvider` — `private class` в `MediaStudioProjectWiringTest`, zip в `commonMain`/`iosMain`/`wasmJsMain` отсутствует (есть только `java.util.zip` в `jvmShared/androidMain` и `devicecontrol`).

## 2. Закрытие находок раунда 4

| ID R4 | Severity | Статус в v5 | Доказательство |
|---|---|---|---|
| R4-Z-M-1 | Major | закрыто | Target Scope W10:1089 — все 10 шитов/диалогов в списке |
| R4-Z-M-2 | Major | закрыто | §6.8:743-749 (один `MutableState`, 4 источника), W1:1217, W6:1428-1429, W10:1089 |
| R4-Z-M-3 / R4-DC-M-2 | Major | закрыто | §6.4:609-619, W12:1710-1728, критерий 13:953-955 (остаточное «или» — m1) |
| R4-Z-M-4 / R4-DC-M-1 | Major | закрыто | §7 инв.1:789-797 (17 значений + 3 исключения), W1:1191 `canvasPromptOpen → CanvasPrompt`, W1:1220-1221 |
| R4-Z-M-5 | Major | закрыто | §1:47-53 (оба пути + тесты + docs) |
| R4-DC-M-3 | Major | закрыто с регрессией | §6.5:642-648, W7:1497-1501, критерий 7:915-918 — но появилось противоречие `newProject` (M6) |
| R4-DC-M-4 | Major | закрыто частично | §6.5:632-635, 670-679; W7:1502-1509, 1524 — но без источника данных миниатюры (M2) и без формата/технологии zip (M1) |
| R4-DC-M-5 | Major | закрыто | §6.4:593-608, W12:1702-1709, критерий 13:949-953 |
| R4-DC-N-1…N-4, N-6, R4-Z-N-2…N-4, N-6 | Minor | закрыто | §6.8:724-730, §6.9:770-779, W0/W10, W7 «Сохранить копию»/«Дублировать», W6:1454-1461, W1:1213-1215, §6.4:590/§6.8:727, §10:998, W12:1718, Target Scope W2 без `MediaProjectSheet` |
| R4-DC-N-5 | Minor | **не полностью** | остаточные «или»: §6.4:617, §6.3:572-573, W1:1201-1202, W12:1725-1726, W13:1755 (m1) |
| R4-Z-N-5 | Minor | закрыто | §6.8:735-738 + критерий 10:936-938 (но W10:1635-1636 перечисляет не все триггеры — m3) |

## 3. Новые находки (Blocker/Major)

### M1 — [Major] Zip-бандл проекта (`*.zip` «со связанными медиа») не реализуем в commonMain и не имеет формата

- **Severity:** Major
- **Scope:** §6.5:670-679; W7:1502-1509, 1552-1554; критерий 7:917-919; Target Scope W7:1086; §1:47-53; преамбула:1066-1073
- **Finding:**
  1. `exportProjectBundle(id)`, `exportActiveProjectBundle()`, `importProjectBundle(bytes)` объявлены в `MediaStudioViewModel.kt` (**commonMain**, цели: Android/iOS/desktop/wasmJs). В репозитории нет multiplatform-zip: `java.util.zip` есть только в `jvmShared`/`androidMain`/`devicecontrol`; в `composeApp/build.gradle.kts` и `libs.versions.toml` нет okio/kotlinx-io/компрессии (grep: 0). §1 и Target Scope не разрешают добавлять зависимость и не называют нового файла-кодека. Реализатор обязан сам решить: вводить зависимость (выход за границы §1), писать STORED/deflate-zip руками в commonMain или делать expect/actual. Это дизайн-решение, запрещённое zero-decision правилом.
  2. Формат архива не задан: имена/раскладка записей, где лежит `.potsproj` (корень/`project.json`?), как импорт находит медиа и — главное — как переписываются `MediaProjectElement.localPath` (`media/jobs/<uuid>.png` отправителя, которого на устройстве получателя нет), какие пути назначаются при распаковке «в app-storage», что делать при отсутствии файла в zip («пропускается с §8-ошибкой File» — при этом частично импортированный проект остаётся?). Без переписывания `localPath` импортированные слои битые.
- **Guidance:** зафиксировать (а) технологию zip для commonMain (например, «zip STORED, только эти записи» — тогда описать алгоритм; либо конкретная зависимость и правка `build.gradle.kts` в Target Scope); (б) манифест/раскладку архива; (в) правило переписывания `localPath` (новый каталог `media/imports/<uuid>/…`, обновление JSON до `importProject`); (г) поведение при частичном отсутствии медиа; (д) тест-ожидания критерия 7 (имена записей, валидность zip).

### M2 — [Major] Миниатюра строки проекта не имеет источника данных

- **Severity:** Major
- **Scope:** §6.5:632-635; W7:1524, 1527-1529; критерий 7:919-921; Target Scope W7:1086; преамбула:1069-1070; §1:47-49
- **Finding:** §6.5/W7/критерий 7 требуют в строке проекта миниатюру 48×48.dp — первый элемент (`localPath` → `decodeToImageBitmap` → `Image`, иначе плейсхолдер по режиму). Но `MediaProjectMeta` (`MediaProject.kt:247-252`) содержит только `id/name/updatedAtMs/elementCount`; W7 сохраняет `projects: List<MediaProjectMeta>` и добавляет в сигнатуру `MediaProjectSheet` только `activeProjectId`, `onOpen`, `onSaveCopy`, `onDuplicate`, `onRename`, `onDelete`, `onNewProject`, `onExport`, `onExportBundle`, `onImport`, `onDismiss` — ни первого элемента, ни провайдера миниатюр, ни пути загрузки `.potsproj` в шите. `MediaProject.kt` по преамбуле только читается, `§1` разрешает из `media/` лишь `MediaModels.kt`; расширение `MediaProjectMeta` формально вне границ. Реализатор должен сам придумать API (новый UI-модель, VM-метод, загрузка файла в composable) и критерий 7 (`MediaProjectSheetUiTest`: «миниатюра строки») не имеет определённого способа задать данные.
- **Guidance:** назвать API явно: например, `MediaProjectSheet(projects: List<ProjectRowUi>, …)` с `ProjectRowUi(meta, firstKind, thumbnailLocalPath)` и VM-функцию `refreshProjects()`/`projectRows()`, либо `projectThumbnail(id): …` с правилом «первый элемент из `projectStore.load(id)`»; описать, как UI-тест передаёт строку с `localPath`.

### M3 — [Major] W5 правит `layerToolbarActions` в несуществующем месте; `MediaCanvas.kt` вне Target Scope W5

- **Severity:** Major
- **Scope:** W5:1403-1412; Target Scope W5:1084; код: `MediaCanvas.kt:885-936`, `LayerToolbarGeometry.kt:20-153`
- **Finding:** W5 предписывает «новые действия в overflow-меню … в `LayerToolbarGeometry.layerToolbarActions`» и правит подписи «Выше/Ниже по слоям». В `LayerToolbarGeometry.kt` такого символа нет (там только метрики/раскладка/позиционирование); `layerToolbarActions(...): List<LayerToolbarAction>` и подписи «Выше по слоям»/«Ниже по слоям» находятся в `MediaCanvas.kt:885-936`. В строке Target Scope W5 (`MediaStudioModels.kt`, `MediaStudioViewModel.kt`, `LayerToolbarGeometry.kt`) `MediaCanvas.kt` отсутствует — пакет W5 нельзя выполнить в своём allowlist; при этом W5 — этап B, до W10.
- **Guidance:** добавить `MediaCanvas.kt` в Target Scope W5 (и в его файлы) и заменить `LayerToolbarGeometry.layerToolbarActions` на `MediaCanvas.kt:layerToolbarActions`; уточнить, что `LayerToolbarGeometry.kt` правится только если меняется расчёт слотов (новые действия добавляют `LayerToolbarAction` с подписями «Наверх»/«Вниз»).

### M4 — [Major] W11 ссылается на несуществующие `sizePx(layer)`/`layerSize(layer)` и `canvasOffset` в VM

- **Severity:** Major
- **Scope:** W11:1679-1686; §6.3:563-573; критерий 12:943-948; код: `MediaStudioViewModel.kt` (grep `canvasViewport|canvasOffset|sizePx|layerSize` = 0), `CanvasRenderer.kt:408`, `MediaStudioScreenFull.kt:204,209`
- **Finding:** W11:1682-1683 вызывает `autoPlacePosition(sizePx(layer), elements.value.size, canvasViewport, canvasOffset)` и говорит «размер слоя — через существующий `layerSize(layer)`/`sizePx` из VM/`MediaLayers`». Ни одной такой функции в `ui/media/` нет; размер слоя в коде считает только `canvasLayerBox(layer, frame: Painter?, measurer: TextMeasurer?, fonts)` (`CanvasRenderer.kt:408`) — с `Painter`/`TextMeasurer`, которых у VM нет (размер non-text слоя зависит от кадра/аспекта). Параллельно `setCanvasViewport(viewportPx, offsetPx)` «обновляет `private var canvasViewport`» — хранилище `offsetPx` не названо, а в том же предложении используется `canvasOffset`, которого в VM нет (это локальная переменная `MediaStudioScreenFull.kt:204`). Реализатор должен решить, откуда берётся sizePx для каждого типа слоя (image/video/audio/text) и как назвать поле offset; от этого зависят ожидания `MediaStudioPlacementTest`/`MediaStudioPlacementViewModelTest` («рассчитанные координаты»).
- **Guidance:** зафиксировать `internal fun layerSizePx(layer: CanvasLayer): Size` (например, через `canvasLayerBox(layer, frame = null)` из `CanvasRenderer.kt`, с правилом для text: `widthPx × fontSizePx*TEXT_FALLBACK_LINE_HEIGHT`), в VM хранить `private var canvasViewportPx: IntSize` и `private var canvasOffsetPx: Offset` (обновляются `setCanvasViewport`), и использовать именно их в `autoPlacePosition`.

### M5 — [Major] `MediaProjectFileOpsUiTest` (критерий 13) не может наблюдать `isFileOpRunning`/ошибку/успех: у `saveFileToDevice` нет seam

- **Severity:** Major
- **Scope:** W12:1717-1730, 1731-1736; критерий 13:949-955; «Тестовый харнесс VM»:1107-1116; код: `MediaStudioViewModel.kt:137-156` (ctor), `Platform.jvm.kt:251-254`
- **Finding:** W12 переносит запись на устройство в VM (`exportProjectToDevice`/`exportActiveProjectToDevice` → `saveFileToDevice`, `isFileOpRunning` через `try/finally`) и требует тест `MediaProjectFileOpsUiTest` (desktopTest, `MediaStudioVmFixture`): «ошибка `saveFileToDevice` → снекбар §8 и кнопка снова активна; успех → «Файл сохранён»; состояние загрузки видно при `isFileOpRunning = true`». На desktop `saveFileToDevice` = `FileKit.openFileSaver(...)` (нативный диалог): успех/отказ/задержку в тесте воспроизвести нельзя. В ctor VM и в перечисленных аргументах фикстуры (`:1109-1114`) нет инъекции `saveFileToDevice`/савера; план не говорит её добавить. Реализатор обязан сам ввести seam (новый параметр конструктора + правка фикстуры + проброс в `MediaStudioVmFixture`), иначе критерий 13 невыполним.
- **Guidance:** явно записать в W12 и в харнесс: `MediaStudioViewModel(..., saveFileToDevice: suspend (ByteArray, String, String) -> Boolean = ::saveFileToDevice)` (или `fileSaver`), фикстура принимает лямбду (успех/исключение/`CompletableDeferred` для загрузки), тестовая таблица — как тест управляет тремя состояниями; обновить сигнатуру фикстуры в разделе «Тестовый харнесс VM».

### M6 — [Major] `newProject()` при открытом именованном проекте: перезапись файла (§6.5) или новая копия (W7/S2)?

- **Severity:** Major
- **Scope:** §6.5:646-648 vs §6.5:662-664; S2:358-361; W7:1517-1519; критерий 7:915-916
- **Finding:** §6.5:646-648 (введено в v5 по R4-DC-M-3): «`newProject()` перед очисткой явно сохраняет текущее состояние в `activeProjectId` (для именованного — **перезапись файла**, для `ACTIVE_ID` — новый именованный файл через `saveProjectNow()` )». Тут же §6.5:662-664: «`newProject()` без изменений семантики: … сохраняет текущий через `saveProjectNow()` (новая запись …), … `activeProjectId = ACTIVE_ID`»; S2.4:360 и W7:1517-1519 (существующий код + KDoc «сохраняет текущее как именованную копию (дубликат)») — новая запись. Два взаимоисключающих поведения одной команды (обновить открытый P vs создать «P (копия)» + оставить P старым); критерий 7 («`newProject` сохраняет текущий и создаёт новую сессию») не различает их, реализатору придётся выбирать самому.
- **Guidance:** оставить одно правило: либо везде `saveProjectNow()` (новая копия, активный → `ACTIVE_ID`), либо везде «именованный — перезаписать `activeProjectId`, `ACTIVE_ID` — `saveProjectNow()`»; синхронизировать §6.5 (оба абзаца), S2.4, W7 и критерий 7 (добавить assert на список проектов после `newProject` из открытого именованного).

## 4. Minor (реальные пробелы)

| ID | Scope | Finding | Guidance |
|---|---|---|---|
| m1 | §6.4:617-618; §6.3:572-573; W1:1201-1202; W12:1725-1726; W13:1755 | R4-DC-N-5 закрыт не полностью: остались невыбранные «или» (`mediaErrorInfo(cause)` или `mediaStorageError()`, «передаются аргументами или через `setCanvasViewport`», «`weight(1f)` или `heightIn(max = …)`», «`_fileOpDone`/счётчик в VM или `lastFileOpOk`», «`MediaWarningIcon` — если `AlertDialog` с иконкой») | выбрать по одному варианту, согласованному с W11/W12/W6 |
| m2 | §6.8:727; W10:1622; критерий 10:934-935 | Литерал `stateDescription` прозрачности не один: §6.8 «40%», W10 «Прозрачность N%», критерий 10 «N%» — тесты (`MediaAccessibilityUiTest`) сверяют точную строку | зафиксировать один литерал (как сделано для «Идёт генерация: …») |
| m3 | W10:1634-1637 vs §6.8:735-738 / критерий 10:936-938 | W10 перечисляет триггеры возврата фокуса без чипов дока (Prompt/Param/Aspect/Voice/VoiceClone) и «Другая модель» карточки ошибки, хотя §6.8 и критерий 10 их требуют | привести перечень в W10 к §6.8/критерию 10 |
| m4 | W1:1210-1212 | «Кнопки закрытия — 44.dp (W4 helper)»: хелпера в W4 нет, редакторы (`MediaAudioEditorSheet` и др.) в W4 не входят; непонятно, кто и где делает кнопку 44.dp | явно: W1 сам задаёт 44.dp в `MediaFullScreenOverlay`/редакторах, либо назвать конкретный composable-хелпер и его пакет |
| m5 | W7:1488 | `private fun uniqueCopyName(...)` «(чистая, `internal` для commonTest)» — private и internal взаимоисключают; `MediaStudioProjectsViewModelTest` ссылается на commonTest-тест `uniqueCopyName` | оставить `internal fun uniqueCopyName` |
| m6 | §6.5:629 vs W7:1527-1529 | В шапке шита остаётся кнопка «Экспорт .potsproj» (существующий `onExportCurrent` → `exportActiveProject()`), но в новом списке параметров W7 (`onSaveCopy/onOpen/onExport(id)/onExportBundle(id)/…`) для неё нет колбэка | добавить `onExportCurrent` (или `onExportActive`) в сигнатуру W7 и в `MediaProjectSheetUiTest` |
| m7 | W7:1107-1116 vs `MediaStudioProjectWiringTest.kt:214` | Фикстура описана как «вынести общий хелпер из `MediaStudioProjectWiringTest.kt:60-90`», но `OfflineMediaProvider` — `private class` на `:214`, вне диапазона; фикстуре он нужен | указать «вынести `newViewModel()` и `private class OfflineMediaProvider` (:214) в `MediaStudioVmFixture`» |
| m8 | §6.5:678 vs `MediaProject.kt:172-176` | Цитируемый текст «Версия файла не поддерживается этим приложением» не совпадает с `MediaProjectException.UnsupportedVersion.detail` («Проект создан версией $found схемы…»), а `MediaProject.kt` по преамбуле только читается | сослаться на существующий `UnsupportedVersion.title/detail` вместо нового литерала (или явно разрешить правку `MediaProject.kt`) |

## 5. Проверка согласованности (без находок)

- **Target Scope ↔ W0–W13:** все `.kt`, упомянутые в телах пакетов, входят в строки таблицы (W1 — включая `MediaPromptSheet/Param/Aspect/Voice/VoiceClone`, W6 — `media/MediaModels.kt`, W7 — bundle и миниатюра, W10 — все шиты/диалоги, W13 — `MediaIcons.kt`/docs); тесты W0–W13 перечислены в столбцах (включая обновления `MediaStudioProjectWiringTest`, `MediaStudioLayoutTest`, `MediaCanvasToolbarUiTest`). Единственный пробел — `MediaCanvas.kt` в W5 (M3).
- **Этапы A–D и зависимости:** A: W0→W1→W2; B: W3→W5→W7→W8→W11; C: W4→W6→W9→W12; D: W10→W13 — все `Зависит от` в таблице лежат в более ранних пакетах/этапах; циклов нет.
- **§7 инв.1/2 ↔ W1/W6/W7/W10:** 17 значений enum совпадают; исключения (`limitDialog`, `projectDialog/ProjectDialog`, `isTextFieldFocused`) явно перечислены в инв.1 и в критерии 1; `projectDialog` сбрасывается при закрытии `Projects` (W7), `limitDialog` — по `limitDialogSeenPrompt` (W6); Back/Escape: внутренний `PlatformBackHandler` в `MediaFullScreenOverlay` + корневой fallback, `pop(expected)` идемпотентен (W1, инв.2).
- **§6.4/§6.5 ↔ W7/W12 ↔ критерии 7/13:** `isFileOpRunning` только у suspend-устройства, синхронные store-операции без индикатора; `MediaGenerationErrorUi(jobId, modelId, info, promptPreview)` в §6.4, W12 и критерии 13 дословно; `exportProject(id)` nullable учтён (§6.5:672, W7:1502, W12:1718); `activeProjectId` обновляется в `openProject/saveProjectNow/importProject/newProject/deleteProject` согласованно с критерием 7.
- **Критерии 1–17 выполнимы** по составу тестов (имена, фикстура `MediaStudioVmFixture`, `*Content`-composable W9, `autoPlacePosition`, `MediaOverlayStack`/Saver, `MediaIconsTest`, `MediaModelLabelTest`, `MediaStudioProjectsViewModelTest`, `MediaTextEditViewModelTest`, `MediaGenerationStateViewModelTest` все объявлены и покрыты пакетами), **кроме** трёх мест: zip-бандл (M1), миниатюра проекта (M2), seam файлового савера (M5) и ожидаемых координат размещения (M4).

## 6. Вердикт

**НЕ ACCEPT** — 0 Blocker, 6 Major (M1–M6), 8 Minor (m1–m8).

v5 закрыл все Major раунда 4 (по тексту), Target Scope покрывает файлы и тесты W0–W13 (кроме `MediaCanvas.kt` в W5), §7/критерии согласованы, все 8 контрольных точек по коду, кроме W5/W11/W12, подтверждены. Но реализация с нуля всё ещё требует независимых решений: платформа и формат zip-бандла (M1), источник данных миниатюры проекта (M2), файл/символ `layerToolbarActions` вне allowlist W5 (M3), несуществующие `sizePx/layerSize/canvasOffset` в W11 (M4), seam для `saveFileToDevice` в тесте критерия 13 (M5), противоречие семантики `newProject()` (M6). Все лечатся точечными правками текста v5→v6 без смены архитектуры.
