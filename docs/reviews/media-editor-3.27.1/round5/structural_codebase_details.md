# Round 5 — EGM Review (structural + codebase_details)

**Target:** `docs/designs/media-editor-ux-3.27.1.md` (rev v5, 1817 lines)
**Branch:** `feat/3.27.1-egm` (HEAD `5a7c89dcdc03`, совпадает с шапкой документа)
**Date:** 2026-12-29
**Scope:** Подтверждение закрытия R4 (`resolve_v4.md`), целостность текста v5, сверка фактов по коду.

## 1. Проверка закрытия находок раунда 4

| ID R4 | Severity | Проверка в v5 | Статус |
|---|---|---|---|
| R4-Z-M-1 | Major | Target Scope W10 (стр. 1089) содержит шиты/диалоги: `MediaModelSheet`, `MediaHistorySheet`, `MediaProjectSheet`, `MediaExportDialog`, `MediaCanvasPromptDialog`, `MediaPromptSheet`, `MediaParamSheet`, `MediaAspectRatioSheet`, `MediaVoiceSheet`, `MediaVoiceCloneSheet`; зависимости W4, W6, W7, W9 | Закрыто |
| R4-Z-M-2 | Major | §6.8 (743-749): `isTextFieldFocused` — один `MutableState` в `MediaStudioScreenFull`, поля в `MediaTextPanel`, поиске `MediaModelSheet`, `MediaDock.kt:81`, `MediaPromptSheet.kt:75`, колбэк объявлен в W1; W6 (1428-1429) согласован | Закрыто |
| R4-Z-M-3 / R4-DC-M-2 | Major | §6.4 (609-619), W12 (1710-1730), критерий 13 (949-955): `isFileOpRunning` — только suspend-записи на устройство; синхронные store-операции флаг не выставляют; `mediaErrorInfo(cause)`/`mediaStorageError()` | Закрыто (см. N4) |
| R4-Z-M-4 / R4-DC-M-1 | Major | §7 инв. 1 (789-797): 17 значений enum, явные исключения `limitDialog` (W6), `projectDialog`/`ProjectDialog` (W7), `isTextFieldFocused` (W10); критерий 1 (865-867); W1 заменяет `canvasPromptOpen → CanvasPrompt` (1191) | Закрыто |
| R4-Z-M-5 | Major | §1 (47-53): `ui/media/`, `media/MediaModels.kt` (только `modelDisplayName`), `ui/chat/ChatScreen.kt` (`onExitStudio`), тесты, `docs/features/media-studio.md` | Закрыто |
| R4-DC-M-3 | Major | §6.5 (639-648) автосохранение в `activeProjectId`; W7 (1485-1508, 1551-1552); критерий 7 (916-918). **Остаток в §5 S2.2 (стр. 354): «автосохранение пишется в `active.potsproj`»** | **Не закрыто полностью** (M-1) |
| R4-DC-M-4 | Major | §6.5 (632-637, 670-679) миниатюра 48×48.dp, `exportProjectBundle`/`exportActiveProjectBundle`/`importProjectBundle`, «Формат не поддерживается»; W7 (1502-1509, 1552-1554); критерий 7 (917-920) | Закрыто (см. N6) |
| R4-DC-M-5 | Major | §6.4 (593-605): `MediaGenerationErrorUi(..., promptPreview)` (`entry.prompt.take(120)`), миниатюра промпта в `MediaCanvasErrorCard`; W12 (1702-1709); критерий 13 (950-953) | Закрыто |
| R4-DC-N-1 | Minor | §6.8 (724-726): `Role.Button` у кастомных, `InkSwatch`/`WidthPreset` — `Role.RadioButton`, `ModeSegment` — `Role.Tab`; W10/критерий 10 согласованы | Закрыто |
| R4-DC-N-2 / R4-Z-N-1 | Minor | §6.9 (771-773), критерий 15 (967-974), W13 (1746-1747): база 21/8, цель — те же категории − кноб + scrim `MediaFullScreenOverlay.kt` | Закрыто |
| R4-DC-N-3 | Minor | Критерий 16 (983-986), W0 (1134-1138): исключения `PlayArrow`/`OpenInNew`, `Icons.Filled.Edit`/`Delete`, `Image`/`Movie`/`MusicNote` | Закрыто |
| R4-DC-N-4 | Minor | §6.5 (627-631), W7 (1497-1500, 1543-1545), критерий 7 (912-913): «Сохранить копию» = `saveProjectNow()`, «Дублировать» = `duplicateProject(id)` | Закрыто (см. N3) |
| R4-DC-N-5 | Minor | Остаточные «или» в §6.3/§6.4/W1/W8/W12 вычищены (выбраны `setCanvasViewport`, `mediaErrorInfo`, `AlertDialog`, `prefetch`); grep по ключевым парам — 0 | Закрыто |
| R4-DC-N-6 | Minor | §7 инв. 2 (798-804): внутренний `PlatformBackHandler` в `MediaFullScreenOverlay` потребляет событие, корневой — fallback | Закрыто |
| R4-Z-N-2 | Minor | W6 (1454-1461): `limitDialogSeenPrompt`, `LaunchedEffect(mode, audioFlow, currentModel?.id, prompt)`, сброс при закрытии | Закрыто |
| R4-Z-N-3 | Minor | W1 (1213-1215): в коде `MediaPromptSheet.kt:82-90` только `Ctrl+Enter`, Escape-ветки нет — проверить и не добавлять; §6.1 (463-464) — см. N5 | Закрыто (см. N5) |
| R4-Z-N-4 | Minor | §6.4 (590), §6.8 (727), критерий 4 (896-898): единый регистр «Идёт генерация: <модель>» | Закрыто |
| R4-Z-N-5 | Minor | §6.8 (735-738), критерий 10 (936-938): триггеры — кнопки топбара (5), «Журнал» дока/статуса, чипы дока (модели/параметры/аспект/голос), «Другая модель» карточки ошибки | Закрыто |
| R4-Z-N-6 | Minor | §10 (998): «17 поверхностей»; W12 (1718-1719): `exportProject(id): Pair<String, ByteArray>?`; Target Scope W2 (1081) без `MediaProjectSheet.kt` — но тело W2 (1306) всё ещё его упоминает (N1) | Закрыто частично (N1) |

**Шапка/целостность:** статус v5 (стр. 3), история ревизий v1→v5 (11-14), HEAD `5a7c89dcdc03` совпадает с git. Enum `MediaOverlay` — 17 значений, из них 8 шитов + 2 диалога + 5 полноэкранных редакторов + лайтбокс = 16 + `TextEditor` (панель в `bottomBar`). Пересчёт поверхностей сходится с §7 инв. 1 и §10.

## 2. Проверка фактов по коду (8 проверок)

| # | Утверждение документа | Код | Вердикт |
|---|---|---|---|
| 1 | `MediaProjectStore` :260-303; типы `MediaProjectFile`/`MediaProjectMeta`; `ACTIVE_ID` :303 | `MediaProject.kt:154` (`MediaProjectFile`), `:247` (`MediaProjectMeta`), `:258-304` (`MediaProjectStore`), `:303` `const val ACTIVE_ID = "active"`; `save(id, MediaProjectFile): Boolean`, `load(id): MediaProjectFile?`, `list(): List<MediaProjectMeta>` (сортировка `sortedByDescending { updatedAtMs }`), `delete(id): Boolean` | подтверждено |
| 2 | `mediaErrorInfo` :41, `mediaStorageError` :82 | `MediaErrors.kt:41`, `:82` — точные сигнатуры | подтверждено |
| 3 | `viewModel.params` :264 | `MediaStudioViewModel.kt:264` `val params: StateFlow<Map<String, String>>` | подтверждено |
| 4 | `saveProjectNow` :1148-1160, `Uuid.random` :1150 | `:1148-1161`, `Uuid.random().toString()` :1150; KDoc «named copy» соответствует §6.5 | подтверждено |
| 5 | `exportProject` nullable :1198, `exportActiveProject` :1204 | `:1198` `Pair<String, ByteArray>?`, `:1204` `Pair<String, ByteArray>`; `Uuid.random()` в `importProject` :1218 (`importProject` объявлен :1210) | подтверждено |
| 6 | `MediaStudioScreenFull.kt:925,933` — `saveFileToDevice` в `scope.launch` | `:925` и `:933` — именно эти вызовы | подтверждено |
| 7 | `MediaPromptSheet.kt:65` `ModalBottomSheet`, :75 поле, :82-90 только `Ctrl+Enter`, :96 счётчик; `MediaDock.kt:81` поле промпта | `MediaPromptSheet.kt:65,75,82-90,96`; `MediaDock.kt:81` — совпадают | подтверждено |
| 8 | `ChatScreen.kt:1269` `Column`, :1425-1427 `MediaStudioScreenFull(modifier = weight(1f))` | `:1269` `Column(Modifier.fillMaxSize())`, `:1425-1427` монтаж с `Modifier.weight(1f)` | подтверждено |

Дополнительно: `MediaModel` не имеет поля `name` (`media/MediaModels.kt:95-128`); `CanvasLayer.localPath` есть (`MediaStudioModels.kt:113,123,137,154`); `decodeToImageBitmap` и `readAppStorageBytes` существуют; `MediaProject.kt` вне границ изменений (§1) — `encodeMediaProject`/`decodeMediaProject`/`MediaProjectException.UnsupportedVersion` публичные, W7 реализуем без правки `MediaProject.kt`.

## 3. Находки раунда 5

### R5-SC-M-1 — Остаток R4-DC-M-3: S2.2 противоречит §6.5/критерию 7 по цели автосохранения
- **Severity:** Major (незакрытая часть R4-DC-M-3)
- **Scope:** §5 S2.2, стр. 354 vs §6.5 (639-648), W7 (1551-1552), критерий 7 (916-918)
- **Суть:** В сценарии S2.2 после `openProject(id)` написано «автосохранение пишется в `active.potsproj`». В v5 целевая модель прямо изменена: `saveActiveSnapshot()` пишет в `activeProjectId` (для открытого именованного проекта — перезапись его файла), и именно это проверяет критерий 7 («правки после `openProject(id)` видны при повторном открытии»). Сценарий S2 — входная точка для тестов и реализации; его старая формулировка воспроизводит исходный дефект (потеря правок после переоткрытия).
- **Требование:** Заменить в S2.2 на «автосохранение пишется в `activeProjectId` (файл открытого проекта, иначе `active.potsproj`)» — согласованно с §6.5.

### Минорные (реальные противоречия, не стилистика)

| ID | Severity | Scope | Суть |
|---|---|---|---|
| R5-SC-N-1 | Minor | W2, стр. 1306 vs Target Scope W2 (1081) | Тело W2 по-прежнему содержит пункт «`MediaProjectSheet.kt`: удаление проекта — `AlertDialog` с именем (логика/состояние — W7 `ProjectDialog`)», хотя `MediaProjectSheet.kt` исключён из Target Scope W2 (R4-Z-N-6) и владелец — W7. Убрать пункт из W2 или вернуть файл в scope |
| R5-SC-N-2 | Minor | §11, стр. 1036 vs §6.5 (627-631) | Риск сформулирован как «Изменение подписи «Сохранить текущий» → «Дублировать»», но в v5 кнопка шапки — «Сохранить копию» (`saveProjectNow`), а «Дублировать» — отдельное действие строки (`duplicateProject`). Строка осталась от прежней редакции |
| R5-SC-N-3 | Minor | W12, стр. 1712-1716 vs §6.4 (614-616) | «все файловые операции — `viewModelScope.launch`» противоречит тут же перечисленным «синхронным store-вызовам (`saveProjectNow`/`duplicateProject`/`renameProject`/`deleteProject`/`importProject(bytes)`), [которые] флаг не показывают». Заменить «все файловые операции» на «suspend-операции записи на устройство» |
| R5-SC-N-4 | Minor | §6.1, стр. 463-464 vs W1 (1213-1215) | §6.1 всё ещё говорит «(Escape убирается)», хотя в `MediaPromptSheet.kt:82-90` Escape-ветки нет (подтверждено кодом), и W1 предписывает «проверить и не добавлять». Синхронизировать формулировку §6.1 с установленным фактом |
| R5-SC-N-5 | Minor | §6.5, стр. 677-678 vs `MediaProject.kt:177-181` | Цитируемый текст «Версия файла не поддерживается этим приложением» не совпадает с фактическим `MediaProjectException.UnsupportedVersion.detail` («Проект создан версией $found схемы, а эта сборка читает версию 3. Обновите приложение.»); заголовок «Формат не поддерживается» уже есть в коде. Указать: используется существующий `UnsupportedVersion` (detail про версию), либо явно пометить смену текста в VM |

## 4. Вердикт

**НЕ ACCEPT** — 0 Blocker, 1 Major (R5-SC-M-1: незакрытый остаток R4-DC-M-3 в S2.2), 5 Minor.

Раунд 4 закрыт по 19 из 20 строк; фактические ссылки на код (8 проверок) подтверждены; структура v5, счёт поверхностей (17), инварианты 1/2 и Target Scope (кроме остатка W2) согласованы. Для ACCEPT достаточно одной точечной правки S2.2 (стр. 354); Minor-правки желательны в том же проходе.
