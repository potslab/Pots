# EGM resolve — раунд 5 (cap) → v6

- **Дата:** 2026-12-29
- **Документ:** `docs/designs/media-editor-ux-3.27.1.md` (v5 → v6)
- **Отчёты:** `round5/structural_codebase_details.md`,
  `round5/implementation_readiness.md`
- **Проверено по коду/репо:** `media/MediaProject.kt:172-181,247-252,258-304`,
  `ui/media/MediaProjectSheet.kt` (тип `List<MediaProjectMeta>`),
  `ui/media/MediaCanvas.kt:885-936` (`layerToolbarActions`),
  `ui/media/LayerToolbarGeometry.kt` (метрики/раскладка),
  `ui/media/MediaStudioScreenFull.kt:204,209` (`canvasOffset`), отсутствие
  `canvasViewport/sizePx/layerSize` в VM, `ui/media/MediaStudioViewModel.kt:137-156`
  (ctor), `Platform.jvm.kt:251-254` (`saveFileToDevice` = FileKit), отсутствие
  multiplatform-zip в `build.gradle.kts`/`libs.versions.toml`.

## Закрытие находок раунда 5

| ID | Severity | Что сделано в v6 | Статус |
|---|---|---|---|
| R5-SC-M-1 (R4-DC-M-3 остаток) | Major | §5 S2.2: автосохранение пишется в файл открытого проекта (`activeProjectId`), а не в `active.potsproj`; §5 S2.4 приведён к правилу (именованный — перезапись файла, `ACTIVE_ID` — `saveProjectNow()`). | Закрыто |
| R5-I-M1 | Major | Zip «со связанными медиа» вынесен в **OQ-10** и вне 3.27.1: в commonMain нет multiplatform-zip (`java.util.zip` только jvm/android), добавление зависимости/`expect-actual` меняет build-контракт и требует решения владельца. «Экспорт .potsproj» (JSON v3) остаётся; `exportProjectBundle`/`importProjectBundle` удалены из §6.5, W7, критерия 7 и Target Scope. | Закрыто (перенос в OQ-10) |
| R5-I-M2 | Major | §6.5/W7: источник миниатюры — `val projectCovers: StateFlow<Map<String, String>>` в VM (кэш `id → localPath` первого image/video элемента, заполняется в `refreshProjects()` через `store.load(id)` в `viewModelScope.launch(Dispatchers.Default)`); `MediaProjectMeta` не меняется; UI — `decodeToImageBitmap` или плейсхолдер `Icons.Filled.Image`; `MediaProjectSheet` получает `projectCovers`; тесты критерия 7 дополнены. | Закрыто |
| R5-I-M3 | Major | W5: правка `layerToolbarActions` перенесена в `MediaCanvas.kt:885-936`; Target Scope W5 — `MediaStudioModels.kt`, `MediaStudioViewModel.kt`, `MediaCanvas.kt` (`LayerToolbarGeometry.kt` не меняется); добавлен `MediaCanvasToolbarGeometryTest` в обновляемые тесты W5. | Закрыто |
| R5-I-M4 | Major | W11/§6.3: в `MediaCanvasGeometry.kt` объявлены `internal fun layerSizePx(layer: CanvasLayer): IntSize` (Image/Video 320×320, Audio 320×120, Text 240×64, Stroke/Arrow 0×0) и `data class CanvasFrame(viewportPx, offsetPx)`; VM хранит `private var canvasFrame`, `setCanvasViewport(viewportPx, offsetPx)`; `MediaStudioScreenFull` вызывает его из `onSizeChanged` с `Offset(canvasOffset.x, canvasOffset.y)` (`:204,209`). | Закрыто |
| R5-I-M5 | Major | W12: добавлен seam — параметр конструктора `MediaStudioViewModel(..., fileSaver: suspend (ByteArray, String, String) -> Unit = { b, n, e -> saveFileToDevice(b, n, e) })`; `MediaStudioVmFixture` передаёт fake `fileSaver` (бросает/пишет в tmp) — `MediaProjectFileOpsUiTest` может наблюдать `isFileOpRunning`, `fileOpError` и успех. | Закрыто |
| R5-I-M6 | Major | §6.5/W7/S2/критерий 7: единое правило `newProject()` — для именованного проекта `store.save(activeProjectId, snapshot)` (перезапись его файла, новой копии нет), для `ACTIVE_ID` — `saveProjectNow()`; взаимоисключающие формулировки удалены. **Дополнено после ревью Linus:** в v6 в §6.5 остался противоречащий абзац (`newProject()` через `saveProjectNow()`); переписан в v7 под единое правило, см. `resolve_v6.md`. | Закрыто в v7 (остаток v6 исправлен) |
| R5-SC-N-1 | Minor | W2: остаточный пункт `MediaProjectSheet.kt` об удалении проекта заменён пометкой, что `ProjectDialog`/`AlertDialog` принадлежат W7. | Закрыто |
| R5-SC-N-2 | Minor | §11: риск переформулирован под «Сохранить копию» (становится активной) и отдельное «Дублировать» в строке. | Закрыто |
| R5-SC-N-3 | Minor | W12: «все файловые операции — `viewModelScope.launch`» заменено на «suspend-операции записи на устройство»; синхронные store-вызовы без индикатора. | Закрыто |
| R5-SC-N-4 | Minor | §6.1: убрано «(Escape убирается)» — в `MediaPromptSheet.kt:82-90` только `Ctrl+Enter`, Escape-ветку не добавлять. | Закрыто |
| R5-SC-N-5 / R5-I-m8 | Minor | §6.5: текст ошибки неизвестной версии не выдумывается — используется существующая `UnsupportedVersion` (`MediaProject.kt:172-181`, detail «Проект создан версией … схемы…»), заголовок «Формат не поддерживается» (§8). | Закрыто |
| R5-I-m1 | Minor | Остаточные «или» в §6.3/§6.4/W1/W13 вычищены в v6; три остатка (W5 — иконки `KeyboardDoubleArrowUp/Down`, W12 — `fileOpDone`, `MediaProjectSheet` — `weight(1f, fill = false)`) выбраны по одному варианту в v7 после ревью Linus, см. `resolve_v6.md`. | Закрыто в v7 |
| R5-I-m2 | Minor | `stateDescription` прозрачности — единый литерал «Прозрачность N%» в §6.8, W10, критерии 10. | Закрыто |
| R5-I-m3 | Minor | W10: список триггеров фокуса дополнен чипами дока и «Другая модель» (как в §6.8/критерии 10). | Закрыто |
| R5-I-m4 | Minor | W1: «Кнопки закрытия — 44.dp (хелпер размера в W10)». | Закрыто |
| R5-I-m5 | Minor | W7: `internal fun uniqueCopyName` (не `private`). | Закрыто |
| R5-I-m6 | Minor | W7: в список параметров `MediaProjectSheet` добавлен `onExportCurrent` (кнопка «Экспорт .potsproj» шапки). | Закрыто |
| R5-I-m7 | Minor | Харнесс: `OfflineMediaProvider` — `private class` в `MediaStudioProjectWiringTest.kt:214`, вынести в `MediaStudioVmFixture.kt`; форма `MediaStudioViewModel(...)` с `fileSaver` приведена точно. | Закрыто |

## Изменённые разделы v6

- Шапка: v6, история ревизий (+cap 5).
- §5: S2.2, S2.4.
- §6.1: Escape-формулировка.
- §6.5: миниатюра (`projectCovers`), `newProject`/автосохранение, экспорт/импорт
  (OQ-10 zip, `UnsupportedVersion`).
- §6.8, критерий 10: «Прозрачность N%».
- §10: OQ-10 (zip вынесен).
- §11: формулировка риска подписи.
- §9: критерии 7, 10.
- `## Detailed Implementation Plan`: преамбула (харнесс с `fileSaver`), Target Scope
  (W5), W1 (хелпер, триггеры фокуса), W2 (пункт-заглушка), W5 (`MediaCanvas.kt`),
  W7 (`projectCovers`, `newProject`-правило, экспорт), W10 (триггеры), W11
  (`layerSizePx`, `CanvasFrame`), W12 (seam `fileSaver`).

## Сходимость и ограничения

- **Раунды:** 5 (лимит протокола). Вердикты (по таблице `consolidated_review_report.md`):
  R1 — 2 Blocker/21 Major/18 Minor; R2 — 1/11/12; R3 — 0/7/12; R4 — 0/10/12;
  R5 — 0/7/13. Blocker'ы ушли после R2; тренд Major не монотонный (7 → 10 → 7 при
  смене линз и расширении охвата на всё UNC/детали исходной спеки). Все находки R5
  закрыты в v6 (остатки закрыты в v7 после ревью Linus, см. `resolve_v6.md`),
  но **6-й раунд не проводился** (лимит 5). Правило «2 последовательных чистых
  раунда» формально не выполнено — по условиям карточки требуется решение
  пользователя (см. `consolidated_review_report.md`).
- **Остаточный риск:** правки v6 не перепроверены новым ревьюером; они точечные
  (формулировки + 4 API-решения: `projectCovers`, `layerSizePx`/`CanvasFrame`,
  `fileSaver`, вынос zip в OQ-10) и опираются на проверенный код.
