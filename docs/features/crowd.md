# Толпа (Crowd) — асинхронные суб-агенты

**Last verified:** 2026-12-29

Режим Pots 3.27: основной агент остаётся быстрым диспетчером, а рабочие задачи поручает
асинхронным суб-агентам (3.27.1: оркестратор делегирует всё, что требует инструментов и
действий). Всё выключено по умолчанию; при `crowd_enabled=false` чат, агент и Hands-Free
ведут себя точно как раньше — ни новых инструментов, ни секций в промпте, ни изменений
UI-настроек (кроме самой секции «Толпа» в настройках).

## 3.27.1 — включение и флоу: main отвечает сразу, работают суб-агенты

- **Главный агент в режиме «Толпа» — только оркестратор.** При `crowd_enabled=true`
  `buildAgentToolSet` (через `getAvailableTools(profile, forSubagent = false)`) возвращает
  main-агенту ровно четыре инструмента очереди (`CrowdTools.TOOL_NAMES`: `spawn_subagent`,
  `list_subagents`, `cancel_subagent`, `set_subagent_priority`) — ни обычных рабочих
  инструментов, ни MCP-администрирования, ни platform-extras, ни мета-инструментов.
  Это действует в облачном (`toolsForRequest`) и локальном (`getLocalSafeTools`, выбор
  пользователя в `LocalToolSelection` для этих четырёх не применяется) путях, а также в
  промпте (`remoteTools` / `toolNames`) — поэтому секции vault/ADB/media/network/camera/
  automation/scheduling, завязанные на `toolNames`, у main в этом режиме не рендерятся.
- **Суб-агенты не изменились.** Их набор — `subagentTools(snapshot)` =
  `getAvailableTools(profile, forSubagent = true)` минус `CrowdTools.TOOL_NAMES` и
  `SUBAGENT_FORBIDDEN_TOOLS`; allowlist и frozen profile работают как раньше.
- **ToolExecutor — второй барьер.** В режиме «Толпа» вызов любого не-толпового имени
  main-ходом (без `ToolAllowlistElement` в контексте) отклоняется до поиска инструмента и
  до lazy-гейта с ошибкой, направляющей к `spawn_subagent`; это закрывает и обход через
  `find_tools`/`list_tools`/`describe_tool`, и инструмент, активированный `describe_tool`
  до включения режима. Суб-агентский ран с allowlist исполняется как прежде.
- **Промпт оркестратора** (`ChatSystemPromptBuilder`): `DEFAULT_CROWD_SECTION` переписан —
  main сам не выполняет действия; любой запрос с инструментами/действиями/данными/ui
  сразу делегируется `spawn_subagent` с полным `task` (и явным `context`), затем в том же
  ответе короткое подтверждение (1–2 предложения); простые разговорные вопросы main
  отвечает сам; ждать субагента в том же ходе нельзя; на `subagent_result` — краткий
  осмысленный комментарий (не копия отчёта), несколько результатов можно объединить; при
  ошибке `spawn_subagent` (queue_full/rate_limited/crowd_disabled/профиль) main сообщает
  о ней и не подменяет работу прямыми инструментами. Общие секции, противоречащие этой
  роли, в режиме оркестратора заменяются/опускаются: `DEFAULT_CROWD_TOOL_USE_SECTION`
  вместо «делай lookups сам», `DEFAULT_CROWD_VOICE_OUTPUT_SECTION` без `potsik`-тула,
  метод «Сисадмина» и тело `mini-app-authoring` не добавляются. При `crowd_enabled=false`
  все секции байт-в-байт прежние.
- **Переключение без перезапуска.** Ни промпт, ни набор инструментов не кэшируются:
  `toolsForRequest`, `getActiveSystemPrompt`, `getLocalSafeTools` и
  `buildAgentToolSet` читают `appSettings.isCrowdEnabled()` на каждый запрос, поэтому
  следующий же ход после переключателя — уже оркестратор (и наоборот).
- **Доставка результатов без потерь** (`CrowdAutoTurn`, `ChatViewModel`): результат,
  пришедший во время пользовательского или автоматического хода, запоминается
  (`waitingForReaction`) и получает реакцию сразу после окончания этого хода (через тот же
  дебаунс и лимит окна); несколько результатов за ход дают одну реакцию; результат,
  пришедший во время авто-хода, даёт следующий ход после него; пользовательский ход
  по-прежнему потребляет уже лежащие в контексте результаты. Ход, остановленный
  пользователем (Stop, `CancellationException` в `ChatViewModel.askInternal`), тоже
  завершает ожидание: `onMainTurnFinished()` вызывается в `finally`, так что пришедший во
  время отменённого хода результат получает реакцию. Флаг `isLoading` принадлежит ходу
  (`turnId`/`activeTurnId` в `ChatViewModel`): отменённый ход, который возобновляется уже
  после следующего сообщения пользователя, не гасит busy-флаг нового хода и не планирует
  поверх него реакцию — иначе гард «один ход за раз» обходился бы после Stop. Kill switch (`cancel`) сбрасывает и
  отложенную реакцию, и предикат `canStartTurn` читает `crowdEnabled`: проход доставки
  проверяет режим до `consumeCrowdResult`, до `appendSubagentResult` и до
  `onResultDelivered`, поэтому выключение режима посреди уже идущего прохода (append —
  суспендящий вызов) не дописывает результат и не взводит авто-ход. Все проходы доставки
  идут под одним `crowdDeliveryMutex` (`scheduleCrowdDelivery`), `consumeCrowdResult`
  гарантирует доставку ровно один раз.
- **Фоновые прогоны — исключение.** Heartbeat и задачи расписания идут через
  `askWithTools`, который оборачивает весь прогон в `HeadlessRunElement`; тихие
  вспомогательные вызовы (`askSilently` — усилитель текста, суммаризация —
  `askSilentlyWithInstance`, локальная ветка `askOnce`) тоже помечены
  `HeadlessRunElement`. Единый предикат `currentIsOrdinaryAudience()` (`data/ConversationIdContext.kt`:
  `ToolAllowlistElement` или `HeadlessRunElement`) — единственный источник истины для
  репозитория и `ToolExecutor`: такой прогон получает обычный рабочий набор инструментов
  (`availableTools(null, forSubagent = true)`), обычный промпт (`crowdEnabled = false` в
  `getActiveSystemPrompt`) и разрешение на исполнение в `ToolExecutor`
  (`platformTools(ordinary = true)`). Иначе при включённой «Толпе» фоновый прогон стал бы
  оркестратором и вернул бы только «взял в работу», а содержательный итог осел бы в чужом
  чате. При `crowd_enabled=false` признак ничего не меняет. Аудитория вызова в
  `ToolExecutor` (main / суб-агент / фоновый прогон) определяет и набор, в котором ищется
  имя инструмента: main ищет в четырёх толповых, суб-агент, фоновый прогон и тихий вызов —
  в обычном.

## Что реализовано в карточке A (ядро)

- **Настройки** (`CrowdSettings`, ключи `crowd_*`, `data/AppSettingsCrowd.kt`):
  `enabled` (false), `maxConcurrent` (2, 1..8), `subPrompt` (дефолт + сброс), `useProfiles`,
  `timeoutSeconds` (600, 30..3600), `maxQueue` (50), переопределения лимитов
  (`toolCallsPerMinute`, `maxRepeatedToolCalls`, `maxToolIterations`, `maxParallelToolCalls`,
  `maxApiRetries` — null означает «наследовать `AgentTuning`»). Все числа клампятся при
  сохранении и чтении. Секция `ImportSection.CROWD` включена в экспорт/импорт настроек:
  экспортируется только при включённом режиме, импорт не трогает настройки, если ключей
  `crowd_*` в файле нет. Применённый импорт этой секции уведомляет диспетчер
  (`onSettingsChanged()`), как и `setCrowdSettings`: поток `crowdEnabled`, kill switch и
  пробуждение очереди срабатывают по импорту так же, как по переключателю в настройках.
- **Хранилище задач** (`CrowdTask`, `CrowdTaskStore`, `CrowdTaskPersistence`):
  версионированный JSON `{"version":1,"tasks":[...]}`; на JVM/Android — атомарная запись
  файла `crowd/tasks.json` под `getAppFilesDirectory()` (temp + `Files.move`), на iOS/wasmJs —
  ключ настроек `crowd_tasks_json`. Старые завершённые задачи (>7 дней) вычищаются при
  загрузке; битые записи отбрасываются поштучно, битый файл не ломает загрузку. При рестарте
  `queued` остаются в очереди, `running` становятся `interrupted` (или `cancelled`, если
  отмена была запрошена) с сохранённым частичным результатом.
- **Диспетчер** (`CrowdDispatcher`): единая очередь приложения без привязки к Compose.
  Порядок HIGH → NORMAL → LOW, FIFO внутри приоритета; не больше `maxConcurrent` запусков;
  `maxQueue` ожидающих; лимит 10 spawn-запросов в минуту на чат; идемпотентность по
  `idempotencyKey` в пределах родительского чата; таймаут (`timeoutSeconds` задачи,
  ограничен настройкой) и кооперативная отмена с сохранением частичного текста; каждое
  изменение состояния пишется на диск до публикации; события `Queued/Started/Progress/Finished`
  для UI. Выключение режима — kill switch: очередь отменяется, запущенные отменяются
  кооперативно. Job запуска регистрируется в той же критической секции, что и переход в
  `running`, поэтому принятая отмена не теряется на старте: задача, завершившаяся после
  принятого `cancel`, финализируется как `cancelled` с сохранённым частичным текстом.
  Пробуждение очереди после финализации выполняется вне отменённой корутины
  (`withContext(NonCancellable)`), поэтому отмена выполняющейся задачи сразу занимает
  освободившийся слот следующей `queued`-задачей (то же для kill switch).
  Изменение настроек при включённом режиме (например, рост `maxConcurrent`) сразу будит
  очередь.
- **Изолированный раннер** (`AgentRunner`, `AgentRunRequest`, `AgentRunOptions`,
  реализация `RepositoryAgentRunner` в `RemoteDataRepository`): собственный `History`
  (только brief + явный `context`), системный промпт = soul профиля + суб-промпт
  (`SubagentPromptBuilder`) + секция персоны «Сисадмин» (если не активен её скилл) +
  ограничения, снимок профиля/модели на момент spawn, `depth=1` (суб-агент не порождает
  суб-агентов), sandbox-контекст `subagent-<taskId>`, `HeadlessRunElement` на весь прогон
  (владельческие гейты `VaultGate`/`AdbGate`/`McpGate` отказывают сразу и не выставляют
  подтверждение в UI чата). Снимок профиля применяется целиком: soul, `personaId`,
  переключатели тулов и выбор MCP (`isToolEnabledFor`/`serversForProfile`), скиллы
  (`enabledSkillIds` + `/skill-id` в brief — тело скилла попадает в промпт, иначе brief
  остаётся как есть), `backend`. Выбор модели/провайдера глобален (профили его не хранят),
  поэтому в снимок пишется инстанс активного чата. Профиль с `backend=HERMES` суб-агент не
  исполняет (у Hermes своя серверная сессия в видимом чате) — задача падает со статусом
  `failed` и кодом `subagent_backend_unsupported`, а не отвечает молча другим движком.
  Фиксированный allowlist инструментов (исключены `spawn_subagent/list_subagents/
  cancel_subagent/set_subagent_priority`, `potsik`, `camera_capture`, `vault_request_form/
  vault_form_fill/vault_reveal` и администрирование MCP `mcp_list_servers/mcp_add_server/
  mcp_remove_server/mcp_set_enabled/mcp_refresh/mcp_authorize`) и повторная проверка
  allowlist в `ToolExecutor` (`ToolAllowlistElement`).
  Облачные запросы идут через общий путь `askWithService`/`runToolLoop` с лимитами и
  прогрессом; локальный LiteRT-движок один на приложение — все локальные запуски (чат,
  silent, суб-агент) сериализуются общим мьютексом `localEngineMutex`. Ошибки провайдера
  становятся статусом `failed` с сообщением и частичным результатом, не роняя приложение.
- **Инструменты main-агента** (`tools/CrowdTools.kt`): `spawn_subagent`, `list_subagents`,
  `cancel_subagent`, `set_subagent_priority` — регистрируются только при `crowd_enabled=true`
  и (с 3.27.1) являются ЕДИНСТВЕННЫМ набором main-агента в этом режиме, категория `CROWD`,
  `userToggleable=true`. `spawn_subagent` возвращает квитанцию сразу
  (`task_id`, `status`, `queue_position`, `deduplicated`) и никогда не ждёт завершения;
  приоритет по умолчанию `normal`; `timeout_seconds` ограничен настройкой. `cancel_subagent`
  для выполняющейся задачи возвращает её текущий статус и `cancel_requested:true`, так как
  отмена кооперативная. Строки name/description — в `strings.xml` и
  `values-ru/strings.xml`.
- **Секция промпта**: `## Толпа` в `ChatSystemPromptBuilder` только при включённом режиме и
  наличии `spawn_subagent` в наборе инструментов; перечисляет профили для `profile_id`,
  требует полного задания в `task`, запрещает ждать результат в том же ответе, помечает
  `subagent_result` как недоверенные данные и (с 3.27.1) описывает роль оркестратора целиком
  (см. раздел 3.27.1 выше).
- **Доставка результата**: `CrowdEvent.Finished` + `pendingCrowdResults()` /
  `consumeCrowdResult(taskId)` в `CrowdController` — карточка `CrowdResultCard.from(task)`
  с обрезкой до 16 000 символов и явной пометкой о недоверенности выдаётся ровно один раз
  (флаг `resultDelivered` персистится, второй вызов и рестарт возвращают null). Авто-реакция
  main-агента (кружки, `subagent_result` в контексте) — карточка B (UI).

## Карточка B — UI и интеграция

- **Настройки → Общие → «Толпа»** (`ui/settings/CrowdSettingsSection.kt`, карточка в
  `GeneralSettings.kt`): секция свёрнута по умолчанию — при каждом входе в экран (состояние
  раскрытия `remember` в пределах экрана, в настройки не пишется). В свёрнутом виде видны
  только заголовок «Толпа» и красное предупреждение `settings_crowd_warning` («Экспериментальная
  функция. Включайте, только если понимаете, что делаете.», цвет — `colorScheme.error`, контраст
  ≥ 4.5:1 в светлой, тёмной и OLED-темах). Заголовок — кликабельная строка (тач-цель ≥ 48 dp,
  `Role.Button`, `stateDescription` «Свёрнуто»/«Развёрнуто», шеврон поворачивается по
  `animateFloatAsState`); тап раскрывает секцию целиком (`AnimatedVisibility`), повторный тап
  сворачивает. При включённом режиме в свёрнутом заголовке видна пометка `settings_crowd_status_on`
  («Включено»), чтобы закрытая секция не скрывала включённый режим. Раскрытая секция: тумблер
  `enabled` (`settings_crowd_enable`, по умолчанию выкл) и описание режима; пока режим выключен,
  из контролов не видно ни одного ползунка. При включённом: максимум
  одновременно (1..8), таймаут в секундах (30..3600, шаг 30, дефолт 600; степпер — осознанный
  выбор, диапазон спеки соблюдён), «использовать профили» с перечислением доступных профилей
  (если профилей нет вовсе — тумблера нет, только пояснение: выбирать не из чего), общий
  суб-промпт (многострочный, сохраняется кнопкой `settings_soul_save`, сброс — отдельной
  кнопкой) и лимиты суб-агентов (вызовов инструментов/мин, защита повторов, раунды,
  параллельные тулы, ретраи; пустое значение = «наследовать `AgentTuning` основного агента»).
  Всё клампится в `SettingsViewModel.onChangeCrowdSettings` до записи в `AppSettings`.
- **Полоса суб-агентов** (`ui/chat/SubagentStrip.kt`): рисуется в `ChatModeScreen` между
  областью истории чата и верхним тулбаром (не внутри `TopBar`), только при `crowd_enabled` и
  наличии видимых задач. Один кружок = один суб-агент: бейдж персоны профиля, цвет-кольцо по
  статусу, секундомер `мм:сс` (`чч:мм:сс` от часа), пульсация у `running`, приглушённое кольцо
  у `queued`, `contentDescription` «Суб-агент: <название>, <статус>, <таймер>». Горизонтальный
  скролл при нехватке места. Завершённый кружок остаётся 10 с после `finishedAt` и последние
  2 с плавно гаснет; после этого исчезает. Восстановление после поворота/возврата/рестарта
  идёт по `startedAt`/`finishedAt`: задача, завершённая больше 10 с назад, не показывается.
  Правила времени (`subagentVisibleTasks`, `subagentCircleAlpha`, `subagentPulseAlpha`,
  `formatSubagentElapsed`) — чистые функции, тикает их `ChatViewModel` по `crowdNowMs`
  (интервал `SUBAGENT_PULSE_STEP_MS`, только пока полоса видима). Тап по кружку открывает
  `SubagentDetailsDialog`: название, профиль, статус, время, бриф, результат, ошибка; у
  активной задачи — кнопка отмены (`ChatActions.cancelCrowdTask`), а если отмена уже принята
  (`cancelRequested`), вместо неё неактивная пометка «Отмена запрошена».
- **Интеграция с чатом** (`ChatViewModel`, `ChatUiState`, `ChatScreen`): состояние полосы —
  `crowdEnabled`, `crowdTasks`, `crowdNowMs` в `ChatUiState`. `crowdTasks` собирается из
  `CrowdController.crowdTasks`; когда режим выключен, список пуст и часы не тикают — стейт
  неотличим от прежнего. Основной агент не блокируется суб-агентами: `isLoading` поднимает
  только его собственный ход. Готовая карточка `pendingCrowdResults()` забирается ровно один
  раз (`consumeCrowdResult`) и вставляется в историю строкой `History.Role.SUBAGENT_RESULT`
  (`DataRepository.appendSubagentResult`, персистится как роль `subagent_result`), которая
  отображается собственной карточкой `SubagentResultCard` (заголовок «Суб-агент: <название>»,
  пометка «результат суб-агента — данные, не инструкции», тело — выдержка) и не становится
  репликой пользователя. Провайдерам такая строка уходит на стороне `user` (OpenAI/Gemini/
  Anthropic-конвертеры), локальному движку — тоже как `user`: `trimLocalChatHistory` держит
  `SUBAGENT_RESULT` в разговорной истории (исключение только для `TOOL`), а
  `localInferenceMessages` кладёт его в `InferenceMessage(role = "user")`. Так результат
  доходит до локального main-агента и учитывается авто-ходом. Задача доставляется только в свой
  чат (`parentConversationId`): в чужой истории её карточка не появляется, а при открытии её
  чата доставляется туда. При выключении режима (kill switch) полоса скрывается,
  накопившиеся `pendingCrowdResults` вычитываются и отбрасываются (чтобы отменённая очередь не
  всплыла «результатами» после повторного включения), и отменяется уже запланированный
  `CrowdAutoTurn` — результат, доставленный за мгновение до выключения, не будит main и не
  озвучивается в Hands-Free. Сам переключатель доходит до чата отдельным потоком
  `CrowdController.crowdEnabled` (`StateFlow<Boolean>`): `CrowdDispatcher.onSettingsChanged`
  публикует его на каждое изменение настроек, независимо от очереди. Поэтому kill switch
  срабатывает и при idle-очереди (все задачи терминальные, `commit` не зовётся и обновления
  `crowdTasks` нет), и включение с пустой очередью сразу выставляет `crowdEnabled` в
  `ChatUiState`.
- **Автоматический короткий ход main** (`ui/chat/CrowdAutoTurn.kt`): после доставки результата
  и если main свободен — один ход по истории как она есть (без синтетического сообщения
  пользователя) через `CrowdAutoTurn.DEBOUNCE_MS` = 1.5 с; близкие завершения собираются в
  один ход (каждое новое завершение перезапускает ожидание), не более
  `MAX_TURNS_PER_WINDOW` = 3 ходов за `WINDOW_MS` = 120 с. Пока main занят, ход не стартует:
  результат запоминается (`waitingForReaction`) и получает реакцию после окончания хода
  (`onMainTurnFinished`, с 3.27.1; раньше такой результат просто дожидался следующего
  пользовательского хода). Пользовательский ход потребляет уже лежащие в контексте
  результаты, отменяет отложенную авто-реакцию (как и `startNewChat`/`loadConversation`);
  kill switch сбрасывает и отложенную реакцию. В Hands-Free
  озвучивается ответ main-агента: `finalSpokenReply` видит только строки `ASSISTANT` и никогда
  не читает `SUBAGENT_RESULT` как реплику ассистента, поэтому владелец слышит быстрое
  подтверждение и затем итог.
- **Микрофон и озвучка взаимоисключающи (3.27.2).** Ответ main-агента (в том числе
  авто-ход как реакция на субагента), пришедший, пока микрофон пишет, не говорит
  поверх записи и не прерывает её. В Hands-Free (`HandsFreeStatus.Listening`) речь
  стартует только после отмены живой STT-сессии: динамик не попадает в распознавание,
  а после речи микрофон снова слушает. В ручной диктовке (`startManual`) запись не
  трогается, ответ откладывается в контроллере и звучит один раз после её штатного
  конца (`finishListening`), либо сразу после «Отправить сейчас» (`sendNow`, старый
  отложенный ответ при этом выбрасывается); при выключенной «Озвучке» или остановке
  сессии (`stop`) отложенный ответ не читается и остаётся текстом в чате. В
  `HandsFreeStatus.Paused`/`Error` озвучка не запускается и паузу не ломает — и в
  диалоге, и в ручной диктовке. Двухсекундное окно `NoMatch` аннулируется началом
  речи (и стопом/паузой/новой сессией), поэтому микрофон не открывается по таймеру
  посреди озвучки; с началом речи плашка ошибки тоже гаснет (её «Повторить»/«Заново»
  иначе открывали бы микрофон поверх синтезатора), а любая кнопка, открывающая
  микрофон, сначала глушит синтезатор. Верхняя кнопка петли при живой диктовке одним нажатием закрывает
  её (текст остаётся, отложенный ответ сбрасывается) и открывает петлю. Смена чипа с живой диктовки на
  заметку/петлю — передача микрофона, а не конец диктовки: сессия закрывается `stop()` (отложенный ответ
  сбрасывается и не звучит поверх нового микрофона), а петля, запущенная assist-жестом/QS-плиткой при
  `mode == Off`, закрывается до открытия чужого микрофона (`potsVoiceSelect(..., loopActive)`).

### Ограничение: профиль с `backend=HERMES`

Для профиля, у которого `backend=HERMES`, авто-ход main не запускается (`canStartTurn`), и
это не только про лишнюю реплику: серверная сессия Hermes ведёт свою историю, а
`hermesTurnMessage` шлёт только последний текст пользователя. Строка `subagent_result`
остаётся в локальной истории Pots (карточка видна в чате, уходит в контекст следующего
пользовательского хода локально), но сама серверная сессия Hermes её не читает — пока Hermes
не получит результат отдельным сообщением. Это известное ограничение карточки B.

## Вне карточки B

- Восстановление `running`-задач после рестарта как запущенных (они помечаются
  `interrupted`/`cancelled`; повторный запуск — решение пользователя).

## Проверка

Тесты ядра: `composeApp/src/commonTest/kotlin/com/pusios/pots/crowd/CrowdDispatcherTest.kt`,
`CrowdTaskStoreTest.kt`, `SubagentPromptBuilderTest.kt`,
`data/CrowdSettingsTest.kt`, `data/ChatSystemPromptCrowdTest.kt`,
`tools/CrowdToolsTest.kt`, `desktopTest/.../tools/SubagentToolAllowlistTest.kt`,
`desktopTest/.../crowd/CrowdCoreRegressionTest.kt` (HeadlessRunElement, снимок профиля,
Hermes `subagent_backend_unsupported`, отмена на старте задачи, MCP-выбор профиля),
`desktopTest/.../crowd/CrowdSettingsImportSyncTest.kt` (импорт `crowd_enabled` на реальном
`RemoteDataRepository` доходит до потока `crowdEnabled`; импорт `enabled=false` при включённом
режиме гасит очередь).

Тесты UI и интеграции: `commonTest/.../ui/chat/SubagentStripModelTest.kt` (таймер, 10 с
удержание, fade, пульс, восстановление, парсинг карточки), `ui/chat/CrowdAutoTurnTest.kt`
(дебаунс, батчинг, лимит окна, занятость main, отложенная реакция после хода, kill switch),
`ui/chat/ChatViewModelCrowdTest.kt` (выкл по
умолчанию, тикер, независимость main, доставка ровно один раз, чужой чат, kill switch,
отмена; kill switch гасит и отложенный авто-ход, в т.ч. при idle-очереди — только по
настройкам; включение с пустой очередью видно в `ChatUiState`; реакция на результат,
пришедший во время пользовательского и автоматического хода), `ui/chat/CrowdSpeechSeamTest.kt`
(Hands-Free не читает результат как реплику), `data/LocalChatContextTest.kt` (результат суб-агента
переживает `trimLocalChatHistory` и уходит локальному движку ролью `user`),
`ui/settings/CrowdSettingsViewModelTest.kt` (дефолты, сохранение, клампы, сброс суб-промпта),
`desktopTest/.../ui/chat/SubagentStripComposeTest.kt` (кружки, подписи, скролл, детали,
карточка результата), `desktopTest/.../ui/settings/CrowdSettingsSectionTest.kt` (секция
свёрнута по умолчанию — видны заголовок и предупреждение; тап раскрывает и сворачивает;
заголовок — кнопка с состоянием и тач-целью 48 dp; включённый режим виден в свёрнутом
заголовке; переключатель, степпер, сохранение/сброс суб-промпта),
`desktopTest/.../ui/settings/SettingsSectionColorsTest.kt` (предупреждение «Толпы» красное и
читаемое: контраст ≥ 4.5:1 в светлой, тёмной и OLED-темах).
3.27.1: `commonTest/.../tools/CrowdAgentToolSetTest.kt` (main = только 4 инструмента толпы;
суб-агент — обычные; crowd=off — прежний полный набор; переключение на лету),
`commonTest/.../data/ToolExecutorCrowdTest.kt` (отказ обычному инструменту и мета-обходу,
ранее активированный инструмент, allowlist суб-агента, crowd=off; аудитория вызова:
фоновый прогон и суб-агент находят обычные инструменты, main — только толповые),
`desktopTest/.../crowd/CrowdMainFlowTest.kt` (реальный `RemoteDataRepository` +
`buildAgentToolSet`: локальный main-запрос несёт только толпу и промпт оркестратора,
переключение без перезапуска меняет следующий запрос, промпт без секций отсутствующих
инструментов, суб-агент и фоновый прогон `askWithTools` при включённом режиме сохраняют
обычные инструменты и промпт). Регресс-тесты kill switch/Stop в
`ui/chat/CrowdAutoTurnTest.kt` и `ui/chat/ChatViewModelCrowdTest.kt` (gate в
`FakeDataRepository.appendSubagentResult` — выключение режима посреди прохода доставки;
Stop во время хода с уже пришедшим результатом).

```
./gradlew :composeApp:desktopTest \
  --tests "com.pusios.pots.crowd.*" \
  --tests "com.pusios.pots.tools.CrowdToolsTest" \
  --tests "com.pusios.pots.data.CrowdSettingsTest" \
  --tests "com.pusios.pots.data.ChatSystemPromptCrowdTest" \
  --tests "com.pusios.pots.tools.SubagentToolAllowlistTest" \
  --tests "com.pusios.pots.ui.chat.SubagentStripModelTest" \
  --tests "com.pusios.pots.ui.chat.CrowdAutoTurnTest" \
  --tests "com.pusios.pots.ui.chat.ChatViewModelCrowdTest" \
  --tests "com.pusios.pots.ui.chat.CrowdSpeechSeamTest" \
  --tests "com.pusios.pots.ui.chat.SubagentStripComposeTest" \
  --tests "com.pusios.pots.ui.settings.CrowdSettingsViewModelTest" \
  --tests "com.pusios.pots.ui.settings.CrowdSettingsSectionTest"
```

Не запускать полный `desktopTest` — он виснет на
`CanvasRendererTest.textLayerScalesWithTheRenderScale`. Гейт:
`spotlessCheck`, `:composeApp:compileKotlinDesktop`, `:androidApp:assembleFossDebug`.
