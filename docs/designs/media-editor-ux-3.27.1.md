# Медиа-редактор Pots 3.27.1 — UX/UI аудит и план исправлений

- **Статус:** v7 (v6 после 5 раундов EGM Goldfish + правки по ревью Linus от 2026-12-29, docs-only, без нового EGM-раунда)
- **Дата:** 2026-12-29
- **Ветка:** `feat/3.27.1-egm` (worktree `apps/pots-3271-egm`), HEAD `5a7c89dcdc03`
- **База:** `feat/3.27.1-integration` + `t_6d2bf09f` (изоляция сессии проекта) + `t_869c0cf9` (плавающий тулбар слоя)
- **Карточка:** `t_0cf93570` (эта задача); смежные карточки: `t_5b9da93f` (UX/UI-спека расширения медиа-студии), `t_6d2bf09f`, `t_869c0cf9`
- **Эталон UX:** `docs/design/media-expansion/pots-media-ux-spec.md`, версия v4 (2026-11-13),
  sha256 `be402c14c1fa9ef8c7676fbdc29b84123f8f20c221eeb01f03ea52f4805afd53`;
  копия в вики `/home/al/wiki/design/pots-media-ux-spec.md` имеет тот же sha256
- **История ревизий:** v1 — первичный аудит; v2 — закрыты находки раунда 1
  (`docs/reviews/media-editor-3.27.1/resolve_v1.md`); v3 — закрыты находки
  раунда 2 (`resolve_v2.md`); v4 — закрыты находки раунда 3 (`resolve_v3.md`);
  v5 — закрыты находки раунда 4 (`resolve_v4.md`); v6 — закрыты находки раунда 5
  (`resolve_v5.md`; дальнейших раундов нет — лимит 5, см. отчёт); v7 — точечные
  правки по ревью Linus (раунд 1, `docs/reviews/media-editor-3.27.1/resolve_v6.md`):
  §6.5 `newProject()` приведён к единому правилу сохранения, критерий 14 без zip
  (OQ-10), выбраны единственные варианты в `MediaProjectSheet`/W5/W12 (иконки
  `KeyboardDoubleArrowUp`/`Down`, `fileOpDone`), исправлены числа в `resolve_v5.md`

## 0. Глоссарий

- **Pots** — приложение; **Pusi** — компания; **Потсик** — персонаж.
- **Kodi** — исполнитель-разработчик (реализует план в отдельной карточке);
  **Archi** — архитектор/ревьюер плана; **Linus** — независимый ревьюер коммитов.
- **EGM Goldfish-ревью** — многораундовый процесс ревью дизайн-документа
  независимыми подагентами по линзам; отчёты лежат в
  `docs/reviews/media-editor-3.27.1/roundN/`.
- **`t_*`** — идентификатор карточки в общем Kanban-борде.
- **Приоритеты находок:** P0 — блокирует базовый сценарий, теряет данные или ломает
  модальность (соответствует Blocker/Severe Major); P1 — заметно снижает удобство,
  доступность или предсказуемость (Major); P2 — косметика и долг (Minor). Связь не
  механическая: итоговый приоритет ставит автор по влиянию на пользователя.
- **Шит** — нижняя модальная панель `ModalBottomSheet`; **оверлей** — любая модальная
  поверхность стека (шит, диалог, полноэкранный редактор, лайтбокс).
- **`ACTIVE_ID = "active"`** — идентификатор автоснимка проекта
  (`MediaProjectStore.ACTIVE_ID`, `MediaProject.kt:303`).
- **Проект** — файл `.potsproj` (схема `pots-media-studio`, `schemaVersion` 3) в
  `media/projects/`; именованные проекты — рядом с `active.potsproj`.

## 1. Цель и границы

Сделать медиа-редактор Pots интуитивным, удобным, функциональным, стабильным и
отзывчивым на телефоне, планшете и десктопе: понятная навигация, предсказуемые жесты,
корректные модальные поверхности, защита от случайной потери работы, доступные
тач-цели и семантика, читаемые состояния загрузки/ошибки/пустоты, обработка системной
кнопки «Назад» и Escape, адаптивные размеры панелей, соответствие принципам спеки §0
(десктоп-первый ввод, `handCursor`, ховер-состояния, клавиатура).

В рамках карточки `t_0cf93570` **код приложения не меняется**: результат — этот
дизайн-документ, Goldfish-ревью и консолидированный план исправлений для Kodi.
Границы изменений для реализации: `composeApp/src/commonMain/kotlin/com/pusios/pots/ui/media/`,
`composeApp/src/commonMain/kotlin/com/pusios/pots/media/MediaModels.kt` (только
`modelDisplayName`; `MediaModel`/`MediaErrorInfo` не меняются),
`composeApp/src/commonMain/kotlin/com/pusios/pots/ui/chat/ChatScreen.kt` (передача
`onExitStudio` в `MediaStudioScreenFull`), тесты, `docs/features/media-studio.md`;
схема `.potsproj` (`schemaVersion` 3), сетевые контракты провайдеров, движки TTS/STT,
мини-приложения, чаты (кроме указанной строки) и настройки не меняются.

## 2. Метод и ограничения аудита

- Аудит статический: прочитан код `ui/media/*.kt` (14 283 строки), `media/MediaErrors.kt`,
  `media/MediaProject.kt` и др., `docs/features/media-studio.md`, спека v4
  (`docs/design/media-expansion/pots-media-ux-spec.md`, sha256 в шапке), карточка
  `t_5b9da93f`.
- Приложение не запускалось, скриншоты не снимались (ограничение среды: worktree без
  устройства/эмулятора). Утверждения о поведении подтверждены кодом; визуальные факты
  (цвета, фактические переносы, рендер на устройстве) помечены как непроверенные.
- Вывод о композиции оверлеев следует из структуры кода: `MediaStudioScreenFull`
  получает `Modifier.weight(1f)` (`ui/chat/ChatScreen.kt:1425-1427`) внутри
  `Column(Modifier.fillMaxSize())` (`ui/chat/ChatScreen.kt:1269`) и передаёт этот
  `modifier` в `Scaffold` (`MediaStudioScreenFull.kt:442-443`); все не-`Dialog` и
  не-`ModalBottomSheet` поверхности (`MediaProjectSheet`, лайтбокс, полноэкранные
  редакторы) являются соседями `Scaffold` в этой же колонке `ChatScreen`. Compose-рендер
  не наблюдался; поведение выводится из правил `Column` (взвешенный ребёнок получает
  остаток после невзвешенных) и будет подтверждено Compose-тестом в W1.
- `FocusRequester` используется в `MediaTextPanel` (`MediaTextPanel.kt:37,89,94`) для
  автофокуса поля; в остальных поверхностях его нет.
- `handCursor()` определён в `ui/Theme.kt:50` и используется в 18 из 38 файлов
  `ui/media/`; не на всех кликабельных контролах (W10 требует покрыть все).

## 3. Текущее состояние

### 3.1 Композиция и оверлеи

- Студия открывается поверх чата: `ui/chat/ChatScreen.kt:1420-1437` монтирует
  `MediaStudioScreenFull(modifier = Modifier.weight(1f))` (`:1425-1427`) внутри
  `Column(Modifier.fillMaxSize())` (`:1269`); `isMediaOpen` (`ChatScreen.kt:1001`) —
  локальное состояние чата.
- `MediaStudioScreenFull.kt`: `Scaffold(modifier = modifier, ...)` (`:442-443`) с
  топбаром, нижним `bottomBar` (текстовая панель или док/референсы) и `snackbarHost`.
  Условные поверхности смонтированы соседями `Scaffold` в том же compositional scope:
  - `ModalBottomSheet`: `MediaModelSheet:64`, `MediaParamSheet:41`,
    `MediaAspectRatioSheet:46`, `MediaHistorySheet:87`, `MediaPromptSheet:65`,
    `MediaVoiceSheet:63`, `MediaVoiceCloneSheet:106`.
  - `Dialog`: `MediaExportDialog:133`, `MediaCanvasPromptDialog:157`.
  - Обычные `Surface`/`Box` без модального хоста: `MediaProjectSheet:54`
    (`LazyColumn` высотой 280.dp, строка 92), `MediaLightbox` (`MediaStudioScreenFull.kt:1031-1072`),
    полноэкранные `MediaAudioEditorSheet:213`, `MediaImageEditorSheet`,
    `MediaVideoEditorSheet`, `MediaSequenceSheet:184`, `MediaAudioClipSheet:213`.
  - `AlertDialog` внутри `MediaHistorySheet:100/117`, `MediaVoiceSheet:144`.
- Следствие для не-модальных соседей (вывод из структуры, W1 проверяет тестом):
  `MediaProjectSheet` измеряется как обычный элемент колонки и сжимает `Scaffold`,
  вставая под студией, без затемнения и без блокировки фокуса; полноэкранные
  редакторы/лайтбокс с `fillMaxSize` визуально заменяют студию, но не являются
  диалоговыми поверхностями.
- Во всём `ui/media/` нет `PlatformBackHandler` (0 совпадений; в репозитории он есть
  в `ui/chat/ChatScreen.kt:485`, `MiniAppRunner.kt:137`, `FullScreenImageHost.kt:31`,
  `PotsBuildScreen.kt:156`). На Android `PlatformBackHandler` = `BackHandler`
  (`Platform.android.kt:527-531`), на desktop/iOS/wasmJs — no-op
  (`Platform.jvm.kt:248-251`, `Platform.ios.kt:196-199`, `Platform.wasmJs.kt:124-127`).
- Системная «Назад» на Android не закрывает ни один лист/диалог/редактор/лайтбокс
  и не возвращает из студии в чат (у `ChatScreen` нет обработчика для `isMediaOpen`).

### 3.2 Верхняя капсула и нижний док

`MediaStudioTopBar.kt`:

- Капсула: `TopBarCapsuleHeight = 48.dp`, кнопки `MediaStudioToolbarButtonSize = 36.dp`,
  иконка 20.dp, `MediaStudioPotsikSize = 72.dp` (строки 28-60).
- `var expanded by remember { mutableStateOf(false) }` (строка 101). Всегда видны:
  шеврон, «Импорт» (`:122`), «Собрать видео» на десктопе (`:144`); при `expanded` —
  «Рисовать» (`:124`), «Текст» (`:125`), «Модели» (`:126`), «Журнал» (`:127`),
  «Проекты» (`:128`). Первый запуск показывает только шеврон и «Импорт».
- Второй ряд (`Row.horizontalScroll`): режим (Изображение/Видео/Аудио), чип модели
  с сырым id, чип соотношения сторон, чипы параметров; чипы имеют
  `padding(horizontal = 10.dp, vertical = 6.dp)` — визуальная высота ~28-30.dp.
- Кнопки 36.dp и чипы < 44.dp — меньше обязательного минимума.

`MediaDock.kt`: сегменты режима ~32.dp, кнопка раскрытия промпта 32.dp,
«Улучшить промпт» 32.dp, кнопка создания 52.dp (`enabled = !isBusy && createEnabled`,
строка 147), кнопка удаления референса 16.dp. Четыре интерактивных элемента < 44.dp.

### 3.3 Канвас, слои, выделение

`MediaCanvas.kt`:

- Фоновые жесты: `detectTransformGestures` — пинч-зум и панорамирование (строки
  274-294); `detectTapGestures` — двойной тап сбрасывает вид (строка 288), одиночный
  тап вызывает `onTapBackground` (строка 289).
- `onTapBackground` (`MediaStudioScreenFull.kt:547-552`) делает только
  `viewModel.select(null)` и сбрасывает `editingTextId`/`editingTextSnapshot` **без
  коммита**: правки в открытом текстовом редакторе теряются, пустой слой остаётся на
  канвасе. Та же потеря при выборе другого слоя: `onSelect` (`:558-568`) закрывает
  редактор без коммита. Коммит-путь — лямбда `closeTextEditor(true)` (`:230-254`):
  ✓ сохраняет текст и удаляет пустой слой, × откатывает к снимку/удаляет созданный в
  сессии слой.
- Масштаб канваса `0.5f..3f` (`MediaStudioScreenFull.kt:539-540`), текущий масштаб в
  UI не показывается; кнопки сброса вида нет — только двойной тап по фону. Документация
  расходится: `docs/features/media-studio.md:185` упоминает иконку-sparkle.
- Выделенный слой — обводка 2.dp primary; поверх — `LayerToolbarCloud` (48.dp кнопки,
  22.dp иконки) вне масштабируемого узла (`t_869c0cf9`). Тапы в 6.dp padding и 4.dp
  зазоры капсулы проваливаются в фон и снимают выделение (принято non-blocking).
- `CanvasLayerOverlay` включает transform-жесты для всех типов, включая `AudioLayer`
  (строки 787-798), при том что у аудио-карточки есть интерактивный плеер/волна
  (`MediaCanvas.kt:818-835`): перетаскивание/пинч с области кнопок может конфликтовать
  с управлением плеером.
- Тап по текстовому слою сразу вызывает `onEditText` (`:812-814`) — выделить текст без
  открытия клавиатуры невозможно.
- Пустое состояние канваса: «Сгенерируй первое изображение или видео» независимо от
  режима (строки 371-394); в аудио-режиме подсказка неверна.
- Семантика слоёв: `clickable` с описанием вида; состояние «выделен» не объявляется.
  Скрытые слои исключены из композиции и hit-test (`visibleLayers()`).
- `CanvasAction.BringForward/SendBack` вызывают `toTop`/`toBottom`
  (`MediaStudioViewModel.kt:1430-1432`, `MediaStudioModels.kt:300-303`) — переносят
  на самый верх/низ, а не на шаг; подписи «Выше по слоям»/«Ниже по слоям» вводят в
  заблуждение.
- `applyAction(Delete)` (`MediaStudioViewModel.kt:1416-1418`) удаляет слой мгновенно,
  без подтверждения и без снекбара-отмены, и не сбрасывает `selectedId`.
- Глобального undo/redo для элементов канваса нет; отмена штрихов локальна в
  `MediaDrawMode`.
- Смещение новых элементов: `x = y = list.size * 32f` в `addElement`
  (`MediaStudioViewModel.kt:1255-1256`) и в `importFromGallery` (`:1598-1599`);
  авто-центрирования/клампа нет.

`MediaLayersPanel.kt`: строка слоя 44.dp (`LAYER_TAP_TARGET_DP`, `:83`), реордер —
только `detectDragGesturesAfterLongPress` (`:387`); кнопок/доступных действий
«выше/ниже» нет. Прозрачность — рельс 14.dp внутри строки 44.dp
(`MediaLayers.kt:82-99`); кноб жёстко белый (`MediaLayersPanel.kt:525`).

### 3.4 Проекты

`MediaProjectSheet.kt` (spec §12) и `MediaStudioViewModel.kt:1148-1210`:

- Заголовок «Проекты» (`:63`), кнопки в шапке: «+» (`:65`, подпись
  «Новый проект») и «×» («Закрыть», `:68`). Ряд кнопок: «Сохранить текущий»
  (`onSaveNow`), «Экспорт .potsproj» (`onExportCurrent`), «Импорт» (`:73-85`).
- Список — `LazyColumn` высотой 280.dp (`:92`), `items(projects, key = { it.id })`.
  Строка проекта кликабельна целиком и открывает проект (`onOpen`, `:107-127`);
  справа две иконки 32.dp: «Экспортировать проект» (`:137-139`) и «Удалить проект»
  (`:140-142`). Отдельной кнопки «Открыть» нет.
- `saveProjectNow(): Boolean` (`MediaStudioViewModel.kt:1148-1160`) **всегда создаёт
  новый uuid** (именованная копия текущего состояния; KDoc ссылается на §12), при
  этом UI-кнопка называется «Сохранить текущий» — расхождение с §12, где ручных
  «сохранить» нет, а действие называется «Дублировать».
- `newProject()` (`:1175-1187`): при непустом канвасе (`dirty`) сначала вызывает
  `saveProjectNow()` (создаёт именованную запись), затем `beginProjectSession()`,
  очищает элементы и последовательность; подтверждения/сообщения пользователю нет.
- `openProject(id)` (`:1162-1166`) применяет проект; `deleteProject(id)`
  (`:1189-1191`) удаляет сразу, без подтверждения и без сброса активного состояния.
  Переименования, индикации активного проекта и «Дублировать» как отдельного действия
  нет.
- Автосохранение: дебаунс ~2 с в `active.potsproj`, отметка «Сохранено» 2.5 с
  (`MediaStudioScreenFull.kt:302-306`). Импорт: ошибки `MediaProjectException` →
  `MediaStudioError(File)`; `reportProjectFileUnreadable` — «Файл не читается».
  Экспорт проекта: `exportProject(id)`/`exportActiveProject()` → `saveFileToDevice`.
- В VM нет `activeProjectId`: открытый проект не запоминается, при перезапуске
  поднимается `active.potsproj`.

### 3.5 Генерация и ошибки

- `isGenerationBusy()` (`MediaStudioViewModel.kt:758-760`) = `isStarting ||
  isLocalSynthesizing || активные job текущего проекта || активные записи журнала
  текущего проекта` (штампы `projectEpoch`/`jobEpochs`/`journalEpochs` из
  `t_6d2bf09f`). Кнопка создания `enabled = !isBusy && createEnabled`
  (`MediaDock.kt:147`); причина блокировки в UI не объясняется.
- Плейсхолдер слоя: пульсация + «Создаю…»/«Генерация…», `LinearProgressIndicator`
  4.dp (`MediaCanvas.kt`). Статуса «модель + время + журнал» нет; кнопка отмены
  генерации провайдера отсутствует (контракта отмены в репозитории нет).
- Ошибки: §8-модель `media/MediaErrors.kt` (`MediaErrorInfo(title, detail, category,
  keyProblem)`), снекбар через `_error`; упавшая запись журнала — с кнопкой «Повторить».
  Карточки ошибки на канвасе вместо скелетона (spec §8) нет: плейсхолдер просто
  исчезает. Промпт/параметры/референсы ошибкой не очищаются (используются черновики
  и `params`). Журнал скрыт под шевроном.
- Длинный текст: `promptLimit`/`overLimit` (`MediaStudioScreenFull.kt:383-384`);
  при смене модели с превышением показывается снекбар «Текст длиннее лимита выбранной
  модели» с **одним** действием «Обрезать до лимита» (`:388-396`); второго действия
  «Оставить текст» (spec §17) нет. Счётчик `{введено}/{лимит}` есть в
  `MediaPromptSheet.kt:96`, отправка при `overLimit` заблокирована.

### 3.6 Шиты и редакторы

- `MediaModelSheet.kt`: `ModalBottomSheet` (`:64`), список — `Column.verticalScroll`
  (`:65-146`), все строки композируются сразу; поиска/фильтра нет, секций у
  image/video нет, строка показывает сырой id + бейдж цены; выбор — `primaryContainer`
  + `Check`. Смена модели сбрасывает параметры (см. `MediaStudioScreenFull.kt`) без
  сообщения.
- `MediaParamSheet.kt`: `ModalBottomSheet` (`:41`), `ParamOptionRow` 12.dp, выбранный
  `primaryContainer`, `Check` 18.dp.
- `MediaHistorySheet.kt`: `LazyColumn` высотой 520.dp (`:172`), кнопки действий
  36.dp, подтверждение удаления — `AlertDialog` (`:100/117`).
- `MediaExportDialog.kt`: `Dialog` (`:133`), кнопка закрытия 36.dp (`:148`),
  `Checkerboard`-превью (хардкод цветов `:412-413`); внутри `verticalScroll`.
- `MediaCanvasPromptDialog.kt`: `Dialog` (`:157`), кнопка закрытия 36.dp (`:172`).
- `MediaAspectRatioSheet.kt`: `ModalBottomSheet` (`:46`), `RatioFrame` 48.dp.
- `MediaVoiceSheet.kt` / `MediaVoiceCloneSheet.kt`: `ModalBottomSheet` (`:63`/`:106`),
  `AlertDialog` удаления клона (`MediaVoiceSheet.kt:144`).
- Полноэкранные редакторы (`MediaAudioEditorSheet` `:213`,
  `MediaImageEditorSheet`, `MediaVideoEditorSheet`, `MediaSequenceSheet` `:184`,
  `MediaAudioClipSheet` `:213`): `Surface(fillMaxSize)` с `IconButton` закрытия,
  прогресс/отмена/§8-ошибки внутри (`launchOp`, `*ErrorCard`); системного Back/фокуса
  и модального хоста нет.
- `MediaAudioPlayer.kt`: высота 96/72.dp, кнопки 34.dp, Play/Pause 52.dp, волна
  `decodeAudioToPcm(data).peaks(...)` без семантики состояния/прогресса.
- `MediaVideoPlayer.kt`: `Slider`, кнопка «↗» 40.dp, текстовые «▶».
- `MediaTextPanel.kt`: три ряда, строка 48.dp, `PanelIcon` 40.dp, кнопки ✓/×
  `IconButton` (48.dp по умолчанию); `FocusRequester` — автофокус поля (`:37,89,94`),
  `leave` скрывает клавиатуру и очищает фокус (`:95-98`).
- `MediaDrawMode.kt`: `InkSwatch`/`WidthPreset` 36.dp; `EraserIcon` — `ImageVector` с
  `Color.Black` (тинтуется `Icon`, не UI-цвет).

### 3.7 Доступность, тач-цели, темы

- Тач-цели < 44.dp: топбар 36, чипы ~28-30, сегменты 32, раскрытие промпта 32,
  «Улучшить промпт» 32, удаление референса 16, действия журнала 36, кнопки
  аудиоплеера 34, закрытие диалогов 36, палитра/толщина 36, `PanelIcon` 40,
  действия проекта 32.
- Семантика: `contentDescription` есть у большинства иконок (158 вхождений), но
  `selected`/`stateDescription` не выставляются у слоёв канваса, сегментов режима,
  `InkSwatch`, `WidthPreset`, `OpacityRail`; реордер недоступен с TalkBack.
- Диалоги/шиты: `FocusRequester` только в `MediaTextPanel`; начального фокуса,
  возврата фокуса на кнопку-источник и явного focus trap в media нет (на Android
  окно `Dialog`/`ModalBottomSheet` удерживает фокус нативно; на desktop — нет).
- Хардкод цветов в `ui/media` — 21 литерал в 8 файлах:
  - контентные палитры чернил (выбор пользователя, не тема): `MediaDrawMode.kt:59-63`
    `DRAW_COLORS` (5 цветов), `MediaTextPanel.kt:62` `TextInkColors` (3 цвета);
  - scrim/затемнение: `MediaCanvas.kt:635` (0.66), `MediaStudioScreenFull.kt:1033`
    (лайтбокс 0.92), `MediaStudioScreenFull.kt:1064,1068` (белые иконки лайтбокса),
    `MediaVideoEditorSheet.kt:436` (0.55);
  - фон экспортируемого изображения: `CanvasExport.kt:97-98`
    (`EXPORT_DARK/LIGHT_BACKGROUND` — пиксели экспорта, не UI);
  - шахматка альфа-превью: `MediaExportDialog.kt:412-413`;
  - `EraserIcon`: `MediaDrawMode.kt:394,408,417` (`ImageVector`, тинтуется `Icon`);
  - кноб рельса прозрачности: `MediaLayersPanel.kt:525` (белый — единственный
    UI-цвет вне темы, переводится в W13).
  Светлая тема на устройстве не проверялась.
- `handCursor()` — в 18 из 38 файлов `ui/media`; на части кликабельных поверхностей
  (например, `TopBarIconButton`, `ModeSegment`, слои канваса) отсутствует.

### 3.8 Адаптивность и производительность

- Фиксированные высоты листов: история 520.dp, проекты 280.dp; диалоги с
  `widthIn(max=...)`; проверки на 320dp/ландшафт/`fontScale=1.5` не проводились.
- Брейкпоинтов нет (кроме `BoxWithConstraints` в канвасе): панель слоёв всегда нижняя,
  контент не ограничивается по ширине на планшете/десктопе.
- `MediaModelSheet` — `verticalScroll` по всем моделям (не лениво). Канвас
  перерисовывает все слои при изменении состояния (оптимизация `derivedStateOf`/
  `graphicsLayer`-кэша — OQ-7, вне 3.27.1). Undo-снимки (W2) копируют только список
  ссылок на immutable-слои — O(N) указателей на транзакцию, не на кадр.

### 3.9 Документация

- `docs/features/media-studio.md:185` — «иконка sparkle сбрасывает вид»; в коде —
  двойной тап по фону (`MediaCanvas.kt:288`) и кнопки сброса нет.
- `docs/features/media-studio.md` не описывает стек оверлеев, undo, статус генерации,
  подтверждение удаления проекта.

## 4. Находки

| ID | P | Находка | Источник |
|---|---|---|---|
| UX-01 | P0 | `MediaProjectSheet` не модальный: сосед `Scaffold` в колонке чата, сжимает студию и встаёт под ней; нет затемнения/фокуса | `MediaStudioScreenFull.kt:909-938`, `MediaProjectSheet.kt:54-95`, `ui/chat/ChatScreen.kt:1269,1425-1427` |
| UX-02 | P0 | Нет обработки «Назад»/Escape: листы, диалоги, редакторы, лайтбокс не закрываются, выход в чат с Back не работает | нет `PlatformBackHandler` в `ui/media`; `ChatScreen.kt` без обработчика `isMediaOpen` |
| UX-03 | P0 | Удаление слоя/проекта необратимо и без подтверждения; нет глобального undo/redo | `MediaStudioViewModel.kt:1416-1418,1189-1191`; `MediaProjectSheet.kt:140-142` |
| UX-04 | P0 | Текстовый слой: тап сразу открывает редактор; тап по фону и выбор другого слоя закрывают редактор **без коммита** (правки теряются, пустой слой остаётся) | `MediaCanvas.kt:812-814`; `MediaStudioScreenFull.kt:547-552,558-568,230-254` |
| UX-05 | P1 | Топбар: «Модели», «Журнал», «Проекты», «Текст», «Рисовать» скрыты под шевроном (`expanded=false`); нет recenter/индикатора зума; второй ряд скроллится | `MediaStudioTopBar.kt:101,122-128`; `MediaStudioScreenFull.kt:539-540`; `MediaCanvas.kt:288` |
| UX-06 | P1 | Тач-цели < 44.dp у ключевых контролов (36/32/16.dp) | см. §3.7 |
| UX-07 | P1 | «Выше/Ниже по слоям» переносят на верх/низ (`toTop`/`toBottom`), а не на шаг | `MediaStudioViewModel.kt:1430-1432`; `MediaStudioModels.kt:300-303` |
| UX-08 | P1 | Шит моделей: не `LazyColumn`, без поиска/секций, сырые id, сброс параметров без сообщения | `MediaModelSheet.kt:64-146` |
| UX-09 | P1 | Проекты: UI «Сохранить текущий» противоречит §12 («Дублировать», модалок сохранения нет); нет переименования, подтверждения удаления, индикации активного проекта; «+» очищает канвас без сообщения; действия 32.dp | `MediaProjectSheet.kt:73-142`; `MediaStudioViewModel.kt:1148-1191` |
| UX-10 | P1 | Генерация: disabled-кнопка без причины; нет статуса активной генерации (модель/время/журнал); журнал спрятан | `MediaStudioViewModel.kt:758-760`; `MediaDock.kt:147`; `MediaStudioTopBar.kt:122-128` |
| UX-11 | P1 | Аудио-слой на канвасе: transform-жесты конфликтуют с плеером/волной | `MediaCanvas.kt:787-798,818-835` |
| UX-12 | P1 | Адаптивность: фиксированные высоты листов (520/280.dp), нет проверки малых экранов/ландшафта/шрифта 1.5x; нет ограничения ширины на планшете/десктопе | `MediaHistorySheet.kt:172`; `MediaProjectSheet.kt:92` |
| UX-13 | P1 | Доступность: нет `selected`/`stateDescription` у слоёв/режимов/палитры/толщины/прозрачности; реордер только drag; нет начального/возврата фокуса у оверлеев | `MediaCanvas.kt`, `MediaLayersPanel.kt`, `MediaDrawMode.kt`, `MediaDock.kt` |
| UX-14 | P2 | Пустое состояние канваса не зависит от режима; панель слоёв пустая без подсказки | `MediaCanvas.kt:371-394`; `MediaLayersPanel.kt` |
| UX-15 | P2 | Новые элементы смещаются `list.size*32f` в двух путях (`addElement`, `importFromGallery`) и уходят за границы | `MediaStudioViewModel.kt:1255-1256,1598-1599` |
| UX-16 | P2 | Документация расходится с кодом (recenter); 452 русские строки захардкожены (локализация вне объёма); текстовые «▶»/«↗» | `docs/features/media-studio.md:185`; `MediaVideoPlayer.kt` |
| UX-17 | P1 | Ошибки §8 неполны: нет карточки ошибки на канвасе с действиями «Повторить»/«Другая модель»/«Скрыть»; файловые операции (экспорт/импорт/сохранение проекта, экспорт в галерею) не имеют индикатора выполнения и §8-обработки ошибки | `MediaCanvas.kt`, `MediaStudioScreenFull.kt:909-938`, `MediaStudioViewModel.kt:1148-1160` |
| UX-18 | P1 | Смена модели при слишком длинном тексте: снекбар с одним действием «Обрезать до лимита», нет второго «Оставить текст» (spec §17) | `MediaStudioScreenFull.kt:388-396` |

## 5. Пользовательские сценарии (целевые)

### S1. Создать проект → сгенерировать → выбрать элемент → отредактировать → экспортировать

1. Студия открывается из чата. Канвас пуст; в верхней капсуле видны «Импорт»,
   «Модели», «Проекты», «Журнал», overflow «…», на десктопе «Собрать видео» (если
   помещается); ряд режимов и чипы. Пустое состояние подсказывает действие под режим.
2. Модель выбирается в шите с поиском; промпт пишется в доке; «Создать» (52.dp).
   На канвасе — плейсхолдер «Создаю: <модель>…», над доком — строка статуса
   `модель · мм:сс · Журнал`.
3. Генерация завершилась — слой появляется, выделяется, плавающий тулбар (48.dp)
   показывает действия. Перемещение/масштаб/поворот; кнопка «Сбросить вид» с
   процентом масштаба при `scale != 1`/смещении.
4. Текст: первый тап выделяет, повторный тап/кнопка «Изменить текст» открывает
   редактор. ✓, тап по фону, выбор другого слоя и системный Back/Escape коммитят
   текст (✓-семантика, пустой слой удаляется); × откатывает к снимку и удаляет
   созданный в сессии слой. Неявной потери правок нет. Случайное удаление слоя даёт
   снекбар «Отменить».
5. «Экспорт» → диалог с превью/областью → «Сохранить в галерею»; ошибка экспорта —
   §8 с «Повторить». «Назад»/Escape закрывает верхний оверлей шаг за шагом, затем
   студию (возврат в чат).

### S2. Несколько проектов

1. «Проекты» открывает модальный шит поверх студии (затемнение, фокус внутри,
   Back/свайп/× закрывает; студия не сжимается).
2. Строка проекта открывает его (тап по строке/кнопка «Открыть»), шит закрывается,
   канвас заменяется, активный проект помечен «Открыт»; автосохранение пишется в
   файл открытого проекта (`activeProjectId`), а не в `active.potsproj`.
3. Действия строки: «Открыть», «Дублировать» (новая запись `<имя> (копия)`),
   «Переименовать» (диалог, имя 1–80 символов), «Экспортировать», «Удалить» (диалог
   подтверждения с именем).
4. «+» (новый проект): если канвас/последовательность не пусты — диалог «Создать
   новый проект? Текущий проект будет сохранён перед очисткой канваса»; после
   подтверждения текущий сохраняется явно (для именованного проекта — перезапись его
   файла `store.save(activeProjectId, snapshot)`, для `ACTIVE_ID` — `saveProjectNow()`
   новой именованной копией), сессия меняется (`beginProjectSession`), канвас пуст,
   активный id = `ACTIVE_ID`, имя по дате.
5. Удаление активного проекта: канвас очищается (как новый проект без сохранения
   удалённого), `activeProjectId = ACTIVE_ID`, имя по дате, сессия меняется.

### S3. Ошибки, офлайн, отмена

1. Нет сети: генерация падает — на канвасе появляется карточка §8 (заголовок
   «Нет связи», причина, категория) с действиями «Повторить» (тот же
   idempotency-ключ), «Другая модель» (открывает шит моделей), «Скрыть»; запись в
   журнале с бейджем ошибки и «Повторить»; промпт, параметры, референсы сохранены.
2. Активная генерация текущего проекта: кнопка «Создать» disabled с причиной
   «Идёт генерация: <модель>» и `stateDescription`; строка статуса над доком;
   переключение проекта разблокирует кнопку (штампы `t_6d2bf09f` сохраняются).
3. Отмена генерации провайдера — вне объёма (нет контракта отмены, OQ-3); локальная
   отмена операций редакторов сохраняется как есть.
4. Текст длиннее лимита после смены модели: предупреждение с двумя действиями
   «Обрезать до лимита» / «Оставить текст»; текст не теряется молча; счётчик
   `{введено}/{лимит}` в раскрытом промпте.
5. Импорт битого `.potsproj`: «Файл не читается» §8 без падения
   (`reportProjectFileUnreadable`); экспорт: индикатор на кнопке и §8-ошибка при
   отказе `saveFileToDevice`.

## 6. Целевая UX-модель

### 6.1 Оверлей-стек и Back (единый источник состояния)

- `MediaStudioScreenFull` оборачивает всё в корневой
  `Box(modifier = modifier.fillMaxSize())`: `Scaffold` внутри получает
  `Modifier.fillMaxSize()`, а оверлеи рисуются поверх как её дети. Входящий
  `modifier` (вес из `ChatScreen`) применяется к корневому `Box`, поэтому соседи
  больше не попадают в колонку чата и не сжимают студию.
- **Единственный источник состояния оверлеев** — `MediaOverlayStack` (commonMain,
  без Compose-зависимостей). Хранимый объект — в `rememberSaveable` в
  `MediaStudioScreenFull` **с отдельным saver** `MediaOverlayStackSaver` (новый
  `MediaOverlayStackSaver.kt`, `androidx.compose.runtime.saveable.listSaver<
  MediaOverlayStack, String>`: элемент списка = `"${overlay.name}|${arg ?: ""}"`;
  `restore`: неизвестные имена пропускаются, глубина обрезается до 2, пустой `arg`
  → `null`; тест восстановления `MediaOverlayStackSaverTest`). Локальные
  `showModelSheet/showHistory/showProjects/...`, `lightboxUrl`, `editAudioElement`,
  `editImageElement`, `editVideoElement`, `sequenceOpen`, `clipTrackElement`,
  `exportUi.dialogOpen` и `editingTextId` **удаляются**. `editingTextSnapshot`
  хранится в VM-транзакции текста (`beginTextEdit(layerId)`/`finishTextEdit(keep)`),
  не в Compose-состоянии.

```kotlin
enum class MediaOverlay { TextEditor, ImageEditor, VideoEditor, AudioEditor,
    Sequence, AudioClip, Lightbox, Export, CanvasPrompt, Projects, History, Models,
    Prompt, Voice, VoiceClone, Param, Aspect }

data class OverlayFrame(val overlay: MediaOverlay, val arg: String? = null)

data class MediaOverlayStack(val frames: List<OverlayFrame> = emptyList()) {
    val top: OverlayFrame?
    fun push(overlay: MediaOverlay, arg: String? = null): MediaOverlayStack
    fun pop(expected: MediaOverlay? = null): MediaOverlayStack // удаляет верхний, только если он expected
    fun contains(overlay: MediaOverlay): Boolean
}
```

- `arg` — id слоя/элемента (`TextEditor` — id `TextLayer`, `ImageEditor`/`VideoEditor`/
  `AudioEditor`/`Lightbox` — id элемента, `AudioClip` — id `AudioLayer`). Сами
  элементы читаются из `elements` по id; если элемент удалён — `pop` соответствующего
  кадра.
- **Правила переходов (зафиксированы, тестируются):**
  - Модальные оверлеи: все, кроме `TextEditor` (текстовая панель — часть `bottomBar`,
    а не модальный слой).
  - `push(x)` при пустом стеке — `[x]`.
  - `push(x)` при `top == TextEditor`: вызывающий код сначала выполняет
    `finishTextEdit(keep = true)`; на уровне стека `TextEditor` заменяется на `x`
    (`[x]`, глубина 1).
  - `push(TextEditor)` при непустом стеке (top — модальный) — **no-op**: стек не
    меняется; UI не открывает редактор, пока открыт модальный оверлей (все точки
    входа в редактор — канвас, тулбар, «Добавить текст» — доступны только при
    пустом стеке).
  - `push(CanvasPrompt)` при `top == Export` — кладёт поверх: `[Export, CanvasPrompt]`
    (единственная вложенная пара; выбор/закрытие возвращает в `Export`).
  - `push(CanvasPrompt)` при `top == CanvasPrompt` — no-op.
  - `push(x)` (x ≠ CanvasPrompt) при `top == CanvasPrompt` — заменяет **весь стек**
    на `[x]` (и `CanvasPrompt`, и `Export` закрываются).
  - `push(x)` при `top` — модальный (не `TextEditor`, не пара выше) — заменяет
    верхний кадр на `x`: `[x]` (глубина 1).
  - `push(x)` при `top == Export` и `x != CanvasPrompt` — заменяет `Export` на `x`:
    `[x]`.
  - `pop(expected = null)` удаляет верхний кадр; `pop(expected = y)` удаляет верхний
    только если `top.overlay == y`, иначе no-op; `pop` на пустом — no-op.
  - Максимальная глубина стека — 2 (`[Export, CanvasPrompt]`); инвариант проверяется
    тестом.
- **Back/Escape:**
  - Android, корневой обработчик в `MediaStudioScreenFull`:
    `PlatformBackHandler(enabled = stack.frames.isNotEmpty()) { closeTop() }` и при
    пустом стеке `PlatformBackHandler(enabled = true) { closeTop() }`, где `closeTop`
    на пустом стеке вызывает `onExitStudio()` (параметр `MediaStudioScreenFull`).
  - `ModalBottomSheet` (`properties = ModalBottomSheetProperties(
    shouldDismissOnBackPress = true, shouldDismissOnClickOutside = true)`, конструктор
    `(boolean, boolean)` проверен в M3 1.10.0-alpha05) и `Dialog`
    (`DialogProperties(dismissOnBackPress = true, dismissOnClickOutside = false)`)
    получают системный Back в своём окне и вызывают `onDismissRequest = { stack.pop(expected = overlay) }`.
    `pop(expected)` идемпотентен: если кадр уже снят — no-op; корневой
    `PlatformBackHandler` в это время не вызывается на Android (событие потребляет
    окно диалога/шита) — проверяется ручным чек-листом на устройстве.
  - Desktop: один `Modifier.onPreviewKeyEvent` на корневом `Box`: `Escape` →
    `closeTop()` и `return true` (потребление, без двойного закрытия); при
    `TextEditor` — коммит; существующий `onPreviewKeyEvent` в `MediaPromptSheet`
    обрабатывает только `Ctrl+Enter` (`:82-90`) — оставить его; Escape-ветку не
    добавлять (Escape закрывает верхний оверлей через корневой обработчик). Android-жест «Назад» на
    desktop-тесте не воспроизводится — Compose-часть закрывается тестами стека,
    ручной пункт вынесен в приёмку (критерий 1).
  - iOS/wasmJs: `PlatformBackHandler` — no-op; закрытие кнопками/жестами, явное
    ограничение.
- **Список overlay-поверхностей:** шиты (Модели, История, Проекты, Промпт, Голос,
  Клон голоса, Параметры, Соотношение) — `ModalBottomSheet`; диалоги (Экспорт,
  Вопрос по канвасу) — `Dialog` с `usePlatformDefaultWidth = false` и ограничением
  ширины 420.dp; полноэкранные редакторы и лайтбокс — `MediaFullScreenOverlay`
  (scrim + `Surface(fillMaxSize)` + `PlatformBackHandler(enabled = true)` +
  кнопка закрытия 44.dp); `MediaProjectSheet` переводится на `ModalBottomSheet`.

### 6.2 Верхняя капсула и нижний док

- Шеврон `expanded` удаляется. Всегда видимые действия и адаптация по ширине
  (матрица для теста W4):
  | Ширина | Видимо в капсуле | В overflow «…» |
  |---|---|---|
  | ≥ 600 dp | Импорт, Модели, Проекты, Журнал, Собрать видео (desktop) | Рисовать, Текст |
  | 420–599 dp | Импорт, Модели, Проекты, Журнал | Рисовать, Текст, Собрать видео |
  | < 420 dp (вкл. 320 dp) | Импорт, Модели, Проекты, «…» | Рисовать, Текст, Собрать видео, Журнал |
  - Ёмкость капсулы: 48.dp высоты, кнопки — хит-бокс 44.dp (визуал 36.dp: внутренний
    `Box(36.dp)`), иконка 20.dp; строка капсулы содержит Потсика (72dp) + действия
    44dp + overflow 44dp; на 320dp: 72 + 3×44 + 44 = 248dp ≤ 320dp. Чип модели в
    строку капсулы не входит — он во втором ряду (ряд чипов, `heightIn(min = 44.dp)`,
    горизонтальный скролл). Overflow гарантирует не менее 3 видимых основных действий.
  - «Журнал» в overflow на узких экранах сохраняет бейдж активных в самом overflow
    (маленькая точка/число на «…»), тест проверяет наличие `Журнал` в меню.
  - Источник ширины — `BoxWithConstraints.maxWidth` внутри `MediaStudioTopBar`
    (не `LocalConfiguration`, который не меняется в тестах): тест оборачивает
    `MediaStudioTopBar` в `Box(Modifier.requiredSize(...))` и проверяет состав кнопок.
- Тач-цели: единый обязательный минимум **44.dp** по обеим осям для всех
  интерактивных контролов (топбар, overflow, чипы, сегменты, док, референс, журнал,
  плеер, диалоги, палитра, проекты); плавающий тулбар слоя сохраняет 48.dp (норма
  `t_869c0cf9`). Визуальный размер иконок/капсул не растёт — хит-бокс расширяется
  до 44.dp (`Modifier.size(44.dp)` + внутренний визуальный элемент/`minimumInteractiveComponentSize`).
  Чипы: `min height 44.dp` (визуально 32-36.dp), скролл второго ряда остаётся.
- Чип модели показывает человекочитаемое имя `modelDisplayName(model.id)` (чистая
  функция в `MediaModels.kt`/`MediaModelSheet.kt`: `id.split('-', '_')` → слова с
  заглавной буквы + словарь аббревиатур `gpt→GPT, tts→TTS, stt→STT, hd→HD, api→API,
  ai→AI`, напр. `gpt-image-2` → `GPT Image 2`; `MediaModel` не имеет поля `name`),
  не сырой id; выбранные значения в `contentDescription` чипов.
- Recenter/зум: при `canvasScale != 1f || canvasOffset != Offset.Zero` в правом
  нижнем углу канваса (над доком, с отступом 8.dp, не перекрывая тулбар слоя — тулбар
  клампится по `safeArea`) — кнопка 44.dp с иконкой и текстом процента
  (`(canvasScale * 100).roundToInt()%`), `contentDescription = "Сбросить масштаб и
  положение, <N>%"`; `onClick = resetView` (сброс scale=1, offset=0, `dropRegion`);
  двойной тап по фону сохраняется.
- Undo/redo: две кнопки 44.dp на правом краю нижнего дока (ряд над полем промпта),
  `enabled = canUndo/canRedo`, иконки Отмена/Повтор, `contentDescription`
  «Отменить»/«Повторить»; в `MediaDrawMode` локальная отмена штриха остаётся на
  своей кнопке.

### 6.3 Канвас, слои, выделение

- Один тап по любому слою (включая текст) — выделение; повторный тап по уже
  выделенному тексту или кнопка «Изменить текст» (`Edit`, 48.dp) — редактор.
  Открытие редактора выделяет слой и вызывает VM `beginTextEdit(id)` (снимок для × и
  undo-транзакция). Закрытие — единая VM-функция `finishTextEdit(keep: Boolean)`:
  `keep = true` (✓, тап по фону, выбор другого слоя, Back/Escape) — коммит, пустой
  текст удаляется; `keep = false` (×) — откат к снимку, созданный в сессии пустой
  слой удаляется. UI после `finishTextEdit` делает `stack.pop(TextEditor)`.
  Правки никогда не теряются при уходе из редактора иначе как явным ×.
- Аудио-слой: transform-жесты отключены безусловно (`transformEnabled = false`):
  выделение, плавающий тулбар (плеер/сохранить/удалить), внутренний плеер; масштаб
  и поворот недоступны (их нет и в наборе действий аудио); позиционирование — по
  центру/каскаду при добавлении. Перемещение аудио-карточки — не входит в 3.27.1.
- Плавающий тулбар: «Выше по слоям»/«Ниже по слоям» двигают слой на ±1
  (`movedBy(id, delta)`); на границе — no-op; «Наверх»/«Вниз» — отдельные пункты
  overflow, вызывающие `toTop`/`toBottom`. Подписи совпадают с семантикой.
- Undo/redo канваса:
  - Снимок = `UndoEntry(elements: List<CanvasLayer>, selectedId: String?, token: String?)`,
    глубина 30; чистая логика стека — в `MediaUndo.kt`
    (`class MediaUndoHistory(limit = 30)`), VM делегирует ей.
  - Транзакции: `beginTransform(id)` перед жестом move/scale/rotate и
    `endTransform()` после; `beginTextEdit(id)` / `finishTextEdit(keep: Boolean)`;
    стирание — `beginErase()`/`endErase()`; штрих (`addStroke`) и стрелка — одна
    запись на завершённый элемент; дискретные действия (`applyAction`, `addElement`,
    `importFromGallery`, `placeOnCanvas`, `addEditedAudioElement`) пушат снимок до
    изменения.
  - `txnDepth` — счётчик вложенности; каждая мутация, вызванная вне транзакции,
    закрывает её сама (`txnDepth` не остаётся >0 между событиями): `begin*`/`end*`
    парные, а `select`, `applyAction`, `finishTextEdit`, `undo`/`redo` вызывают
    внутренний `closeOpenTransaction()` (если `txnDepth > 0` — сбрасывает в 0,
    закрыв начатый снимок). Отменённый системой жест закрывается `endTransform()`/
    `endErase()` (снимок остаётся, undo вернёт состояние до жеста).
  - Непрерывные жесты не создают запись на кадр: между `begin*` и `end*` снимок не
    пушится.
  - Сетевые генерации и операции журнала не трогают undo; добавление готового
    результата на канвас (`addElement` / `placeOnCanvas` / `addEditedAudioElement`) —
    обычная мутация элементов, создаёт **одну** запись undo (инвариант 3).
  - `applyProject`, `newProject`, `importProject` и удаление активного проекта
    очищают undo/redo (`clearUndoHistory`).
  - Удаление слоя: `applyAction(Delete)` пушит снимок с токеном
    `delete:<layerId>:<nonce>`; `DeletedInfo(layerId: String, title: String,
    token: String)` хранится в VM (`lastDeleted`); UI показывает снекбар «Элемент
    удалён» с действием «Отменить» (5 с); `undoLastDeletion(token)` отменяет, только
    если `lastDeleted?.token == token` и вершина undo-стека совпадает (после других
    действий — no-op). `selectedId` сбрасывается.
- Авто-размещение новых элементов: чистая функция
  `internal fun autoPlacePosition(sizePx: IntSize, index: Int, viewportPx: IntSize,
  offsetPx: Offset): Offset` (px координатного пространства канваса; `index =
  elements.size` до добавления): если `viewportPx == IntSize.Zero` →
  `Offset(index * 32f, index * 32f)`; иначе
  `x = viewportPx.width / 2f - offsetPx.x - sizePx.width / 2f + (index % 6) * 24f`,
  `y` аналогично, кламп `x.coerceAtLeast(0f)`, `y.coerceAtLeast(0f)`. Покрывает оба
  пути: `addElement` (вкл. `placeOnCanvas`) и `importFromGallery`; импорт `.potsproj`
  сохраняет координаты файла. Размеры берутся из `canvasViewport`/`canvasOffset` в
  `MediaStudioScreenFull` (передаются в VM как аргументы `addElement`/`importFromGallery`
  или сохраняются в VM через `setCanvasViewport(IntSize, Offset)`).

### 6.4 Генерация и ошибки

- Над доком — строка статуса активной генерации текущего проекта
  `MediaGenerationStatusRow(generation: ActiveGeneration, elapsedLabel: String,
  onOpenHistory: () -> Unit)` (спиннер, `modelDisplayName(generation.modelId)`,
  `mm:ss`, `TextButton("Журнал")` 44.dp → `stack.push(History)`).
  **Владелец состояния — VM:** `data class ActiveGeneration(jobId: String,
  modelId: String, startedAtMs: Long)`; `val currentActiveGeneration:
  StateFlow<ActiveGeneration?>` — первый активный job/запись текущей проектной
  сессии или `null` (обновляется в местах изменения `_jobs`/`history`);
  `elapsedLabel` считает UI (`LaunchedEffect` с 1-секундным тиком, старт от
  `startedAtMs`, при `null` — скрыто). Показывается одна активная генерация (при
  `isGenerationBusy` одновременно активна одна; счётчик «N активных» не нужен).
- Кнопка «Создать» при `isGenerationBusy()` — `enabled = false`, подпись/подсказка
  «Идёт генерация: <модель>» (`modelDisplayName(currentActiveGeneration.modelId)`),
  `semantics { stateDescription = "Идёт генерация: <модель>" }`, рядом строка
  статуса. Причина всегда видна.
- Плейсхолдер слоя: «Создаю: <модель>…», `clickable` → `stack.push(History)`.
- Ошибка генерации (§8): **владелец — VM:** `data class MediaGenerationErrorUi(val
  jobId: String, val modelId: String, val info: MediaErrorInfo, val promptPreview:
  String)` (`promptPreview` — первые 120 символов промпта генерации из журнала,
  `entry.prompt.take(120)`); `val lastGenerationError:
  StateFlow<MediaGenerationErrorUi?>` (выставляется при переходе текущей генерации в
  Failed; сбрасывается `fun dismissGenerationError(jobId: String)` и при старте новой
  генерации/повторе); `onRetry` вызывает существующий `viewModel.repeat(localId)`
  (тот же idempotency-ключ). На канвасе вместо плейсхолдера —
  `MediaCanvasErrorCard(error: MediaGenerationErrorUi, onRetry, onAnotherModel,
  onDismiss)` (фон `errorContainer`, иконка §9 `error.svg`, заголовок/деталь/категория
  из `MediaErrorInfo`, **миниатюра промпта** — `promptPreview` в `Surface(surfaceVariant)`
  две строки с `ellipsis`, spec §8: «видно, что именно не удалось», кнопки
  «Повторить», «Другая модель» → `stack.push(Models)`, «Скрыть» →
  `dismissGenerationError`); запись журнала с бейджем и «Повторить»; промпт,
  параметры, референсы не очищаются
  (инвариант).
- Файловые операции: **владелец — VM:** `val isFileOpRunning: StateFlow<Boolean>`,
  `val fileOpError: StateFlow<MediaErrorInfo?>`, `val fileOpDone: StateFlow<Int>`
  (счётчик успехов для снекбара), `fun clearFileOpError()`.
  Наблюдаемый `isFileOpRunning` и индикатор — только у suspend-операций записи на
  устройство (`viewModelScope.launch`: `exportProjectToDevice(id)`,
  `exportActiveProjectToDevice()`, существующие `saveToGallery`/`exportToGallery`/
  `exportCanvasToGallery`); локальные синхронные операции store
  (`saveProjectNow`/`duplicateProject`/`renameProject`/`deleteProject`/`importProject
  (bytes)`) индикатор не показывают (флаг не выставляется). Ошибка → §8:
  `fileOpError` / `_error` с `mediaErrorInfo(cause)` (`media/MediaErrors.kt:41`) или
  `mediaStorageError()` (`:82`); успех экспорта → снекбар «Файл сохранён»; промпт и
  канвас не сбрасываются. Детали — W12.
- Отмена генерации провайдера — вне объёма (OQ-3).

### 6.5 Проекты (соответствие spec §12)

- `MediaProjectSheet` — `ModalBottomSheet(onDismissRequest = { stack.pop(expected = Projects) })`
  с заголовком «Проекты» (`Modifier.semantics { heading() }`), `LazyColumn` без фиксированной высоты (максимум 0.85
  экрана), `contentPadding` под навигацию; закрытие ×/свайп/Back.
- Действия шапки: «+» (`onNewProject`) и «×»; ряд/меню: «Сохранить копию» (вызывает
  `saveProjectNow()` — именованная копия текущего состояния, новый id, новая запись
  становится активной: `activeProjectId = newId`), «Экспорт .potsproj», «Импорт».
  Подпись «Сохранить копию» отличается от «Дублировать» в строке проекта
  (`duplicateProject(id)` — копия указанного проекта без переключения активного).
- Строка проекта: миниатюра 48×48.dp — источник `projectCovers: StateFlow<Map<String,
  String>>` в VM (кэш `coverLocalPath(id): String?`; заполняется в `refreshProjects()`:
  для каждого `MediaProjectMeta` `store.load(id)` в `viewModelScope.launch(Dispatchers.
  Default)` → `localPath`/`localPaths.firstOrNull()` первого image/video элемента;
  `MediaProjectMeta` не меняется). UI: `localPath != null` → `decodeToImageBitmap`
  → `Image`; `null` → плейсхолдер `Icons.Filled.Image`. Клик по строке или кнопка
  «Открыть» (44.dp) — открыть; бейдж «Открыт» при `activeProjectId == project.id`;
  меню «⋮» 44.dp: «Дублировать», «Переименовать», «Экспортировать», «Удалить»
  (кнопки 44.dp).
- VM:
  - `activeProjectId: StateFlow<String>` (`ACTIVE_ID` или uuid); обновляется в
    `openProject` (= id), `saveProjectNow`/`importProject` (= новый id),
    `newProject`/удалении активного (= `ACTIVE_ID`).
  - **Автосохранение (spec §12):** `saveActiveSnapshot()` пишет снимок в
    `activeProjectId` (если открыт именованный проект — перезапись его файла
    `store.save(activeProjectId, snapshot)`, иначе — `ACTIVE_ID`); поэтому правки,
    сделанные после `openProject(id)`, сохраняются в файл проекта, и повторное
    открытие их видит. `newProject()` перед очисткой явно сохраняет текущее
    состояние в `activeProjectId` (для именованного — перезапись файла, для `ACTIVE_ID`
    — новый именованный файл через `saveProjectNow()`).
  - `renameProject(id, newName): Boolean` — `trim`, непустое, ≤ 80 символов; обновляет
    `name`/`updatedAtMs`, сохраняет файл (при ошибке записи — §8 Storage/File).
  - `duplicateProject(id): String?` — загружает проект, сохраняет под новым uuid с
    именем `"<name> (копия)"` (если имя уже занято — добавляется номер «(копия 2)»),
    возвращает новый id, активный не меняет; `saveProjectNow()` — копия текущего
    состояния с новым uuid, новая запись становится активной (`activeProjectId =
    newId`).
  - `deleteProject(id)`: если `id == activeProjectId` — очистить канвас и
    последовательность, `beginProjectSession()`, `activeProjectId = ACTIVE_ID`,
    имя по дате, `saveActiveSnapshot()`; иначе — только удалить файл; затем
    `refreshProjects()`.
  - Сортировка — по `updatedAtMs` убыв. (как в `MediaProjectStore.list()`); дубли имени
    допустимы, различаются id.
  - `newProject()`: см. единое правило сохранения выше (`:649-655`) — перед очисткой
    сохраняет текущее состояние в `activeProjectId` (именованный проект — перезапись
    его файла `store.save(activeProjectId, snapshot)`, `ACTIVE_ID` — новый именованный
    файл через `saveProjectNow()`), затем `beginProjectSession()`, очищает канвас,
    `activeProjectId = ACTIVE_ID`.
- UI-подтверждения: «+» при непустом канвасе → `AlertDialog` «Создать новый проект?»,
  текст «Текущий проект будет сохранён перед очисткой канваса.», кнопки «Создать» /
  «Отмена»; удаление → `AlertDialog` «Удалить проект «<имя>»?», кнопки «Удалить» /
  «Отмена»; переименование → `AlertDialog` с `OutlinedTextField` (initial = имя,
  `confirmEnabled = trimmed.isNotEmpty()`).
- Экспорт/импорт (spec §12): «Экспорт .potsproj» — существующий JSON v3 (один файл),
  состояние загрузки/ошибки — §6.4. Вариант «со связанными медиа» (zip) — **OQ-10,
  вне 3.27.1**: в commonMain нет multiplatform-zip (`java.util.zip` только в
  jvm/android), добавление зависимости или `expect/actual`-кодека — отдельная карточка.
  Импорт JSON проверяет `schemaVersion`; неизвестная версия → существующая ошибка
  `UnsupportedVersion` (`media/MediaProject.kt:172-176`, detail «Проект создан версией
  … схемы…»), отображается карточкой §8 «Формат не поддерживается» (текст детали →
  из `UnsupportedVersion`, не новый литерал). Схема `.potsproj` (`schemaVersion` 3) не
  меняется.

### 6.6 Шиты, диалоги, редакторы

- Все шиты — `ModalBottomSheet` с `sheetState`, `paneTitle`, максимальной высотой
  0.85 экрана и внутренним `LazyColumn`/скроллом; закрытие по скриму/Back/кнопке.
- `MediaModelSheet`: `LazyColumn` с `key = { it.id }`; `OutlinedTextField` поиск по
  `id`, `modelDisplayName(id)`, `note`, `task` (`singleLine`, `trailingIcon`
  «Очистить»); секции: «Текущая модель», «Голос»/«Музыка»/«Эффекты» для аудио
  (существующее деление по `audioFlowModels`), для изображения/видео — без секций,
  порядок каталога; строка: `modelDisplayName(model.id)` (чистая функция из §6.2),
  вторая строка `model.note ?: model.task ?: model.unit`, `PriceBadge`; выбранная —
  `selected = true`; смена модели, сбросившая непустые параметры, показывает снекбар
  «Параметры сброшены под модель».
- `MediaHistorySheet`: `LazyColumn` с `Modifier.fillMaxHeight(0.85f)` (без 520.dp),
  действия 44.dp, «Повторить» у неудачных записей, подтверждение удаления остаётся.
- `MediaExportDialog`: `DialogProperties(usePlatformDefaultWidth = false)`, `Surface`
  шириной до 420.dp, `verticalScroll`, кнопки 44.dp; «Спросить модель» пушит
  `CanvasPrompt` поверх `Export` (стек), закрытие возвращает в экспорт.
- `MediaCanvasPromptDialog`: `Dialog`, `Surface` до 420.dp, закрытие 44.dp.
- Полноэкранные редакторы/лайтбокс: `MediaFullScreenOverlay` (scrim 0.55–0.92,
  `Surface(fillMaxSize)`, `PlatformBackHandler(enabled = true) { onDismiss() }`,
  кнопка закрытия 44.dp); внутри сохраняются существующие прогресс/отмена/§8-ошибки.
  Лайтбокс: тап по фону закрывает; редакторы — только кнопка/Back.
- `MediaTextPanel`: три ряда, ✓/× 44.dp, `PanelIcon` 44.dp; Back/Escape/фон —
  коммит; × — откат.
- Закрытие любого шита/диалога: `stack.pop(expected = overlay)` — не сбрасывает
  нижележащие кадры.

### 6.7 Модель текста и лимиты (spec §17)

- Смена модели при `prompt.length > limit`: показывается `AlertDialog` с заголовком
  «Текст длиннее лимита выбранной модели» и **двумя** действиями: «Обрезать до
  лимита» (вызывает `setDraft(..., prompt.take(limit))`) и «Оставить текст» (просто
  закрыть: текст остаётся, отправка disabled до сокращения). Текст не обрезается
  автоматически; диалог показывается один раз на смену модели, пока текст не
  изменён.
- Счётчик `{введено}/{лимит}` в раскрытом промпте (`MediaPromptSheet`,
  `supportingText`) и в доке (`overLimitNote`); при `overLimit` «Создать» disabled.
- Черновики промптов по режиму/флоу сохраняются (существующее поведение VM);
  ошибки их не очищают.

### 6.8 Доступность

- Тач-цели ≥ 44.dp (инвариант 6), зазор между соседними основными кнопками ≥ 8.dp.
- Семантика: `Role.Button` у кастомных кликабельных (слои канваса, `OpacityRail`,
  чипы); `InkSwatch`/`WidthPreset` — `Role.RadioButton`, `ModeSegment` —
  `Role.Tab`; `selected = true` у выбранного слоя/модели/режима/цвета/толщины;
  `stateDescription` («Прозрачность N%» у прозрачности, «скрыт», «Идёт генерация: <модель>» —
  единый регистр с §6.4/критерием 4); `contentDescription` у всех иконок, включая
  закрытие диалогов, «Спросить модель», «▶»→«Воспроизвести»/«Пауза», «↗»→«Открыть
  во внешнем плеере».
- Реордер слоёв: `customActions` «Выше»/«Ниже» у строки слоя (плюс существующий
  drag); перетаскивание остаётся.
- Фокус: для шитов/диалогов/редакторов — начальный фокус на первом действии/поле
  (`FocusRequester` + `LaunchedEffect` после появления) и возврат фокуса на
  кнопку-источник при закрытии (`FocusRequester` хранит триггер; список триггеров:
  кнопки топбара Импорт/Модели/Проекты/Журнал/overflow; «Журнал» дока/статус-строки;
  чипы дока: модели, параметров, аспекта, голоса (для Prompt/Param/Aspect/Voice/
  VoiceClone); «Другая модель» карточки ошибки; элементы канваса — без возврата,
  фокус уходит на кнопку тулбара/топбара). На Android окно `Dialog`/`ModalBottomSheet`
  удерживает фокус нативно; на desktop полный focus trap не гарантируется
  (задокументировано в OQ-9); критерий 10 проверяет начальный фокус и возврат на
  desktop-тесте.
- Управление клавиатурными шорткатами: флаг `isTextFieldFocused` — **один
  `MutableState<Boolean>` в `MediaStudioScreenFull`** (не VM), выставляется
  `onFocusChanged` в `MediaTextPanel`, поле поиска `MediaModelSheet`, поле промпта в
  `MediaDock` (`MediaDock.kt:81`) и в `MediaPromptSheet` (`MediaPromptSheet.kt:75`)
  (колбэк `onTextFieldFocusChanged: (Boolean) -> Unit` прокидывается в эти
  composable из `MediaStudioScreenFull`; объявление колбэка — в W1, подключение не
  привязывает W6 к W10); при `true` `Ctrl+Z`/`Ctrl+Shift+Z` уходят полю.
- `paneTitle` на контейнере шита (`Modifier.semantics`); `semantics { heading() }` у заголовков; у
  отключённых кнопок причина в `stateDescription`.
- Шрифт `fontScale = 1.5`: заголовки/кнопки не обрезаются (maxLines/ellipsis);
  проверка тестами W9.

### 6.9 Десктоп-среда и темы

- Десктоп-первый ввод (spec §0 п.4): `Modifier.handCursor()` на всех кликабельных
  поверхностях (топбар, чипы, сегменты, канвас-слои, строки списков, `OpacityRail`,
  шиты, кнопки редакторов); hover-состояние у кастомных кликабельных — фон
  `onSurface.copy(alpha = 0.08f)` при наведении (`Modifier.hoverable` +
  `collectIsHoveredAsState`); Material-кнопки (`IconButton`, `Button`) получают
  hover из M3 автоматически — проверить, что кастомные `Surface.clickable` закрыты
  hover-слоем.
- Клавиатура (desktop): `Ctrl+Z` — undo, `Ctrl+Shift+Z`/`Ctrl+Y` — redo, `Escape` —
  закрыть верхний оверлей (коммит текста), `Ctrl+Enter` — отправка в раскрытом
  промпте (уже есть), `Tab`/`Shift+Tab` — фокус между контролами, `Enter` на
  кнопке/строке. Шорткаты отключены, когда фокус в текстовом поле (кроме
  `Ctrl+Z` внутри поля — пусть работает нативная отмена поля; `Ctrl+Z` вне поля —
  undo канваса).
- Темы: захардкоженные цвета допустимы только в явном allowlist (список
  «файл:линия» фиксируется в W13 после правок). База (текущий код, §3.7): 21 литерал
  в 8 файлах. После W: те же категории − кноб `MediaLayersPanel.kt:525` (переводится
  на `colorScheme`) + scrim `MediaFullScreenOverlay.kt` (0.55/0.92).
  Категории: контентные палитры чернил (`DRAW_COLORS` 5, `TextInkColors` 3 — выбор
  пользователя), фон экспортируемого изображения (`CanvasExport.kt:97-98`),
  шахматка альфа-превью (`MediaExportDialog.kt:412-413`), штрихи `EraserIcon`
  (`MediaDrawMode.kt:394,408,417` — `ImageVector`, тинтуется), scrim/затемнения
  (`MediaCanvas.kt:635`, `MediaStudioScreenFull.kt:1033`, белые иконки лайтбокса
  `:1064,1068`, `MediaVideoEditorSheet.kt:436`, новый `MediaFullScreenOverlay.kt`).
  Кноб рельса прозрачности (`MediaLayersPanel.kt:525`) переводится на цвет из
  `MaterialTheme.colorScheme` (`surface`/`onSurface` по контрасту с треком). Новые
  UI-элементы используют только `MaterialTheme.colorScheme`/`potsAdaptiveCardColors()`
  (кроме перечисленных scrim/контентных цветов). Проверка светлой и тёмной темы:
  desktop-прогон/скриншоты ключевых экранов (студия, шит моделей, проекты, экспорт,
  лайтбокс) — чек-лист W13; при отсутствии возможности фиксируется как непроверенное.

## 7. Инварианты

1. **Один стек оверлеев.** Единственный источник модальных поверхностей —
   `MediaOverlayStack` (17 значений enum); локальных флагов этих поверхностей нет.
   Исключения (явно): кратковременные `AlertDialog`-подтверждения — `limitDialog`
   (лимит текста, W6) и `projectDialog`/`ProjectDialog` (переименование/удаление/новый
   проект, W7), а также состояние `isTextFieldFocused` (W10) — не оверлеи, в стек не
   входят; их сброс гарантируется закрытием соответствующего экрана (`limitDialog` —
   при смене текста/модели/закрытии входа; `projectDialog` — при закрытии `Projects`).
   Максимальная глубина 2, единственная вложенная пара — `Export → CanvasPrompt`;
   `TextEditor` не сосуществует с модальными.
2. **Back-семантика.** Android: каждый кадр закрывается одним Back (через
   `onDismissRequest` окна или корневой `PlatformBackHandler` для полноэкранных
   оверлеев и выхода в чат). У полноэкранных оверлеев Back обрабатывает внутренний
   `PlatformBackHandler` в `MediaFullScreenOverlay` (потребляет событие); корневой
   обработчик — fallback и при потреблении внутренним не вызывается — двойного
   закрытия нет. desktop: Escape потребляется одним обработчиком и закрывает ровно
   один кадр. Закрытие верхнего кадра не меняет нижние.
3. **Обратимость.** Удаление слоя подтверждается/отменяется снекбаром с токеном
   конкретного удаления; удаление проекта — диалогом с именем (spec §12); undo-стек
   покрывает все мутации элементов (вкл. добавление результата генерации), глубиной
   30; сетевые генерации и журнал undo-стек не трогают; жесты и сессии текста дают
   по одной записи на транзакцию; смена/удаление/импорт проекта очищают историю.
4. **Текст.** `selectedId` указывает на существующий слой или `null`; удаление/скрытие/
   импорт его очищают. Текстовый редактор открывается только для `TextLayer`;
   ✓/Back/Escape/фон/выбор другого слоя коммитят (пустой текст удаляется), ×
   откатывает к снимку; неявной потери правок нет.
5. **Генерация.** `isGenerationBusy()` учитывает только текущий проект (штампы
   `t_6d2bf09f` сохраняются); причина блокировки всегда видна; статус активной
   генерации виден над доком; ошибка — §8-карточка на канвасе с «Повторить»/«Другая
   модель»/«Скрыть»; ввод не очищается.
6. **Тач-цели.** Каждый интерактивный контрол имеет хит-бокс ≥ 44.dp по обеим осям;
   плавающий тулбар слоя — 48.dp (норма `t_869c0cf9`).
7. **Семантика.** У каждой иконки-кнопки `contentDescription`; у выбранных
   состояний `selected`/`stateDescription`; у disabled — причина; у строки слоя —
   `customActions` реордера.
8. **Формат.** Схема `.potsproj` (`schemaVersion` 3) и сетевые контракты не
   меняются; `ACTIVE_ID="active"`; импорт/экспорт остаются совместимыми.
9. **Регрессии.** Тесты `t_6d2bf09f` (`MediaStudioProjectIsolationWiringTest`) и
   `t_869c0cf9` (`MediaCanvasToolbarGeometryTest`, `MediaCanvasToolbarUiTest`) зелёные;
   тулбар слоя остаётся вне масштабируемого узла с 48.dp кнопками.
10. **Производительность.** Списки моделей/истории/проектов — `LazyColumn` с `key`;
    undo-снимок — копия списка ссылок, не на кадр жеста; тяжёлых вычислений в
    композиции нет.
11. **Совместимость с §0/§9/§12/§17 спеки.** Десктоп-ввод (`handCursor`, hover,
    шорткаты), иконки новых/изменяемых действий по §9 (или документированное
    исключение), проекты по §12 (автосохранение, «Дублировать», переименование,
    подтверждение удаления), предупреждение о лимите с двумя действиями.

## 8. Доступность: отображение в план

Каждое требование §6.8 имеет пакет и проверку:

| Требование | Пакет | Проверка |
|---|---|---|
| Тач-цели ≥ 44.dp, зазор ≥ 8.dp | W4, W9, W10 | `MediaStudioTouchTargetTest` (bounds semantics) |
| `contentDescription`/`selected`/`stateDescription`/`customActions` | W10 | `MediaAccessibilityUiTest` |
| Реордер с TalkBack (`customActions`) | W10 | `MediaAccessibilityUiTest` |
| Начальный фокус и возврат фокуса на desktop+Android | W10 | `MediaAccessibilityUiTest` (desktop: `SemanticsProperties.Focused`) |
| `paneTitle`/`heading()` | W1, W10 | UI-тест семантики шита |
| `fontScale=1.5` без обрезаний | W9 | `MediaStudioAdaptiveUiTest` |
| Контраст/светлая-тёмная тема | W13 | офлайн-чек-лист+скриншоты (ограничение: нет устройства) |
| Focus trap | Android — нативно окном Dialog/ModalBottomSheet; desktop — не гарантируется (OQ-9) | явно вне критериев, кроме начального/возврата фокуса |

## 9. Критерии приёмки

План считается реализованным, когда:

1. **Оверлеи и Back (UX-01, UX-02).** Compose-тест `MediaProjectSheetUiTest`:
   открытие шита проектов не меняет bounds канваса/топбара (студия не сжата), шит
   имеет `paneTitle`, overlay поверх студии. `MediaOverlayStackTest` (commonTest,
   обязателен в CI): все правила §6.1 (пустой/модальный/`Export`/`CanvasPrompt`
   стек, `push(Models)` при `[Export, CanvasPrompt]` → `[Models]`, `push(CanvasPrompt)`
   при `[Export, CanvasPrompt]` → no-op, `push(TextEditor)` при модальном → no-op,
   `push(x)` при `TextEditor` → `[x]`, глубина ≤ 2, `pop(expected)` идемпотентен).
   `MediaOverlayStackSaverTest` (desktopTest): сохранение/восстановление стека
   (вкл. `Export|CanvasPrompt` и arg, неизвестное имя, глубина >2 обрезается).
   `MediaStudioOverlayWiringTest`: открытие/закрытие каждого шита/диалога/редактора
   идёт через стек; локальных флагов модальных поверхностей нет (проверка ревью по
   списку символов; явные исключения — §7 инв. 1: `limitDialog`, `projectDialog`,
   `isTextFieldFocused`); Ручной чек-лист Android (вне CI, в отчёте исполнителя): Back в каждом
   оверлее → закрывает верхний, Back на студии → возврат в чат; Escape на desktop
   закрывает верхний и коммитит текст (`MediaStudioOverlayBackTest`).
2. **Обратимость (UX-03).** `MediaUndoHistoryTest` (commonTest, чистая
   `MediaUndoHistory`): лимит 30, coalesce по транзакции, токены, clear. VM-тест
   `MediaStudioUndoViewModelTest` (desktopTest, фикстура `MediaStudioVmFixture` —
   см. «Тестовый харнесс» ниже): один drag move = 1 запись undo; scale/rotate той же
   транзакции = та же запись; отдельные жесты = разные записи; штрих = 1 запись;
   стирание-жест = 1 запись; удаление слоя → `undo()` возвращает слой на прежний
   индекс и `selectedId`; `redo()` повторяет; добавление результата генерации
   (`addElement`/`placeOnCanvas`) = 1 запись; сетевые операции записей не создают;
   `undoLastDeletion(token)` no-op после другого действия; `applyProject`/`newProject`
   очищают историю. UI-тест `MediaStudioUndoUiTest`: снекбар «Элемент удалён» с
   «Отменить» восстанавливает слой. `MediaProjectSheetUiTest`: диалог удаления
   проекта с именем.
3. **Текст (UX-04).** `MediaTextSelectionUiTest`: тап по тексту выделяет (редактор
   не открыт); повторный тап и кнопка «Изменить текст» открывают редактор; непустой
   текст сохраняется при ✓/тапе по фону/выборе другого слоя/Back/Escape и
   откатывается к снимку при × (assert: текст и `fontId/size/color/align/width`
   равны снимку); пустой слой удаляется при ✓/фоне/Back/Escape/другом слое; текст
   не теряется без явного ×.
4. **Топбар, док, тач-цели, статус (UX-05, UX-06, UX-10).** `MediaStudioTopBarUiTest`:
   по умолчанию нет шеврона, видны Импорт/Модели/Проекты/overflow (по матрице
   320/393/≥600dp; ширина из `BoxWithConstraints.maxWidth`, тест рендерит топбар в
   `Box(Modifier.requiredSize(...))`), overflow содержит Рисовать/Текст/Журнал (на
   узких) и открывает нужный оверлей; чип модели показывает `modelDisplayName`;
   bounds всех кнопок/чипов ≥ 44.dp. `MediaStudioTouchTargetTest`: ≥ 44.dp
   у топбара, дока, референса, журнала, проектов, плеера, диалогов, палитры.
   `MediaDockUiTest` (VM-фикстура + фиктивные `currentActiveGeneration`/
   `lastGenerationError`): при `isGenerationBusy` кнопка disabled с причиной
   (подпись/`stateDescription` с `modelDisplayName`); строка статуса с моделью/
   временем/«Журнал» видна и открывает журнал; recenter-кнопка с процентом
   появляется при `scale != 1`/смещении и сбрасывает вид.
5. **Слои (UX-07).** `MediaLayerActionsTest` (commonTest): `movedBy` ±1 и no-op на
   границе; UI/VM-тест: «Выше» двигает на 1, «Наверх» — в конец.
6. **Модели (UX-08).** `MediaModelSheetUiTest` (desktopTest): 200 моделей — в
   семантическом дереве только видимые (Lazy); поиск фильтрует по `id`,
   `modelDisplayName(id)`, `note`, `task`, очистка возвращает; секции аудио
   «Голос»/«Музыка»/«Эффекты», у image/video секций нет; выбор вызывает
   `onSelect`; выбранная — `selected`; смена модели с непустыми параметрами
   показывает снекбар «Параметры сброшены под модель» (UI: `hadParams =
   params.isNotEmpty()` до `select*` + `resetParams()`). `filterModels` и
   `modelDisplayName` покрыты unit-тестами (commonTest, `MediaModelLabelTest`).
7. **Проекты (UX-09).** `MediaStudioProjectsViewModelTest` (desktopTest, фикстура
   `MediaStudioVmFixture`, временный `user.home` как в `MediaStudioProjectWiringTest`):
   `duplicateProject`/`saveProjectNow` всегда новый id с именем-копией (у `saveProjectNow`
   новая запись становится активной; подпись кнопки «Сохранить копию»);
   `renameProject` (trim/пустое/80); `deleteProject` активного очищает канвас и ставит
   `ACTIVE_ID`; `newProject` сохраняет текущий и создаёт новую сессию; сортировка по
   дате; **автосохранение открытого именованного проекта** пишет в его файл (правки
   после `openProject(id)` видны при повторном открытии); `newProject` для именованного
   проекта перезаписывает его файл (новой копии не создаёт), для `ACTIVE_ID` —
   вызывает `saveProjectNow()`; `projectCovers` заполняется `localPath` первого
   медиа-элемента; импорт неизвестной `schemaVersion` → существующая ошибка
   `UnsupportedVersion` (заголовок «Формат не поддерживается»). `MediaProjectSheetUiTest`:
   миниатюра/плейсхолдер, «Открыт», диалоги переименования/удаления/нового проекта,
   кнопки ≥ 44.dp.
8. **Аудио (UX-11).** `MediaAudioLayerCanvasTest`: drag/pinch по области плеера и
   волны не вызывает `onMove`/`onScale`/`onRotate`; transform аудио отключён;
   выделение и тулбар (8 действий) работают.
9. **Адаптивность (UX-12).** `MediaStudioAdaptiveUiTest` на 320×480, 393×852,
   852×393, 800×1280 и `fontScale=1.5`: контент шитов/диалогов рендерится в
   `Box(Modifier.requiredSize(w, h))` как отдельные `*Content`-composable
   (`MediaProjectSheetContent`, `MediaHistorySheetContent`, `MediaModelSheetContent`,
   `MediaExportDialogContent`); проверка: скролл до последнего элемента доступен,
   ключевые кнопки в bounds, заголовки не обрезаны; `MediaHistorySheet`/
   `MediaProjectSheet` без фиксированных высот 520/280.dp (высота — доля родителя,
   `BoxWithConstraints.maxHeight` у контента/`fillMaxHeight(0.85f)` у листа).
10. **Доступность (UX-13).** `MediaAccessibilityUiTest`: `selected`/`stateDescription`/
    `ContentDescription`/`customActions` у слоя, режима, палитры, толщины,
    прозрачности (`progressBarRangeInfo` + `stateDescription = "Прозрачность N%"` +
    customActions ±10%); начальный фокус и возврат фокуса у шита/диалога на desktop
    (триггеры: §6.8 —
    кнопки топбара Импорт/Модели/Проекты/Журнал/overflow, «Журнал» дока, чипы дока,
    «Другая модель» карточки ошибки); `MediaStudioTouchTargetTest` зелёный. Focus trap
    на desktop — вне требований (OQ-9).
11. **Тексты и пустота (UX-14).** Пустое состояние канваса зависит от режима
    (изображение/видео/аудио); пустая панель слоёв показывает подсказку «Слоёв пока
    нет — сгенерируйте или импортируйте элемент»; тесты по режимам.
12. **Размещение (UX-15).** `MediaStudioPlacementTest` (commonTest, чистая
    `autoPlacePosition`: центр/каскад/кламп/fallback при `viewportPx == IntSize.Zero`,
    `index = elements.size` до добавления) + `MediaStudioPlacementViewModelTest`
    (desktopTest, фикстура): `addElement` (вкл. `placeOnCanvas`) и
    `importFromGallery` ставят элемент с новыми координатами; импорт проекта
    сохраняет координаты файла.
13. **Ошибки и лимиты (UX-17, UX-18).** `MediaErrorCardUiTest` (desktopTest): ошибка
    генерации → карточка на канвасе с заголовком/причиной/миниатюрой промпта
    (`promptPreview`) и кнопками «Повторить»/«Другая модель»/«Скрыть» на данных
    `MediaGenerationErrorUi`, «Скрыть» вызывает `dismissGenerationError`, промпт
    сохранён; файловая ошибка (импорт/экспорт/сохранение) → §8
    (`mediaStorageError()`/`mediaErrorInfo(cause)`); индикатор `isFileOpRunning` —
    только у suspend-экспорта на устройство (W12), синхронный store — без индикатора.
    `MediaPromptLimitUiTest`: смена модели при превышении → `AlertDialog` с «Обрезать
    до лимита» и «Оставить текст»; авто-обрезки нет; счётчик `{введено}/{лимит}`
    отображается.
14. **Документация (UX-16).** `docs/features/media-studio.md`: recenter (двойной тап
    + кнопка с процентом), стек оверлеев/Back, undo/redo, проекты («Сохранить копию»,
    «Дублировать», автосохранение в открытый проект, миниатюра,
    переименование, подтверждение удаления, активный), статус генерации, карточка
    ошибки, touch targets, §8/§17; Key Files дополнен (`MediaOverlayStack.kt`,
    `MediaFullScreenOverlay.kt`, `MediaIcons.kt`, `MediaUndo.kt`, `MediaCanvasGeometry.kt`,
    `MediaOverlayStackSaver.kt`); `Last verified` обновлён. Локализация (ресурсы RU/EN) —
    отдельная карточка (OQ-4), не входит.
15. **Тема (UX-16).** Базовая инвентаризация: 21 хардкод-литерал в 8 файлах (контентные
    палитры `DRAW_COLORS` 5 + `TextInkColors` 3, scrim/лайтбокс, фон экспорта,
    шахматка, `EraserIcon`). Цель — allowlist §6.9: те же категории − кноб
    `MediaLayersPanel.kt:525` (переводится на `colorScheme`) + scrim
    `MediaFullScreenOverlay.kt` (0.55/0.92); точный список «файл:линия» фиксируется в
    W13 после правок (ревью diff по списку); новые UI-элементы — только
    `colorScheme`/`potsAdaptiveCardColors`; светлая/тёмная тема пройдены по
    офлайн-чек-листу (студия, шиты, экспорт, лайтбокс).
16. **Десктоп и иконки (§0, §9).** `handCursor()` на всех интерактивных контролах
    изменяемых файлов (правило: `Modifier.clickable`/`IconButton`/`Button`/
    `DropdownMenuItem`/кастомные кликабельные — с `handCursor()`; исключения:
    текстовые поля `BasicTextField`/`OutlinedTextField`; проверка — ревью diff по
    списку файлов W10); hover на кастомных `Surface.clickable`; `Ctrl+Z`/`Ctrl+Shift+Z`/
    `Ctrl+Y` работают (`MediaUndoShortcutTest`, desktopTest, один тест); иконки
    изменяемых действий — `MediaIcons.kt` (`MediaUndoIcon`, `MediaRedoIcon`,
    `MediaProjectsIcon`, `MediaProjectSaveIcon`, `MediaErrorIcon`, `MediaWarningIcon`,
    `MediaRecenterIcon`; исключения — `PlayArrow`/`OpenInNew` плеера,
    `Icons.Filled.Edit`/`Delete` строки проекта, `Image`/`Movie`/`MusicNote`
    плейсхолдеров миниатюр, `KeyboardDoubleArrowUp`/`Down` overflow «Наверх/Вниз» —
    Materials из `material-icons-extended`
    `composeApp/build.gradle.kts:109`; списки зафиксированы в W0/W10/W13).
17. **Регрессии и сборка.** `./gradlew spotlessApply`, `./gradlew spotlessCheck`,
    `./gradlew :composeApp:compileKotlinDesktop`, `./gradlew :composeApp:desktopTest`
    (вкл. `MediaStudioProjectIsolationWiringTest`, `MediaCanvasToolbarGeometryTest`,
    `MediaCanvasToolbarUiTest`), `./gradlew :androidApp:assembleFossDebug` — зелёные.
    Производительность подтверждается кодом (Lazy, снимки per-transaction); инструментальный
    замер FPS не входит (OQ-7).

## 10. Альтернативы и причины отказа

- **Навигационный маршрут (`NavHost`) для студии вместо оверлей-стека.** Требует
  нового графа навигации внутри существующего чата, меняет жизненный цикл ViewModel
  и ломает текущую точку входа (`isMediaOpen` в `ChatScreen`); для 17 поверхностей с
  общим состоянием VM выгоднее локальный стек с устойчивым к пересозданию saver.
  Отклонено; стек — минимальное изменение.
- **Command-pattern undo вместо снимков списка.** Слои — immutable data class;
  список из 10–30 ссылок занимает килобайты, снимок делается раз за транзакцию;
  реализация команд потребовала бы обратных операций для каждого типа слоя и
  дублирование логики applyAction. Отклонено; снимки с транзакциями проще и
  тестируемы (30 снимков — верхняя оценка памяти ниже одного растеризованного
  превью 232dp).
- **Отдельный экран студии с собственным back stack.** Большая перестройка
  навигации приложения, вне объёма 3.27.1 и вне границ `ui/media`. Отклонено.
- **Боковая панель слоёв на планшете/десктопе сразу.** Требует нового layout с
  пересчётом попаданий канваса и тулбара; в 3.27.1 ограничиваемся ограничением
  ширины контента, боковая панель — OQ-6/отдельная задача.
- **Порог тач-целей 48.dp для всего.** Плавающий тулбар уже 48.dp и остаётся
  эталоном; топбар/чипы/док визуально 32–36.dp, расширение хит-бокса до 44.dp
  сохраняет компактность спеки §0. Единый минимум 44.dp, 48.dp — у тулбара слоя.
- **`Column.verticalScroll` → `LazyColumn` только для моделей.** История/проекты
  уже `LazyColumn`; фиксированные высоты заменяем на долю экрана. Остальные шиты
  (параметры/голоса) короткие и остаются на скролле.
- **Полная замена Material-иконок на 32 SVG из §9 в 3.27.1.** Затрагивает все
  существующие экраны и не требуется для UX-исправлений; используем §9-файлы для
  новых/изменяемых действий, полная миграция — OQ-8.
- **Пользовательские «ручные сохранения» проектов (обновлять открытый проект).**
  Спека §12 прямо задаёт автосохранение без модалок и действие «Дублировать»;
  текущая кнопка «Сохранить текущий» противоречит §12. Принято следовать §12, а не
  менять спеку.

## 11. Риски и митигации

| Риск | Митигация |
|---|---|
| Смена модели стека ломает текущие UI-тесты (`showModelSheet` и т.п.) | W1 обновляет тесты; поведение поверхностей не меняется визуально; старые тесты `MediaStudio*` прогоняются после каждого пакета |
| Двойное закрытие на Android (Dialog/ModalBottomSheet + корневой BackHandler) | `pop(expected)` идемпотентен; разные окна; ручной чек-лист Back на устройстве в критерии 1 |
| Undo-стек маскирует удаление/проект после других действий | Токен удаления; очистка истории при смене/удалении/импорте проекта; тесты |
| Потеря памяти от undo-снимков на слоях с большими списками точек | Снимки — ссылки на immutable-слои; глубина 30; одна запись на транзакцию; замер не требуется (OQ-7) |
| Desktop focus trap не реализован | Явное ограничение (OQ-9): требование ограничено начальным/возвратом фокуса, Android-трап нативный |
| Светлая тема не проверена на устройстве | Allowlist + офлайн-чек-лист W13; в отчёте исполнителя честно отметить непроверенное |
| Переименование подписи «Сохранить текущий» → «Сохранить копию» (копия текущего состояния, становится активной) запутает существующих пользователей | Подсказка/описание в шите (KDoc/подпись), §12-консистентность; автосохранение остаётся явным текстом шита; «Дублировать» в строке — отдельное действие |
| Desktop-шорткаты конфликтуют с текст-полями | Шорткаты только вне фокуса текстовых полей; `Ctrl+Enter` — локально в поле; тест |
| SVG-путь новых иконок | W0 переносит path-данные `undo.svg`, `folder-open.svg`, `project-save.svg`, `error.svg`, `warning.svg` из `/home/al/wiki/design/pots-media-icons/` в `MediaIcons.kt` как `ImageVector` (как `EraserIcon` в `MediaDrawMode.kt`); path-данные коммитятся в репозиторий, рантайм-зависимости от вики нет; при расхождении SVG — ревью diff |
| Смена авто-размещения элементов ломает тесты координат/импорт | Импорт проекта сохраняет координаты; тесты `MediaStudioPlacementTest`; fallback на старое поведение без измеренного канваса |

## 12. Открытые вопросы (решение пользователя/Archi)

- **OQ-1 (UX-04):** тап по тексту — «первый выделяет, второй открывает редактор» или
  «первый открывает»? Предложение: первый выделяет, второй/кнопка открывает.
- **OQ-2 (UX-09):** удаление проекта — подтверждение с именем (spec §12) без undo.
  Подтвердить.
- **OQ-3 (UX-10):** отмена активной генерации провайдера — вне объёма (нет контракта
  отмены); достаточно «Повторить»/«Другая модель»/«Скрыть» и статус-строки?
  Подтвердить.
- **OQ-4 (UX-16):** полная локализация строк (composeResources RU/EN) — отдельная
  карточка, не входит в 3.27.1. Подтвердить.
- **OQ-5 (UX-11):** аудио-слой — transform отключён полностью (дефолт плана);
  перемещение карточки не входит в 3.27.1. Подтвердить.
- **OQ-6 (UX-12):** адаптивная раскладка ≥ 840dp — ограничение ширины контента в
  3.27.1, боковая панель слоёв — отдельная задача.
- **OQ-7 (производительность):** оптимизация перерисовки канваса (`derivedStateOf`/
  `graphicsLayer`-кэш слоёв) и инструментальный замер FPS — вне 3.27.1, отдельная
  задача после профилирования на устройстве.
- **OQ-8 (§9):** полная миграция 32 SVG-иконок набора — отдельная задача; в 3.27.1
  только иконки новых/изменяемых действий.
- **OQ-9 (a11y):** полный focus trap на desktop — вне 3.27.1 (Android — нативно);
  в 3.27.1 начальный/возврат фокуса.
- **OQ-10 (spec §12, zip «со связанными медиа»):** в 3.27.1 не реализуется — в
  commonMain нет multiplatform-zip (`java.util.zip` только в jvm/android),
  добавление зависимости/`expect-actual`-кодека меняет build-контракт и требует
  отдельного решения владельца; «Экспорт .potsproj» (JSON v3) остаётся. Отдельная
  карточка после 3.27.1.

## Detailed Implementation Plan

Все изменения — в `composeApp/src/commonMain/kotlin/com/pusios/pots/ui/media/`;
из `composeApp/src/commonMain/kotlin/com/pusios/pots/media/` меняются только
`MediaModels.kt` (добавляется `modelDisplayName`, `MediaModel` не меняется) и
читаются `MediaErrors.kt` (`mediaErrorInfo`, `mediaStorageError`), `MediaProject.kt`
(`MediaProjectStore`, `MediaProjectFile`, `MediaProjectMeta`, `ACTIVE_ID`); тесты — в
`composeApp/src/commonTest/kotlin/com/pusios/pots/ui/media/` и
`composeApp/src/desktopTest/kotlin/com/pusios/pots/ui/media/`. Каждый пакет
заканчивается зелёными тестами; `.potsproj` (v3) и сетевые контракты не меняются.

### Target Scope и порядок работ

| W | Файлы (создать / изменить) | Тесты (создать / обновить) | Зависит от |
|---|---|---|---|
| W0 | создать `MediaIcons.kt` | `MediaIconsTest` | — |
| W1 | создать `MediaOverlayStack.kt`, `MediaOverlayStackSaver.kt`, `MediaFullScreenOverlay.kt`; изменить `MediaStudioScreenFull.kt`, `MediaProjectSheet.kt`, `MediaExportDialog.kt`, `MediaCanvasPromptDialog.kt`, `MediaPromptSheet.kt`, `MediaAudioEditorSheet.kt`, `MediaImageEditorSheet.kt`, `MediaVideoEditorSheet.kt`, `MediaSequenceSheet.kt`, `MediaAudioClipSheet.kt`, `MediaParamSheet.kt`, `MediaAspectRatioSheet.kt`, `MediaVoiceSheet.kt`, `MediaVoiceCloneSheet.kt`, `ui/chat/ChatScreen.kt` | `MediaOverlayStackTest`, `MediaOverlayStackSaverTest`, `MediaProjectSheetUiTest`, `MediaStudioOverlayWiringTest`, `MediaStudioOverlayBackTest`; обновить `MediaStudioProjectWiringTest` | — |
| W2 | создать `MediaUndo.kt`; изменить `MediaStudioViewModel.kt`, `MediaCanvas.kt`, `MediaDock.kt`, `MediaStudioScreenFull.kt`, `MediaDrawMode.kt` | `MediaUndoHistoryTest` (common), `MediaStudioUndoViewModelTest`, `MediaStudioUndoUiTest` | W0, W1 |
| W3 | изменить `MediaCanvas.kt`, `MediaStudioScreenFull.kt`, `MediaStudioViewModel.kt`, `MediaTextPanel.kt` | `MediaTextSelectionUiTest`, `MediaTextEditViewModelTest` | W1, W2 |
| W4 | изменить `MediaStudioTopBar.kt`, `MediaDock.kt`, `MediaCanvas.kt`, `MediaStudioScreenFull.kt`, `MediaStudioViewModel.kt` | `MediaStudioTopBarUiTest`, `MediaDockUiTest`, `MediaGenerationStateViewModelTest`; обновить `MediaStudioLayoutTest` | W0, W1, W2 |
| W5 | изменить `MediaStudioModels.kt`, `MediaStudioViewModel.kt`, `MediaCanvas.kt` | `MediaLayerActionsTest`; обновить `MediaCanvasToolbarUiTest`, `MediaCanvasToolbarGeometryTest` | W2 |
| W6 | создать/изменить `MediaModelSheet.kt`, `MediaModels.kt`; изменить `MediaParamSheet.kt`, `MediaAspectRatioSheet.kt`, `MediaStudioScreenFull.kt` | `MediaModelLabelTest`, `MediaModelSheetUiTest`, `MediaPromptLimitUiTest` | W0, W1, W4 |
| W7 | изменить `MediaStudioViewModel.kt`, `MediaProjectSheet.kt`, `MediaStudioScreenFull.kt` | `MediaStudioProjectsViewModelTest`, `MediaProjectSheetUiTest`; обновить `MediaStudioProjectWiringTest` | W0, W1, W2 |
| W8 | изменить `MediaCanvas.kt`, `MediaStudioScreenFull.kt` | `MediaAudioLayerCanvasTest` | W1 |
| W9 | изменить `MediaHistorySheet.kt`, `MediaProjectSheet.kt`, `MediaModelSheet.kt`, `MediaExportDialog.kt`, `MediaParamSheet.kt`, `MediaVoiceSheet.kt`, `MediaVoiceCloneSheet.kt`, `MediaAspectRatioSheet.kt`, `MediaStudioScreenFull.kt` | `MediaStudioAdaptiveUiTest` | W1, W6, W7 |
| W10 | изменить `MediaCanvas.kt`, `MediaLayersPanel.kt`, `MediaDrawMode.kt`, `MediaTextPanel.kt`, `MediaDock.kt`, `MediaStudioTopBar.kt`, `MediaAudioPlayer.kt`, `MediaVideoPlayer.kt`, `MediaModelSheet.kt`, `MediaHistorySheet.kt`, `MediaProjectSheet.kt`, `MediaExportDialog.kt`, `MediaCanvasPromptDialog.kt`, `MediaPromptSheet.kt`, `MediaParamSheet.kt`, `MediaAspectRatioSheet.kt`, `MediaVoiceSheet.kt`, `MediaVoiceCloneSheet.kt`, `MediaStudioScreenFull.kt` | `MediaAccessibilityUiTest`, `MediaStudioTouchTargetTest`, `MediaUndoShortcutTest` | W4, W6, W7, W9 |
| W11 | создать `MediaCanvasGeometry.kt`; изменить `MediaCanvas.kt`, `MediaLayersPanel.kt`, `MediaStudioModels.kt`, `MediaStudioViewModel.kt`, `MediaStudioScreenFull.kt` | `MediaStudioPlacementTest` (common), `MediaStudioPlacementViewModelTest`, `MediaStudioEmptyStateUiTest` | W2 |
| W12 | изменить `MediaCanvas.kt`, `MediaStudioViewModel.kt`, `MediaStudioScreenFull.kt`, `MediaProjectSheet.kt` | `MediaErrorCardUiTest`, `MediaProjectFileOpsUiTest` | W0, W1, W7 |
| W13 | изменить `MediaLayersPanel.kt`, `MediaIcons.kt` (W0), `docs/features/media-studio.md` | grep-проверка allowlist + офлайн-чек-лист темы | W0, W4, W6, W9, W10 |

**Этапы (порядок исполнения; критерии 1–17 — единый финальный гейт, требования не
снижаются):**
- **A — фундамент:** W0 → W1 → W2. Выход: `MediaIconsTest`, `MediaOverlayStackTest`,
  `MediaOverlayStackSaverTest`, `MediaUndoHistoryTest`, `MediaStudioUndoViewModelTest`,
  `MediaProjectSheetUiTest` зелёные, сборка зелёная.
- **B — поведение:** W3 → W5 → W7 → W8 → W11. Выход: критерии 2, 3, 5, 7, 8, 11, 12.
- **C — UX-оболочка:** W4 → W6 → W9 → W12. Выход: критерии 4, 6, 9, 13.
- **D — a11y/desktop/тема/доки:** W10 → W13. Выход: критерии 1 (ручной), 10, 14,
  15, 16, 17.

**Тестовый харнесс VM (для W2/W7/W11):**
- Чистые части (`MediaUndoHistory`, `movedBy`, `autoPlacePosition`, `filterModels`,
  `modelDisplayName`, `MediaOverlayStack`) — `commonTest`, без ViewModel.
- VM-тесты — `desktopTest`, фикстура `MediaStudioVmFixture` (вынести общий хелпер из
  `MediaStudioProjectWiringTest.kt:60-90`): `Dispatchers.setMain(testDispatcher)`,
  временный `user.home` (`createTempDirectory`), `MediaGenerationRepository(
  OfflineMediaProvider(), scope)` где `scope = CoroutineScope(SupervisorJob() +
  testDispatcher)`, `MediaHistoryStore(repository, scope, persistDispatcher =
  testDispatcher) { "" }`, `MediaStudioViewModel(appSettings = AppSettings(MapSettings()),
  apiKeyProvider = { "" }, instanceIdProvider = { "fixture" }, repository = repository,
  history = history, enhancer = { it }, fileSaver = { bytes, name, ext -> /* временный
  файл */ })`;
  `OfflineMediaProvider` — `private class` в `MediaStudioProjectWiringTest.kt:214`
  (вынести в `MediaStudioVmFixture.kt`). `runTest(testDispatcher)` + `runCurrent()`.
  `MediaProjectStore` пишет в `user.home`-хранилище — изоляция через временный
  `user.home` (как в существующем тесте).
- UI-тесты — `desktopTest`, `compose.desktop.uiTestJUnit4` (`runComposeUiTest`,
  `setContent`, `onNodeWithTag`/`performClick`/`performKeyInput`), размер окна
  задаётся `Box(Modifier.requiredSize(w, h))` вокруг тестируемого composable.

### W0. Иконки набора §9 (подготовка, для W2/W4/W6/W7/W12/W13)

- **`MediaIcons.kt`** (commonMain): `ImageVector`-объекты, собранные через
  `ImageVector.Builder` из path-данных SVG набора §9 (тот же паттерн, что
  `EraserIcon` в `MediaDrawMode.kt:385-422`: `defaultWidth/Height = 24.dp`,
  `viewport 24x24`, `fill = SolidColor(Color.Black)` — `Icon` тинтует цветом
  `LocalContentColor`):
  `internal val MediaUndoIcon: ImageVector by lazy { … }` (из `undo.svg`),
  `MediaProjectsIcon` (`folder-open.svg`), `MediaProjectSaveIcon` (`project-save.svg`),
  `MediaErrorIcon` (`error.svg`), `MediaWarningIcon` (`warning.svg`).
  Исходные SVG лежат в `/home/al/wiki/design/pots-media-icons/` (локальная вики
  хоста); Kodi переносит их path-данные в Kotlin-код — в репозиторий коммитится
  готовый `MediaIcons.kt`, рантайм-зависимости от вики нет.
  Исключения (не файлы §9): `internal val MediaRedoIcon: ImageVector get() =
  Icons.AutoMirrored.Filled.Redo` и `internal val MediaRecenterIcon: ImageVector get()
  = Icons.Filled.CenterFocusStrong` из `material-icons-extended` (зависимость уже
  есть: `composeApp/build.gradle.kts:109`; оба класса присутствуют в
  `material-icons-extended-desktop-1.7.3.jar`). Все семь имён
  (`MediaUndoIcon`, `MediaRedoIcon`, `MediaProjectsIcon`, `MediaProjectSaveIcon`,
  `MediaErrorIcon`, `MediaWarningIcon`, `MediaRecenterIcon`) объявлены в
  `MediaIcons.kt`.
- Никаких замен существующих базовых иконок (полная миграция — OQ-8).
- **Тесты:** `MediaIconsTest` (commonTest): каждый `Media*Icon` — `ImageVector` с
  `defaultWidth == 24.dp`, `viewportWidth == 24f`, непустым `root` (≥1 path);
  `MediaRedoIcon`/`MediaRecenterIcon` — ссылки на Material-иконки не null.
- **Приёмка:** критерий 16 (часть про иконки); `compileKotlinDesktop` зелёный.

### W1. Оверлей-стек, модальность, Back/Escape (UX-01, UX-02)

- **`MediaOverlayStack.kt`** (commonMain, без Compose): `MediaOverlay`,
  `OverlayFrame(overlay, arg)`, `MediaOverlayStack(frames)` с `top`, `push`, `pop`,
  `contains` и правилами §6.1.
- **`MediaOverlayStackSaver.kt`** (commonMain, Compose runtime): `internal val
  MediaOverlayStackSaver: Saver<MediaOverlayStack, List<String>> = listSaver(save =
  { stack -> stack.frames.map { "${it.overlay.name}|${it.arg.orEmpty()}" } }, restore
  = { list -> MediaOverlayStack(list.mapNotNull { s -> val n = s.substringBefore('|');
  val name = n.toEnumOrNull(); val arg = s.substringAfter('|', "").ifEmpty { null };
  name?.let { OverlayFrame(it, arg) } }.take(2)) })`; `MediaStudioScreenFull`
  использует `rememberSaveable(saver = MediaOverlayStackSaver)`.
- **`MediaStudioScreenFull.kt`**:
  - `Box(modifier = modifier.fillMaxSize())` в корне (входящий вес применяется к
    `Box`), внутри `Scaffold(Modifier.fillMaxSize(), ...)`; `MediaOverlayStack`
    хранится `rememberSaveable(saver = MediaOverlayStackSaver)`; удалить локальные
    `showModelSheet`, `showHistory`, `showProjects`, `exportUi.dialogOpen`,
    `lightboxUrl`/`lightboxIsVideo`/`lightboxIsAudio`, `editAudioElement`,
    `editImageElement`, `editVideoElement`, `sequenceOpen`, `clipTrackElement`,
    `editingTextId`; вычислять `top = stack.top`.
  - `openOverlay(overlay, arg)` = `stack = stack.push(...)` (если открыт `TextEditor`,
    предварительно `finishTextEdit(keep = true)`; если открыт модальный и новый
    кадр — по правилам §6.1); `closeOverlay(expected)` = `stack = stack.pop(expected)`.
  - `PlatformBackHandler(enabled = stack.frames.isNotEmpty()) { closeTop() }` и
    `PlatformBackHandler(enabled = stack.frames.isEmpty()) { onExitStudio() }`;
    `closeTop()` = для `TextEditor` `finishTextEdit(true)` + `stack.pop(TextEditor)`,
    для `Lightbox` — `stack.pop(Lightbox)`, для остальных `stack.pop()`; на пустом —
    `onExitStudio()`. Параметр `onExitStudio: () -> Unit = {}` (дефолт сохраняет
    существующие вызовы/тесты/превью); `ui/chat/ChatScreen.kt:1425-1427` передаёт
    `{ isMediaOpen = false }`.
  - Desktop: на корневом `Box` `Modifier.onPreviewKeyEvent` — `Escape` (KeyDown):
    `closeTop(); return true` (и при `Escape` в `TextEditor` — коммит); `MediaPromptSheet`
    убрать Escape-обработку (оставить `Ctrl+Enter`).
  - Рендер оверлеев по `stack`: шиты/диалоги/редакторы/лайтбокс получают
    `onDismissRequest = { closeOverlay(expected) }`; `MediaLightbox`/редакторы —
    через `MediaFullScreenOverlay`.
  - Таблица замены флагов: `showModelSheet` → `stack.push(Models)`; `showHistory` →
    `History`; `showProjects` → `Projects`; `exportUi.dialogOpen` → `Export`;
    `lightboxUrl` → `Lightbox(arg = elementId)`; `editAudioElement`/`editImageElement`/
    `editVideoElement` → `AudioEditor(id)`/`ImageEditor(id)`/`VideoEditor(id)`;
    `sequenceOpen` → `Sequence`; `clipTrackElement` → `AudioClip(id)`; `editingTextId`
    → `TextEditor(layerId)`; `MediaParamSheet`/`MediaAspectRatioSheet`/`MediaVoiceSheet`/
    `MediaVoiceCloneSheet`/`MediaPromptSheet` — существующие локальные флаги
    заменяются на `stack.contains(X)`; `canvasPromptOpen` → `CanvasPrompt`.
- **`MediaProjectSheet.kt`**: обернуть в `ModalBottomSheet(onDismissRequest = onDismiss,
  sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = false),
  properties = ModalBottomSheetProperties(shouldDismissOnBackPress = true,
  shouldDismissOnClickOutside = true))` (используется 2-аргументный конструктор
  `(boolean, boolean)` — в M3 1.10.0-alpha05 он **не** помечен `@Deprecated`;
  `@Deprecated` только 1-аргументный `(boolean)`, заменённый «additional
  shouldDismissOnScrimClick param constructor»; предупреждений компиляции нет);
  внутри
  `Column` с заголовком `Text("Проекты", Modifier.semantics { heading() })`,
  `Modifier.fillMaxHeight(0.85f)` (внутренний `LazyColumn` с `weight(1f, fill = false)`
  — без 280.dp); на контейнере шита — семантика
  `paneTitle = "Проекты"` (`Modifier.semantics { paneTitle = "Проекты" }`).
- **`MediaFullScreenOverlay.kt`** (новый файл): `@Composable fun MediaFullScreenOverlay(
  onDismiss: () -> Unit, dismissOnTap: Boolean = false, scrimAlpha: Float = 0.55f,
  content: @Composable () -> Unit)`:
  `Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = scrimAlpha))
  .then(if (dismissOnTap) Modifier.clickable(...) else Modifier))`,
  `PlatformBackHandler(enabled = true) { onDismiss() }`, `Surface(Modifier.fillMaxSize()) { content() }`.
  Применить в `MediaAudioEditorSheet`, `MediaImageEditorSheet`, `MediaVideoEditorSheet`,
  `MediaSequenceSheet`, `MediaAudioClipSheet`, `MediaLightbox` (лайтбокс —
  `dismissOnTap = true`, `scrimAlpha = 0.92f`). Кнопки закрытия — 44.dp (хелпер размера
  в W10).
- **`MediaPromptSheet.kt`**: убрать `onPreviewKeyEvent`/Escape-обработку (в коде
  `:82-90` обрабатывается только `Ctrl+Enter`; Escape-ветки нет — проверить и не
  добавлять), оставить `Ctrl+Enter`; существующий локальный флаг видимости шита
  заменяется на `stack.contains(Prompt)`; `onDismissRequest = { closeOverlay(Prompt) }`;
  `onTextFieldFocusChanged` (объявление колбэка для флага W10) прокинуть в поле
  промпта; `MediaParamSheet`/`MediaAspectRatioSheet`/`MediaVoiceSheet`/
  `MediaVoiceCloneSheet` — тем же способом (`stack.contains(X)`), их локальные флаги
  удаляются. `limitDialog`/`projectDialog` (`AlertDialog`-подтверждения) — не оверлеи,
  в стек не входят (§7 инв. 1).
- **`MediaExportDialog.kt`**: `Dialog(onDismissRequest = onDismiss,
  properties = DialogProperties(usePlatformDefaultWidth = false,
  dismissOnBackPress = true, dismissOnClickOutside = false))`,
  `Surface(Modifier.fillMaxWidth().widthIn(max = 420.dp).fillMaxHeight(0.95f))`,
  кнопка закрытия 44.dp; «Спросить модель» → `openOverlay(CanvasPrompt)` (стек).
- **`MediaCanvasPromptDialog.kt`**: `Dialog(onDismissRequest = onDismiss,
  properties = DialogProperties(dismissOnBackPress = true,
  dismissOnClickOutside = false, usePlatformDefaultWidth = false))`,
  `Surface(widthIn(max = 420.dp))`, закрытие 44.dp.

**Тесты:** `MediaOverlayStackTest` (commonTest): все правила §6.1, включая
`push(Models)` при `[Export, CanvasPrompt]` → `[Models]`, `push(CanvasPrompt)` при
`[Export, CanvasPrompt]` → no-op, `push(TextEditor)` при `[Projects]` → no-op,
`push(x)` при `[TextEditor]` → `[x]`, `pop(expected)` идемпотентен, глубина ≤2.
`MediaOverlayStackSaverTest` (desktopTest): save/restore round-trip, arg,
неизвестное имя, глубина >2, пустой arg. `MediaProjectSheetUiTest` (desktopTest):
студия (bounds канваса/топбара) не меняется при открытии шита; шит имеет
`paneTitle`/виден поверх; закрытие кнопкой вызывает `onDismiss`.
`MediaStudioOverlayWiringTest`: открытие «Проекты» из топбара даёт шит в
отдельном окне/слое; локальные флаги отсутствуют (ревью по списку символов).
`MediaStudioOverlayBackTest` (desktop): Escape закрывает верхний оверлей
(`performKeyInput`); TextEditor Escape коммитит (VM-состояние). Ручной
Android-чек-лист — в отчёте Kodi.

**Приёмка:** критерий 1.

### W2. Undo/redo, транзакции, удаление с токеном (UX-03)

- **`MediaStudioViewModel.kt`:**
  - **`MediaUndo.kt`** (новый, commonMain, без Compose):
    `internal data class UndoEntry(val elements: List<CanvasLayer>, val selectedId:
    String?, val token: String? = null)`; `internal class MediaUndoHistory(private val
    limit: Int = 30)`: `val canUndo/canRedo`, `fun push(entry)`, `fun undo(): UndoEntry?`,
    `fun redo(): UndoEntry?`, `fun peekUndo(): UndoEntry?`, `fun clear()`; `clear()`
    вызывается при любом `push` (redo обнуляется), при переполнении самый старый снимок
    удаляется. Чистая, тестируется без VM.
  - **`MediaStudioViewModel.kt`:** `private val undoHistory = MediaUndoHistory(30)`;
    `val canUndo: StateFlow<Boolean>`, `val canRedo: StateFlow<Boolean>` (обновляются
    после каждой операции); `txnDepth`; `private fun pushUndo(token: String? = null)` —
    кладёт снимок до мутации, если `txnDepth == 0`; при `txnDepth > 0` no-op.
    - Транзакции (владелец — VM, Compose-колбэков много): `fun beginTransform(id:
      String)` — `txnDepth` 0→1 + `pushUndo()`; `fun endTransform()` — `txnDepth` 1→0;
      `fun beginTextEdit(id: String)` — снимок для × и undo; `fun finishTextEdit(keep:
      Boolean): Boolean` — при `keep` коммит (пустой текст → слой удаляется без
      отдельной записи undo), при `!keep` — восстановить снимок текстовых полей
      (`text`, `fontId`, `sizeUnits`, `color`, `align`, `widthUnits`, `x`, `y`) и
      удалить созданный в этой сессии слой; закрывает транзакцию. UI получает
      состояние «в сессии» через `textEditIsNew: Boolean` (из VM, не в Compose).
    - Стирание: `fun beginErase()` / `fun endErase()` — транзакция без записи внутри;
      `eraseStrokesAt` при `txnDepth == 0` пушит снимок сам (защита от вызова вне
      транзакции). `DrawSurface`/`MediaDrawMode` получают колбэки
      `onEraseStart: () -> Unit`, `onEraseEnd: () -> Unit` (добавить в сигнатуру и
      пробросить из `MediaStudioScreenFull`; вызов на старте/конце жеста стирания).
    - Штрих: `addStroke` пушит снимок в начале, если `txnDepth == 0` (один снимок на
      штрих). Стрелка — один снимок в начале жеста (`beginArrow`/`endArrow` или
      `pushUndo` в существующей точке старта; при drag-обновлении снимок не пишется).
    - Дискретные мутаторы: `applyAction`, `addElement`, `importFromGallery`,
      `placeOnCanvas` (через `addElement`), `addEditedAudioElement`, `addTextLayer`
      — `pushUndo()` до изменения. `move`/`scale`/`rotate`: вне транзакции пушат снимок
      сами, внутри — нет.
    - `applyAction(Delete)`: `pushUndo(token = "delete:$id:$nonce")`; удалить;
      `_selectedId.value = null`; `lastDeleted: StateFlow<DeletedInfo?>` с
      `DeletedInfo(layerId: String, title: String, token: String)`; снекбар-токен
      отдаётся UI (`val lastDeletedTitle: String?`/токен из того же StateFlow).
    - `fun undo(): Boolean`, `fun redo(): Boolean`: восстанавливают `elements` и
      `selectedId` (если слой существует), перекладывают снимки, сбрасывают
      `lastDeleted`; `fun undoLastDeletion(token: String)` — если `lastDeleted?.token ==
      token` и `peekUndo()?.token == token` — `undo()`.
    - `clearUndoHistory()` в `applyProject`, `importProject`, `newProject`, удалении
      активного проекта.
    - `saveProjectNow`/`duplicateProject`/`renameProject`/`deleteProject` — см. W7.
- **`MediaCanvas.kt`**: обернуть transform-жест: `pointerInput(layer.id) {
  awaitEachGesture { awaitFirstDown(requireUnconsumed = false); onTransformStart(id);
  ... transform loop ...; awaitAllPointersUp(); onTransformEnd() } }` (или эквивалент
  с `detectTransformGestures` + `awaitEachGesture`); новые колбэки
  `onTransformStart = viewModel::beginTransform`, `onTransformEnd = viewModel::endTransform`
  пробросить из `MediaStudioScreenFull` через `CanvasLayerOverlay`/`LayerToolbar`.
- **`MediaCanvas.kt`/`MediaStudioScreenFull.kt`**: снекбар «Элемент удалён» с
  действием «Отменить» (через `snackbarHostState.showSnackbar`, токен из VM) —
  показывается на `Delete`-действии; кнопка «Отменить» вызывает
  `undoLastDeletion(token)`.
- **`MediaDock.kt`**: две иконки 44.dp на правом краю ряда над промптом —
  `MediaUndoIcon` (Отменить) и `MediaRedoIcon` (Повторить), `enabled = canUndo/canRedo`,
  `onClick = viewModel::undo/redo`; `handCursor()`.
- **`MediaCanvas.kt`** (удалить пункт W2 про удаление проекта — `ProjectDialog` и
  `AlertDialog` принадлежат W7).

**Тесты:** `MediaUndoHistoryTest` (commonTest): лимит 30, redo очищается при push,
`undo`/`redo`/`peekUndo`/`clear`, token сохраняется. `MediaStudioUndoViewModelTest`
(desktopTest, `MediaStudioVmFixture`): drag-транзакция = 1 запись (несколько `move`
между `beginTransform`/`endTransform`); отдельный drag = новая запись; scale/
rotate в той же транзакции — та же; `move` вне транзакции = 1 запись; `addElement`/
`placeOnCanvas` = 1 запись; сетевой `isStarting` не создаёт; `addStroke` = 1;
`beginErase`/`endErase` + несколько `eraseStrokesAt` = 1; `undo/redo` возвращают
список и `selectedId`; лимит 30; no-op `move` без изменения может писать снимок
(допустимо, не проверяется); `undoLastDeletion` no-op после другого действия;
`applyProject`/`newProject` очищают историю. `MediaProjectSheetUiTest`: удаление
проекта — `AlertDialog` с именем (W7). UI-тест снекбара — `MediaStudioUndoUiTest`
(desktopTest).

**Приёмка:** критерий 2.

### W3. Текст и выделение (UX-04)

- **`MediaCanvas.kt`**: `TextLayer` — одиночный тап: если `selected` → `onEditText(id)`,
  иначе `onSelect(id)`; двойной тап по тексту → `onEditText`; убрать безусловный
  `onEditText` при первом тапе (`:812-814`). Семантика: `selected` в `semantics`.
- **`MediaStudioScreenFull.kt`**:
  - `openTextEditor(layer)`: `viewModel.select(layer.id)`; `viewModel.beginTextEdit(layer.id)`;
    `stack.push(TextEditor, layer.id)`.
  - Единая функция закрытия — `viewModel.finishTextEdit(keep)` (W2), UI-обёртка
    `closeTextEditor(keep: Boolean)`: `viewModel.finishTextEdit(keep)`; затем
    `stack.pop(TextEditor)`. Для `keep = true`: пустой текст → слой удаляется внутри
    VM; `keep = false`: откат к снимку/удаление созданного в сессии.
  - `onTapBackground` (`:547-552`) → `closeTextEditor(true)` + `viewModel.select(null)`
    (коммит, затем снятие выделения); `onSelect(other)` (`:558-568`) → если
    `TextEditor` активен — `closeTextEditor(true)`, затем `select(other)`.
  - `bottomBar` рендерит `MediaTextPanel` при `top == TextEditor` и
    `elements.find { it.id == top.arg } as? TextLayer`.
- **`MediaTextPanel.kt`**: ✓/× уже вызывают `onDone`/`onCancel`; проверить, что
  размеры 44.dp (W4/W10); `FocusRequester` автофокуса остаётся.

**Тесты:** `MediaTextSelectionUiTest` (desktopTest): тап по тексту → выделен, редактор
не открыт; повторный тап → редактор; ввод → тап по фону → текст сохранён и слой
остался; ввод → × → откат к снимку; пустой → ✓/фон/другой слой → слой удалён; выбор
другого слоя при открытом редакторе коммитит текст; Back/Escape — коммит. Плюс VM-тест
`MediaTextEditViewModelTest` (desktopTest, `MediaStudioVmFixture`): `beginTextEdit` →
`editText` → `finishTextEdit(true)` сохраняет, `finishTextEdit(false)` откатывает все
поля (`text/fontId/sizeUnits/color/align/widthUnits/x/y`) и удаляет созданный слой;
один цикл редактирования = 1 запись undo. `MediaTextLayerTest` зелёный.

**Приёмка:** критерий 3.

### W4. Топбар, док, тач-цели, статус генерации, recenter (UX-05, UX-06, UX-10)

- **`MediaStudioTopBar.kt`**: удалить `expanded`/шеврон и связанные импорты; кнопки
  по матрице §6.2, ширина — `BoxWithConstraints` внутри `MediaStudioTopBar`
  (`maxWidth` в dp; не `LocalConfiguration`);
  `TopBarIconButton`: `Modifier.size(44.dp)` + внутренний визуальный `Box(36.dp)` с
  иконкой 20.dp (капсула 48.dp), `handCursor()`, hover; overflow `…` (`IconButton`
  44.dp) → `DropdownMenu` с `DropdownMenuItem` 48.dp: Рисовать, Текст, Собрать видео
  (если не на десктопе/не помещается), Журнал (на ширине < 420dp) с бейджем-точкой у
  `…`; иконки `MediaProjectsIcon`/`MediaProjectSaveIcon` (W0); бейдж активных — на
  «Журнал»/`…`. `TopBarChip`: `heightIn(min = 44.dp)` (внутренний визуал прежний),
  `handCursor`, `selected`/семантика, `contentDescription` с текущим значением; чип
  модели — `modelDisplayName(currentModel?.id)` (§6.2).
- **`MediaDock.kt`**: `DockIconButton`/сегменты/`Enhance`/удаление референса — хит-бокс
  44.dp (визуал 32–36/18.dp); `create` 52.dp; при `isBusy` — `stateDescription` и
  подпись «Идёт генерация: <модель>» из `activeGeneration?.let {
  modelDisplayName(it.modelId) }`, переданного параметром
  `activeGeneration: ActiveGeneration?` (тип и StateFlow — §6.4, владелец VM); добавить
  `MediaGenerationStatusRow(generation: ActiveGeneration, elapsedLabel: String,
  onOpenHistory: () -> Unit)` над доком (в `MediaStudioScreenFull` над `bottomBar`/в
  `Column` над промптом) — спиннер, `modelDisplayName(generation.modelId)`, `mm:ss`
  (таймер `LaunchedEffect` 1 с от `startedAtMs`), `TextButton("Журнал")` 44.dp;
  видима при `viewModel.currentActiveGeneration.collectAsState()` != null.
  Undo/redo кнопки — из W2 (`canUndo`/`canRedo`, `MediaUndoIcon`/`MediaRedoIcon`).
- **Плейсхолдер** (`MediaCanvas.kt`): «Создаю: <модель>…», `clickable` → `onOpenHistory`.
- **Recenter**: в `MediaCanvas`/`MediaStudioScreenFull` — при
  `canvasScale != 1f || canvasOffset != Offset.Zero` кнопка 44.dp
  (`Icons.Filled.CenterFocusStrong`, `contentDescription = "Сбросить масштаб и
  положение, N%"`, текст `%` рядом/внутри), `onClick = { canvasScale = 1f;
  canvasOffset = Offset.Zero; exportUi = exportUi.dropRegion() }`; позиционирование
  `Alignment.BottomEnd` с padding 8.dp и учётом `toolbarTopInset`/дока.
- **`MediaStudioScreenFull.kt`**: чистка строк.

**Тесты:** `MediaStudioTopBarUiTest` (desktopTest): набор видимых кнопок для ширин
320/393/600dp — топбар рендерится в `Box(Modifier.requiredSize(width.dp, 56.dp))`
(ширина из `BoxWithConstraints`), overflow открывает действия, bounds кнопок/чипов
≥ 44.dp, чип показывает `modelDisplayName`; `MediaDockUiTest` (desktopTest,
`MediaStudioVmFixture` + фиктивные `ActiveGeneration`): disabled-причина, статус-строка,
«Журнал» открывает `History`, recenter-кнопка появляется при zoom/pan и сбрасывает,
`handCursor` не тестируется (визуально/чек-лист). Обновить
`MediaStudioLayoutTest` (36.dp визуал/44.dp хит-бокс, Потсик 72.dp).
`MediaGenerationStateViewModelTest`: `currentActiveGeneration` появляется при старте
job текущей сессии и очищается при завершении/ошибке/смене проекта.

**Приёмка:** критерий 4.

### W5. «Выше/Ниже» на один шаг (UX-07)

- **`MediaStudioModels.kt`**: `internal fun List<CanvasLayer>.movedBy(id: String,
  delta: Int): List<CanvasLayer>` (индекс через `indexOfFirst`, `coerceIn`,
  сохраняет порядок остальных; no-op при отсутствии/границе).
- **`MediaStudioViewModel.applyAction`**: `BringForward` → `movedBy(id, +1)`,
  `SendBack` → `movedBy(id, -1)` с `pushUndo`; добавить `CanvasAction.ToTop`/
  `ToBottom` → `toTop`/`toBottom`.
- **`MediaCanvas.kt`**: `layerToolbarActions` (`:885-936`) — новые действия
  `ToTop`/`ToBottom` в overflow-меню (`Icons.Filled.KeyboardDoubleArrowUp`/
  `KeyboardDoubleArrowDown` из `material-icons-extended`, добавлены в список
  исключений критерия 16 и W13) с `contentDescription` «Наверх»/«Вниз»; число действий
  аудио/изображения/видео/текста/штриха из `t_869c0cf9` не меняется (overflow не
  считается строкой). `LayerToolbarGeometry.kt` не меняется (там метрики/раскладка,
  тест `MediaCanvasToolbarGeometryTest` должен остаться зелёным).

**Тесты:** `MediaLayerActionsTest` (commonTest): `movedBy` ±1, границы, отсутствующий
id; `MediaCanvasToolbarUiTest` дополнить: «Выше» вызывает `onAction(BringForward)` без
изменения раскладки кнопок; VM-тест через `applyAction` — индекс меняется на 1.

**Приёмка:** критерий 5.

### W6. Шит моделей и лимит текста (UX-08, UX-18)

- **`MediaModelSheet.kt`** (`MediaModelSheet`):
  - `LazyColumn(state = rememberLazyListState())` с `key = { it.id }`, без
    `verticalScroll`; `contentPadding`; `Modifier.fillMaxHeight(0.85f)`.
  - `var query by rememberSaveable { mutableStateOf("") }`; поле поиска
    `OutlinedTextField`/`SearchBar` с `leadingIcon = Search`, `trailingIcon = Clear`
    (`contentDescription = "Очистить поиск"`), `singleLine`; высота ≥ 44.dp;
    `onTextFieldFocusChanged` — колбэк объявлен в W1, подключение флага
    `isTextFieldFocused` — W10 (MediaModelSheet есть и в scope W6, и в scope W10).
  - `internal fun filterModels(models: List<MediaModel>, query: String): List<MediaModel>`
    (чистая, в `MediaModelSheet.kt`) — case-insensitive `contains` по `id`,
    `modelDisplayName(id)`, `note`, `task` (trim; пустой запрос → все); секции:
    «Текущая модель» (при пустом query, если выбранная есть в списке), аудио —
    существующее деление по `audioFlowModels` («Голос»/«Музыка»/«Эффекты»),
    image/video — без секций, порядок каталога.
  - `internal fun modelDisplayName(id: String): String` (в `MediaModels.kt`, §6.2):
    `id.split('-', '_')` → слова с заглавной; словарь аббревиатур `gpt→GPT`,
    `tts→TTS`, `stt→STT`, `hd→HD`, `api→API`, `ai→AI`; пустой id → `""`.
  - `ModelSheetRow`: `modelDisplayName(model.id)`, вторая строка
    `model.note ?: model.task ?: model.unit`, `PriceBadge`; `selected` →
    `semantics { selected = true }`; `handCursor()`.
  - `onSelect`: UI до вызова запоминает `hadParams = viewModel.params.value.isNotEmpty()`
    (`val params: StateFlow<Map<String, String>>` — `MediaStudioViewModel.kt:264`),
    вызывает `onSelect(model)` (VM `selectImageModel/selectVideoModel/selectAudioModel`
    + `resetParams`), и если `hadParams` и после выбора `viewModel.params.value.isEmpty()`
    — показывает снекбар «Параметры сброшены под модель». Логика снекбара — в
    `MediaStudioScreenFull` (владелец `snackbarHostState`), не в VM.
- **`MediaParamSheet.kt`/`MediaAspectRatioSheet.kt`**: высоты без фиксированных
  значений; строки 48.dp (уже).
- **`MediaStudioScreenFull.kt`:** смена модели при `prompt.length > promptLimit`:
  `AlertDialog` с заголовком «Текст длиннее лимита выбранной модели», кнопками
  «Обрезать до лимита» (`viewModel.setDraft(mode, audioFlow, prompt.take(limit))`) и
  «Оставить текст» (закрыть без изменений); состояние диалога — локальный
  `var limitDialog by rememberSaveable { mutableStateOf<String?>(null) }` (id модели,
  для которой показан; `null` — скрыт) и `var limitDialogSeenPrompt by
  rememberSaveable { mutableStateOf<String?>(null) }` (текст, при котором показан);
  `LaunchedEffect(mode, audioFlow, currentModel?.id, prompt)` ставит диалог, только
  если `prompt.length > limit` и `limitDialog == null` и `limitDialogSeenPrompt !=
  prompt`; любое закрытие (кнопки/Back) сбрасывает `limitDialog = null`, запоминает
  `limitDialogSeenPrompt = prompt`; при изменении `prompt`/модели — повторно
  показывается только для нового текста; авто-обрезки нет. Счётчик
  `{введено}/{лимит}` остаётся в `MediaPromptSheet.kt:96`.

**Тесты:** `MediaModelLabelTest` (commonTest): `modelDisplayName` на примерах
(`gpt-image-2` → `GPT Image 2`, `sora_2`, `eleven-tts-v3`, пустой id);
`filterModels` по id/имени/note/task, регистр, пустой запрос. `MediaModelSheetUiTest`
(desktopTest): 200 моделей (только видимые в дереве — проверка по семантике/количеству
узлов), поиск/очистка, выбор, `selected`, секции «Голос»/«Музыка»/«Эффекты» для аудио
и отсутствие секций у image/video, снекбар «Параметры сброшены под модель» при
смене с непустыми параметрами. `MediaPromptLimitUiTest`: смена модели под длинным
текстом → `AlertDialog` с двумя кнопками, «Оставить текст» сохраняет, «Обрезать»
усекает до лимита, авто-усечения нет, повторно не показывается для той же модели;
счётчик отображается.

**Приёмка:** критерий 6, 13 (часть про лимит).

### W7. Проекты по spec §12 (UX-01, UX-09)

- **`MediaStudioViewModel.kt`:** использует существующие методы
  `MediaProjectStore` (`media/MediaProject.kt:260-303`): `save(id: String, project:
  MediaProjectFile): Boolean`, `load(id: String): MediaProjectFile?`, `list():
  List<MediaProjectMeta>`, `delete(id: String): Boolean` (`save` перезаписывает файл с
  тем же id); ошибки чтения/записи — `mediaStorageError()` / `mediaErrorInfo(cause)`
  из `media/MediaErrors.kt:82,41` (сигнатуры store не меняются).
  - `val activeProjectId: StateFlow<String>` (начальное `ACTIVE_ID`; обновлять в
    `openProject` = id, `importProject` = new id, `newProject` = ACTIVE_ID, удалении
    активного = ACTIVE_ID).
  - `internal fun uniqueCopyName(base: String, existing: List<MediaProjectMeta>):
    String` (чистая, `internal` для commonTest): `"<name> (копия)"`, затем
    `"<name> (копия 2)"`…; `base` — имя исходного проекта (trim; пустое → «Без
    названия»).
  - `fun duplicateProject(id: String): String?` — `load(id)`; новый id
    `Uuid.random().toString()` (как в `saveProjectNow` :1150 и `importProject` :1218);
    имя `uniqueCopyName(source.name, projects.value)`; `save(newId, copy)`; при
    успехе `refreshProjects()` и вернуть newId, при ошибке — `null` +
    `_error = mediaStorageError()`. Файл-источник не изменяется.
  - `fun saveProjectNow(): Boolean` — существующее поведение (новый uuid, имя текущего
    проекта/по дате) + новая запись становится активной (`activeProjectId = newId`,
    `projectName = copy.name`, `saveActiveSnapshot()` пишет в неё); KDoc: «Сохранить
    копию текущего состояния (spec §12)»; UI-подпись «Сохранить копию»; при ошибке
    `_error = mediaStorageError()`.
  - `val projectCovers: StateFlow<Map<String, String>>` — кэш `id → localPath`
    первого image/video элемента проекта; заполняется в `refreshProjects()` через
    `store.load(id)` (фон, `viewModelScope.launch(Dispatchers.Default)`); ошибка
    чтения → запись не заполняется (плейсхолдер), ошибка не показывается.
  - `fun renameProject(id: String, newName: String): Boolean` — trim, `isNotEmpty()`,
    `length <= 80`; `load(id)` → `copy(name = trimmed, updatedAtMs = nowMs())` →
    `save(id, …)`; при ошибке записи `_error = mediaStorageError()`; `refreshProjects()`.
  - `fun deleteProject(id: String)`: `delete(id)`; если id == `activeProjectId` —
    очистить elements/sequence/selection, `beginProjectSession()`,
    `activeProjectId = ACTIVE_ID`, имя/createdAt по дате, `saveActiveSnapshot()`,
    `clearUndoHistory()`; `refreshProjects()`.
  - `fun newProject()` — существующий код; явное сохранение перед очисткой: если
    `activeProjectId != ACTIVE_ID` — `store.save(activeProjectId, snapshot)` (перезапись
    файла открытого проекта), иначе — `saveProjectNow()` (новая именованная копия);
    после `beginProjectSession` установить `activeProjectId = ACTIVE_ID`,
    `clearUndoHistory()`; KDoc уточнить правило.
- **`MediaProjectSheet.kt`:** подписи/регистрация колбэков (логика — в
  `MediaStudioScreenFull`):
  - Заголовок `Text("Проекты", semantics heading)`, `×` 44.dp, `+` 44.dp; ряд кнопок:
    «Сохранить копию», «Экспорт .potsproj», «Импорт» (кнопки ≥44.dp высоты); строка
    проекта: миниатюра 48.dp (§6.5), `Surface.clickable(onOpen)` + бейдж «Открыт» при
    `activeProjectId == project.id`, мета, кнопки 44.dp: «Открыть» (или строка),
    экспорт `MediaProjectSaveIcon`, переименовать `Icons.Filled.Edit`, удалить
    `Icons.Filled.Delete`; `handCursor()`. Новые параметры: `activeProjectId`,
    `projectCovers`, `onOpen`, `onSaveCopy`, `onDuplicate(id)`, `onRename(id)`,
    `onDelete(id)`, `onNewProject`, `onExport(id)`, `onExportCurrent`, `onImport`,
    `onDismiss`.
  - Диалоги подтверждения — **один владелец**, `MediaStudioScreenFull`: локальное
    состояние `var projectDialog by rememberSaveable { mutableStateOf<ProjectDialog?>(
    null) }`, `sealed interface ProjectDialog { data class Rename(id, currentName);
    data class Delete(id, name); data object ConfirmNew }` (файл `MediaProjectSheet.kt`,
    рядом с шитом); рендер `AlertDialog` в корневом `Box` поверх шита; при закрытии
    `Projects` `projectDialog = null`; `Back` пока открыт диалог обрабатывает сам
    `AlertDialog.onDismissRequest`; переименование — `OutlinedTextField` + «Сохранить»/
    «Отмена» (пустое/длинное — ошибка под полем, кнопка disabled).
- **`MediaStudioScreenFull.kt`**: вызовы `openOverlay(Projects)`; локальный флаг
  `showProjects` удалён (W1); `onNewProject` проверяет
  `elements.isNotEmpty() || sequence.clips.isNotEmpty()` → `projectDialog = ConfirmNew`
  → `viewModel.newProject()`; `onDelete(id)` → `projectDialog = Delete(id, name)` →
  `viewModel.deleteProject(id)`; `onRename(id)` → диалог → `renameProject`;
  `onDuplicate(id)` → `viewModel.duplicateProject(id)`. «Сохранить копию» в шапке =
  `viewModel.saveProjectNow()` (копия текущего состояния становится активной),
  «Дублировать» в строке = `duplicateProject(id)`; «Экспорт .potsproj» =
  `exportProject(id)`/`exportActiveProject()` через `exportProjectToDevice`/`exportActiveProjectToDevice`.

**Тесты:** `MediaStudioProjectsViewModelTest` (desktopTest, `MediaStudioVmFixture`):
`uniqueCopyName` (commonTest), `saveProjectNow`/`duplicateProject` новый id и
имя-копия, исходник не меняется, `saveProjectNow` переключает `activeProjectId`;
автосохранение открытого именованного проекта пишет в его файл (правки видны при
повторном открытии); `newProject` для именованного проекта перезаписывает его файл
(новой копии не создаёт), для `ACTIVE_ID` — вызывает `saveProjectNow()`;
`projectCovers` заполняется localPath первого медиа-элемента; `renameProject`
валидация; `deleteProject` активного очищает канвас/сбрасывает активный/сессию;
неизвестная `schemaVersion` → существующая ошибка `UnsupportedVersion` (заголовок
«Формат не поддерживается»); обновить `MediaStudioProjectWiringTest` под новые
сигнатуры. `MediaProjectSheetUiTest`: миниатюра/плейсхолдер, бейдж «Открыт», диалоги
(переименование/удаление/новый проект при непустом), кнопки ≥44.dp, «Сохранить
копию», «Дублировать».

**Приёмка:** критерий 7.

### W8. Аудио-слой (UX-11)

- **`MediaCanvas.kt`**: `CanvasLayerOverlay(..., transformEnabled: Boolean = true)`;
  для `layer is AudioLayer` передавать `false` — не подключать
  `detectTransformGestures`/drag; `clickable` выделение и плеер остаются; кнопки
  плеера внутри карточки не должны пропускать drag в слой (transform отключён).
  `MediaStudioScreenFull` не передаёт `onMove/onScale/onRotate` для аудио (или
  `CanvasLayerOverlay` игнорирует); `layerToolbarActions` для аудио — существующий
  набор из 8 действий без rotate/scale (`t_869c0cf9`, закреплён
  `MediaCanvasToolbarGeometryTest`).
- Семантика: `contentDescription = "Аудио-элемент: <title>"`.

**Тесты:** `MediaAudioLayerCanvasTest` (desktopTest): drag по кнопке Play и по волне
не вызывает `onMove`/`onScale`/`onRotate`; выделение работает; тулбар аудио — 8
действий; (негатив) drag по пустой карточке тоже не двигает (transform off).

**Приёмка:** критерий 8.

### W9. Адаптивность и раскладка (UX-12)

- **`MediaHistorySheet.kt`**: `LazyColumn` без 520.dp — `Modifier.fillMaxHeight(0.85f)`
  (без `LocalConfiguration`: высота задаётся родителем шита); действия 44.dp.
- **`MediaModelSheet.kt`/`MediaProjectSheet.kt`/`MediaParamSheet`/`MediaVoiceSheet`/
  `MediaVoiceCloneSheet`/`MediaAspectRatioSheet`**: `fillMaxHeight(0.85f)`,
  `navigationBarsPadding`, `imePadding` где нужен ввод (голос/клонирование/проект).
- **`MediaExportDialog.kt`**: `Surface` `widthIn(max = 420.dp)` и
  `fillMaxHeight(0.95f)` + `verticalScroll`; кнопки 44.dp.
- **`MediaStudioScreenFull.kt`**: `BoxWithConstraints` на корне — при ширине ≥ 840dp
  ограничить ширину контента (док/панели/шиты `widthIn(max = 560.dp)` по центру),
  канвас не ограничивать; на узких — текущая раскладка. Убедиться, что тулбар
  слоя клампится с учётом safe area (уже `LayerToolbarGeometry`).
- **Контент шитов как отдельные composable:** вынести `MediaProjectSheetContent(...)`,
  `MediaHistorySheetContent(...)`, `MediaModelSheetContent(...)`,
  `MediaExportDialogContent(...)` (в соответствующих файлах) — шит/диалог обёртка
  задаёт `fillMaxHeight(0.85f)`/`widthIn(max=420.dp)`, контент тестируется внутри
  `Box(Modifier.requiredSize(w, h))` без окна.
- **Тесты:** `MediaStudioAdaptiveUiTest` (desktopTest): `Modifier.requiredSize(320,480)`,
  `(393,852)`, `(852,393)`, `(800,1280)` + `CompositionLocalProvider(LocalDensity(... fontScale = 1.5f))`:
  контент шитов/диалогов (через `*Content`) скроллируется до последнего элемента,
  ключевые кнопки (закрытие/создать/открыть/удалить) в bounds, заголовки не обрезаны
  (проверять `onTextLayout`/`TextLayoutResult.hasVisualOverflow` в тесте-обёртке или
  отсутствие `TextOverflow.Clip` без ellipsis).

**Приёмка:** критерий 9.

### W10. Доступность, фокус, desktop-ввод (UX-13, §0)

- **`MediaCanvas.kt`**: у слоя `semantics { contentDescription = "<Вид>: <название>";
  if (selected) selected = true; stateDescription = if (visible) "видим" else "скрыт" }`;
  `Role.Button`; `onClick` semantics (clickable); `hoverable` для десктопа — фон
  `onSurface.copy(alpha = 0.08f)` при hover; `handCursor()` на обёртке слоя.
- **`MediaLayersPanel.kt`**: `customActions` у строки «Выше»/«Ниже» (вызывают
  `movedBy`/`applyAction`), `selected`/`stateDescription`, кноб рельса — цвет из
  `colorScheme` (§6.9); `handCursor`.
- **`MediaDrawMode.kt`/`MediaTextPanel.kt`**: `InkSwatch`/`WidthPreset` — `Role.RadioButton`,
  `selected`, `contentDescription` («Цвет: белый/чёрный/красный», «Толщина: N»),
  размер 44.dp; `PanelIcon` → 44.dp хит-бокс; ✓/× 44.dp; `handCursor`.
- **`MediaDock.kt`**: `ModeSegment` — `Role.Tab`, `selected`,
  `contentDescription = "Режим: Изображение|Видео|Аудио"`; `DockIconButton` 44.dp;
  `hoverable`/`handCursor`; `OpacityRail` — `Modifier.semantics { progressBarRangeInfo =
  ProgressBarRangeInfo(alpha, 0f..1f); stateDescription = "Прозрачность N%";
  customActions = listOf(±10%) }` + `handCursor`; `MediaLayersPanel` рельс
  прозрачности — так же (`progressBarRangeInfo` + `stateDescription` + `customActions`).
- **`MediaAudioPlayer.kt`**: кнопки 44.dp; `contentDescription` «Назад 10 секунд»,
  «Воспроизвести»/«Пауза», «Вперёд 10 секунд», «Громкость», «Скорость»; волна —
  `contentDescription = "Аудиоволна"` (или прогресс, если доступно);
  `handCursor`.
- **`MediaVideoPlayer.kt`**: текстовые «▶»/«↗» → `IconButton` 44.dp с
  `Icons.Filled.PlayArrow`/`Icons.Filled.OpenInNew`, описания «Воспроизвести»/
  «Открыть во внешнем плеере»; `handCursor`.
- **Фокус шитов/диалогов**: `FocusRequester` на первом контроле (поиск в моделях,
  первое поле именования, «Закрыть» в остальных) + `LaunchedEffect(Unit) {
  runCatching { focusRequester.requestFocus() } }`; триггер-кнопка хранит
  `FocusRequester` (список триггеров — §6.8: кнопки топбара Импорт/Модели/Проекты/
  Журнал/overflow, «Журнал» дока/статус-строки, чипы дока, «Другая модель» карточки
  ошибки) и после `closeOverlay` возвращает
  фокус (`LaunchedEffect(stack) { if (stack.frames.isEmpty()) trigger.requestFocus() }`);
  `paneTitle` на контейнере шита через `Modifier.semantics`; `semantics { heading() }`
  у заголовков; `FocusTraversalGroup` на `Surface` оверлея; на desktop полный trap
  не обещается (OQ-9).
- **Клавиатура desktop** (`MediaStudioScreenFull` корневой `onPreviewKeyEvent`):
  `Ctrl+Z`/`Meta+Z` → если `!isTextFieldFocused` (один `MutableState<Boolean>` в
  `MediaStudioScreenFull`, §6.8; `onFocusChanged` из `MediaTextPanel` и поиска
  `MediaModelSheet`), `viewModel.undo(); true`; при фокусе в поле событие уходит полю
  (`false`); `Ctrl+Shift+Z`/`Ctrl+Y` → redo тем же правилом; `Escape` → §6.1;
  `Ctrl+Enter` остаётся в `MediaPromptSheet`; тест через `performKeyInput` на
  desktop.
- **`TopBarIconButton`/`TopBarChip`/`DockIconButton`/`PanelIcon`/все `Modifier.clickable`** —
  `handCursor()`; проверить grep по затронутым файлам: ни один кликабельный не без
  курсора. Hover: Material `IconButton`/`Button` дают hover; кастомные `Surface.clickable`
  (`ProjectRow`, `LayerRow`, `InkSwatch`, `WidthPreset`, `ModeSegment`, чипы) —
  `hoverable` + фон наведения.

**Тесты:** `MediaAccessibilityUiTest` (desktopTest): `Selected`, `StateDescription`
(«скрыт», «40%»), `contentDescription`, `customActions` у слоя; `Role.RadioButton`/
`selected` у палитры/толщины; `ModeSegment` — tab/selected; начальный фокус
(`SemanticsProperties.Focused`) после открытия шита и возврат на триггер после
закрытия (desktop); `MediaUndoShortcutTest`: `Ctrl+Z`/`Ctrl+Shift+Z` меняют
`elements`+`undo`-состояние (через UI-тест с фокусом на корне, без текстового поля).
`MediaStudioTouchTargetTest`: bounds ≥ 44.dp для списка контролов (§3.7).

**Приёмка:** критерий 10, 16.

### W11. Пустое состояние и размещение (UX-14, UX-15)

- **`MediaCanvas.kt`**: пустой канвас — текст по режиму:
  `image` «Опиши картинку и нажми «Создать»»; `video` «Опиши ролик и нажми
  «Создать»»; `audio` «Опиши звук или озвучь текст»; `testTag("studioEmptyState")`.
- **`MediaLayersPanel.kt`**: пустое состояние панели — «Слоёв пока нет — сгенерируйте
  или импортируйте элемент» (`testTag("layersEmptyState")`).
- **`MediaCanvasGeometry.kt`** (новый, commonMain, без Compose):
  `internal fun autoPlacePosition(sizePx: IntSize, index: Int, viewportPx: IntSize,
  offsetPx: Offset): Offset` — правила §6.3: при `viewportPx == IntSize.Zero` →
  `Offset(index * 32f, index * 32f)`; иначе
  `x = viewportPx.width / 2f - offsetPx.x - sizePx.width / 2f + (index % 6) * 24f`,
  `y = viewportPx.height / 2f - offsetPx.y - sizePx.height / 2f + (index % 6) * 24f`,
  затем `x.coerceAtLeast(0f)`, `y.coerceAtLeast(0f)`; `index` = `elements.size` до
  добавления. Здесь же `internal fun layerSizePx(layer: CanvasLayer): IntSize` —
  детерминированные размеры для расчёта размещения (px): `ImageLayer`/`VideoLayer`
  — 320×320, `AudioLayer` — 320×120, `TextLayer` — 240×64, `StrokeLayer`/`ArrowLayer`
  — 0×0 (центрируются без вычета размера). `data class CanvasFrame(val viewportPx:
  IntSize, val offsetPx: Offset)`.
- **`MediaStudioViewModel.kt`**: `fun setCanvasViewport(viewportPx: IntSize, offsetPx:
  Offset)` сохраняет `private var canvasFrame = CanvasFrame(viewportPx, offsetPx)`;
  `addElement` (в т.ч. ветка `placeOnCanvas`) и `importFromGallery` берут позицию
  `autoPlacePosition(layerSizePx(layer), elements.value.size, canvasFrame.viewportPx,
  canvasFrame.offsetPx)`; `importFromGallery` пробрасывает актуальные значения.
  `addEditedAudioElement` — если ставит через `addElement`, наследует; проверить.
  Импорт `.potsproj` (`applyProject`) сохраняет координаты.
- **`MediaStudioScreenFull.kt`**: на `onSizeChanged`/`onGloballyPositioned` канваса
  вызывать `viewModel.setCanvasViewport(size, Offset(canvasOffset.x, canvasOffset.y))`
  — `size` из `onSizeChanged`, `canvasOffset` — существующая локальная переменная
  канваса (`:204,209`).
- **Тесты:** `MediaStudioPlacementTest` (commonTest, чистая функция):
  центр/каскад/кламп/fallback при `viewportPx == IntSize.Zero`, `index` = 0/1/6/7;
  `MediaStudioPlacementViewModelTest` (desktopTest, `MediaStudioVmFixture`):
  `setCanvasViewport` → `addElement` (вкл. `placeOnCanvas`) и `importFromGallery`
  ставят элемент с рассчитанными координатами; без `setCanvasViewport` — fallback
  `index*32`; `MediaStudioEmptyStateUiTest` (desktopTest): тексты по режимам и пустая
  панель слоёв.

**Приёмка:** критерии 11, 12.

### W12. Ошибки §8, карточка на канвасе, файловые операции (UX-17)

- **`MediaCanvas.kt`**: новый `MediaCanvasErrorCard(error: MediaGenerationErrorUi,
  onRetry, onAnotherModel, onDismiss)` (`MediaGenerationErrorUi` — §6.4, владелец VM
  `lastGenerationError: StateFlow<MediaGenerationErrorUi?>`): `Surface(errorContainer)`,
  иконка `MediaErrorIcon` (W0), заголовок/деталь/категория из `error.info`
  (`MediaErrorInfo`), кнопки «Повторить», «Другая модель», «Скрыть» (44.dp, текст);
  рендер в канвасе на месте плейсхолдера. `onRetry` — `viewModel.repeat(localId)`
  (existing, тот же idempotency-ключ), `onAnotherModel` — `openOverlay(Models)`,
  `onDismiss` — `viewModel.dismissGenerationError(jobId)`.
- **Файловые операции** (§6.4, владелец VM): `val isFileOpRunning: StateFlow<Boolean>`,
  `val fileOpError: StateFlow<MediaErrorInfo?>`, `val fileOpDone: StateFlow<Int>`
  (счётчик успехов), `fun clearFileOpError()`. **Seam для
  тестов:** конструктор `MediaStudioViewModel` получает параметр
  `fileSaver: suspend (bytes: ByteArray, name: String, extension: String) -> Unit = { b,
  n, e -> saveFileToDevice(b, n, e) }` (дефолт — текущий `saveFileToDevice`; фикстура
  `MediaStudioVmFixture` передаёт fake `fileSaver`, бросающий/записывающий в
  tmp-файл). Реализация: suspend-операции записи на устройство — `viewModelScope.launch`
  (VM уже использует `viewModelScope`, `MediaStudioViewModel.kt:711,722,1806,1861`);
  синхронные store-вызовы (`saveProjectNow`/`duplicateProject`/`renameProject`/
  `deleteProject`, `importProject(bytes)` — быстрые, локальные) индикатор не
  показывают (flag не требуется); наблюдаемый `isFileOpRunning` — только у
  suspend-операций с устройством:
  `fun exportProjectToDevice(id: String)`, `fun exportActiveProjectToDevice()` (внутри:
  `exportProject(id): Pair<String, ByteArray>?` (nullable,
  `MediaStudioViewModel.kt:1198`) / `exportActiveProject(): Pair<String, ByteArray>` +
  `saveFileToDevice`,
  `finally { _isFileOpRunning.value = false }`), существующие `saveToGallery`,
  `exportToGallery`, `exportCanvasToGallery` — обернуть тем же `beginFileOp()`/`try`/
  `finally`; при исключении `_fileOpError.value = mediaErrorInfo(cause)`
  (`media/MediaErrors.kt:41`), при чтении/записи store — `mediaStorageError()` (`:82`);
  успех → UI-снекбар «Файл сохранён» (событие — счётчик
  `_fileOpDone: MutableStateFlow<Int>` в VM, публичный `val fileOpDone: StateFlow<Int>`;
  в `MediaStudioScreenFull` — `LaunchedEffect(fileOpDone)` с `showSnackbar`). Вызовы
  `saveFileToDevice` из `scope.launch` в `MediaStudioScreenFull.kt:925,933`
  заменяются на `viewModel.exportProjectToDevice(id)`/`exportActiveProjectToDevice()`.
  Кнопки экспорта/импорта disabled/`CircularProgressIndicator` при `isFileOpRunning`;
  снекбар ошибки §8 с «Закрыть» → `clearFileOpError()`. Промпт и канвас не сбрасываются.
- **Тесты:** `MediaErrorCardUiTest` (desktopTest, `MediaStudioVmFixture`): ошибка
  генерации → карточка с тремя действиями на данных `MediaGenerationErrorUi`,
  «Скрыть» вызывает `dismissGenerationError`, «Другая модель» открывает `Models`,
  промпт сохраняется; `MediaProjectFileOpsUiTest`: ошибка `saveFileToDevice` →
  снекбар §8 и кнопка снова активна; успех → «Файл сохранён»; состояние загрузки
  видно при `isFileOpRunning = true`.

**Приёмка:** критерий 13 (часть про ошибки).

### W13. Тема и иконки (UX-16, §9)

- **Тема:** `MediaLayersPanel.kt:525` — кноб через `MaterialTheme.colorScheme`
  (передать цвет в `Canvas` из `colorScheme.surface`/`onSurface`; проверить контраст
  на primary-треке в обеих темах); новые элементы W4/W6/W9/W10/W12 — только
  `colorScheme`/`potsAdaptiveCardColors`. Allowlist хардкода — §6.9 (не расширять);
  в отчёте зафиксировать итоговый список «файл:линия» (база 21/8 − кноб + scrim
  `MediaFullScreenOverlay.kt`).
  Проверка: ревью diff по allowlist-списку + офлайн-чек-лист светлой/тёмной темы
  (студия, шит моделей, проекты, экспорт, лайтбокс) с фиксацией результата в отчёте
  (скриншоты desktop, если доступны; иначе — честная пометка «не проверено на
  устройстве»).
- **Иконки:** W0-объекты `MediaIcons.kt` подключены для: Undo/Redo
  (`MediaUndoIcon`/`MediaRedoIcon`), Проекты (`MediaProjectsIcon`), Экспорт проекта
  (`MediaProjectSaveIcon`), карточка ошибки (`MediaErrorIcon`), предупреждение о
  лимите (`MediaWarningIcon` — если `AlertDialog` с иконкой в заголовке); recenter
  — `Icons.Filled.CenterFocusStrong` (исключение, документировано); overflow «Наверх/Вниз»
  — `Icons.Filled.KeyboardDoubleArrowUp`/`KeyboardDoubleArrowDown` (исключение, W5). `MediaTopBar`
  кнопки «Проекты» в topbar — `MediaProjectsIcon`, «Импорт» — остаётся
  `AddPhotoAlternate` (в §9 нет отдельного файла импорта), «Журнал» — `History` (нет
  файла), «Модели» — `Tune` (нет файла) — оставить Material Filled как базу; полная
  миграция — OQ-8.
- **Документация:** обновить `docs/features/media-studio.md` по W0–W12 + Key Files:
  добавить `MediaOverlayStack.kt`, `MediaOverlayStackSaver.kt`,
  `MediaFullScreenOverlay.kt`, `MediaIcons.kt`, `MediaUndo.kt`,
  `MediaCanvasGeometry.kt`; строку 185 (recenter) заменить; `Last verified` = дата
  коммита; поведенческие абзацы без Kotlin-блоков (правило AGENTS.md).

**Приёмка:** критерии 14, 15, 16 (иконки).

### Трассируемость находок → пакеты

| Находка | Пакеты |
|---|---|
| §0/§9 (иконки) | W0, W13 |
| UX-01 | W1, W7 |
| UX-02 | W1 |
| UX-03 | W2 |
| UX-04 | W3 |
| UX-05 | W4, W0 |
| UX-06 | W4, W9, W10 |
| UX-07 | W5 |
| UX-08 | W6 |
| UX-09 | W7 |
| UX-10 | W4 |
| UX-11 | W8 |
| UX-12 | W9 |
| UX-13 | W10 |
| UX-14 | W11 |
| UX-15 | W11 |
| UX-16 | W13 |
| UX-17 | W12 |
| UX-18 | W6 |

### Команды проверки (Kodi)

```bash
./gradlew spotlessApply
./gradlew :composeApp:compileKotlinDesktop
./gradlew :composeApp:desktopTest --tests '*Media*'
./gradlew :composeApp:desktopTest
./gradlew :androidApp:assembleFossDebug
./gradlew spotlessCheck
```

Порядок CI: `spotlessApply` → `updateScreenshots` (если меняются скриншоты) →
`desktopTest`. JDK 21 (`org.gradle.java.home`).

### Вне объёма

- Отмена активной генерации у провайдера (OQ-3).
- Полная локализация строк (composeResources RU/EN) — отдельная карточка (OQ-4).
- Полная миграция 32 SVG-иконок набора §9 (OQ-8).
- Боковая панель слоёв на ≥840dp (OQ-6) — в 3.27.1 только ограничение ширины.
- Оптимизация перерисовки канваса и FPS-замер (OQ-7).
- Полный focus trap на desktop (OQ-9).
- Перемещение аудио-карточки по канвасу (OQ-5).
- Инструментальные Android-тесты Back (ручной чек-лист в отчёте Kodi).
- Визуальный редизайн (цвета/типографика) — по отдельному визуальному ревью.
