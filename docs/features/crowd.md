# Толпа (Crowd) — асинхронные суб-агенты

Режим Pots 3.27: основной агент остаётся быстрым диспетчером, а сложные или длительные
задачи поручает асинхронным суб-агентам. Всё выключено по умолчанию; при `crowd_enabled=false`
чат, агент и Hands-Free ведут себя точно как раньше — ни новых инструментов, ни секций в
промпте, ни изменений UI-настроек (кроме самой секции «Толпа» в настройках).

## Что реализовано в карточке A (ядро)

- **Настройки** (`CrowdSettings`, ключи `crowd_*`, `data/AppSettingsCrowd.kt`):
  `enabled` (false), `maxConcurrent` (2, 1..8), `subPrompt` (дефолт + сброс), `useProfiles`,
  `timeoutSeconds` (600, 30..3600), `maxQueue` (50), переопределения лимитов
  (`toolCallsPerMinute`, `maxRepeatedToolCalls`, `maxToolIterations`, `maxParallelToolCalls`,
  `maxApiRetries` — null означает «наследовать `AgentTuning`»). Все числа клампятся при
  сохранении и чтении. Секция `ImportSection.CROWD` включена в экспорт/импорт настроек:
  экспортируется только при включённом режиме, импорт не трогает настройки, если ключей
  `crowd_*` в файле нет.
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
  `cancel_subagent`, `set_subagent_priority` — регистрируются только при `crowd_enabled=true`,
  категория `CROWD`, `userToggleable=true`. `spawn_subagent` возвращает квитанцию сразу
  (`task_id`, `status`, `queue_position`, `deduplicated`) и никогда не ждёт завершения;
  приоритет по умолчанию `normal`; `timeout_seconds` ограничен настройкой. `cancel_subagent`
  для выполняющейся задачи возвращает её текущий статус и `cancel_requested:true`, так как
  отмена кооперативная. Строки name/description — в `strings.xml` и
  `values-ru/strings.xml`.
- **Секция промпта**: `## Толпа` в `ChatSystemPromptBuilder` только при включённом режиме и
  наличии `spawn_subagent` в наборе инструментов; перечисляет профили для `profile_id`,
  требует полного задания в `task`, запрещает ждать результат в том же ответе и помечает
  `subagent_result` как недоверенные данные.
- **Доставка результата**: `CrowdEvent.Finished` + `pendingCrowdResults()` /
  `consumeCrowdResult(taskId)` в `CrowdController` — карточка `CrowdResultCard.from(task)`
  с обрезкой до 16 000 символов и явной пометкой о недоверенности выдаётся ровно один раз
  (флаг `resultDelivered` персистится, второй вызов и рестарт возвращают null). Авто-реакция
  main-агента (кружки, `subagent_result` в контексте) — карточка B (UI).

## Чего в карточке A нет

- UI-секция «Толпа» в Настройках → Общие, кружки у чата, авто-вставка `subagent_result` в
  контекст main-агента — карточка B.
- Восстановление `running`-задач после рестарта как запущенных (они помечаются
  `interrupted`/`cancelled`; повторный запуск — решение пользователя/UI).

## Проверка

Тесты: `composeApp/src/commonTest/kotlin/com/pusios/pots/crowd/CrowdDispatcherTest.kt`,
`CrowdTaskStoreTest.kt`, `SubagentPromptBuilderTest.kt`,
`data/CrowdSettingsTest.kt`, `data/ChatSystemPromptCrowdTest.kt`,
`tools/CrowdToolsTest.kt`, `desktopTest/.../tools/SubagentToolAllowlistTest.kt`,
`desktopTest/.../crowd/CrowdCoreRegressionTest.kt` (HeadlessRunElement, снимок профиля,
Hermes `subagent_backend_unsupported`, отмена на старте задачи, MCP-выбор профиля).
Запуск без полного `desktopTest`:

```
./gradlew :composeApp:desktopTest \
  --tests "com.pusios.pots.crowd.*" \
  --tests "com.pusios.pots.tools.CrowdToolsTest" \
  --tests "com.pusios.pots.data.CrowdSettingsTest" \
  --tests "com.pusios.pots.data.ChatSystemPromptCrowdTest" \
  --tests "com.pusios.pots.tools.SubagentToolAllowlistTest"
```

Гейт: `spotlessCheck`, `:composeApp:compileKotlinDesktop`, `:androidApp:assembleFossDebug`.
