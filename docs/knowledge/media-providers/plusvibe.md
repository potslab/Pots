---
okf_version: "0.2"
providers: [plusvibe]
last_verified: 2026-12-25
base_urls: [https://plusvibeapi.ru, https://gw.plusvibeapi.ru]
---

# PlusVibeAPI — медиа-контракт (snapshot)

Источник правды по ценам — `GET https://plusvibeapi.ru/api/media-catalog` (публичный, без ключа). Локальный runtime-парсер — `composeApp/src/commonMain/kotlin/com/pusios/pots/media/PlusVibeMediaProvider.kt`. Документация поставщика: https://plusvibeapi.ru/docs/.

## Base URLs

| Роль | Base |
|---|---|
| Основной | `https://plusvibeapi.ru` |
| Резерв (chat уже сконфигурирован так) | `https://gw.plusvibeapi.ru` |

Chat-сервис `plusvibe` / `plusvibe-reserve` уже существует (`Service.PlusVibe`, `Service.PlusVibeReserve`). Медиа использует **тот же API-ключ** (`sk-pv-…`, `Authorization: Bearer` или `x-api-key`). Отдельного медиа-ключа нет.

## Endpoints

### Catalog — список моделей и цен

`GET /api/media-catalog` — публичный, без авторизации. Использовать для витрины, расчётов и выбора модели до регистрации.

Ответ (`pricesAreEstimate`, `videoDisabled`, `models[]`):

| Поле `models[]` | Тип | Смысл |
|---|---|---|
| `model` | string | Публичный id для `model` в `POST /api/media/generate` |
| `kind` | string | `image` \| `video` \| `audio` \| `music` \| `3d` |
| `unit` | string | Единица тарификации («за изображение», «за секунду», «за ролик») |
| `note` | string | Краткое описание |
| `inputTypes` | string[] | Допустимые типы входа |
| `fromRub` (legacy `params`) | number? | Минимальная цена «от»; точна при `priceStatus=exact` |
| `priceStatus` | string | `exact` \| `estimate` \| `unavailable` |
| `priceUnavailable` | bool | true — маршрут нельзя вызвать (503) |
| `variants[]` | object[] | Маршруты `addressAs` (`gpt-image-2:network`, `flux-2:flow`) с `priceRub`, `priceStatus`, `priceUnavailable` |
| `params[]` / `axes[]` / `inputSchema` | object | Схема `opts` для валидации клиента |
| `tiers[]` | object[] | Ступени цены: `{label, priceRub, when: {optKey: optValue \| [optValue, …]}}`. Значение условия — одна опция или массив («любая из», живое с 2026-11-14); ступень применяется, когда все условия совпали с выбранными `opts` |
| `generationAvailable` / `displayOnly` | bool | Служебные флаги; `displayOnly` — справочная модель без dispatch |

Таблица цен для реселлеров: `GET /api/media/price-table?model=<id>` (публично): `opts`, `price`, `unitPrice`, `priceScope` (`job_total` \| `unit_rate`), `jobTotalStatus`, `requiredInputs`. При `priceScope=unit_rate` поле `price=null`, тариф в `unitPrice`.

Точная котировка только через `POST /api/media/price` с реальным входом (особенно при `jobTotalStatus=metered` / `input_dependent`).

### Async generation — основной путь (изображения + видео)

`POST /api/media/generate` → `202 { ok:true, jobId, status:"processing" }`.
`GET /api/media/jobs/{id}` → опрос до `success` \| `fail` (`submitting` — нетерминальный, `media_submission_uncertain`, не создавать дубль).

Тело создания (strict-контракт, top-level только):

```
model (обяз, публичный id или base:alias)
prompt (обяз. если требует операция модели; для STT/аватара — пустая строка)
opts — внутри параметры модели (aspect_ratio, duration, resolution, image_url, …)
strict: bool — 422 strict_validation_failed до расчёта цены
quote_id — mq_… из /api/media/price (опционально; job запускается только по этой цене)
max_price_rub — потолок ₽; выше → 422 media_max_price_exceeded
webhook_url — публичный https для подписанного уведомления (не использовать из мобильного клиента)
```

Заголовки: `Authorization: Bearer sk-pv-…`, опционально `Idempotency-Key` (1–255 ASCII, 24 ч; повтор с тем же ключом+телом → тот же jobId; другое тело → 422; одновременная отправка → 409 + `Retry-After: 5`), `x-pv-cost: 1` — стоимость в final usage-событии.

Ответы создания: `202` принята; `400` невалидный JSON/тело; `401` ключ; `402` нет средств (admission); `422` неизвестная модель / невалидные opts / `ok:false` от facade / `media_max_price_exceeded`; `502` `media_submit_failed` (upstream недоступен, повтор с backoff); `503` `priceUnavailable` / routing guard / `VIDEO_DISABLED` (чениить модель или позже). Списание только при `success`, ровно по котировке если она была.

### Sync image shortcut (только изображения, без референсов)

`POST /v1/images/generations` — OpenAI Images API, синхронная до 300 с (клиентский таймаут ≥ 300 с). Тело: `model`, `prompt`, `n=1` только, `size` как пропорция (`1024x1024`→1:1, `1792x1024`→16:9, `1024x1792`→9:16, `1536x1024`→3:2, `1024x1536`→2:3; нет пропорции → 400 с перечнем), `quality` (только если есть в каталоге), `response_format: url|b64_json` (по умолчанию `url`, до 20 МБ). Неизвестные поля (`background`, `style`, `output_format`, …) → 400 по имени. Модели, которым нужно исходное изображение, здесь не работают — использовать async путь. Ответ `{ created, data:[{url}] }` + `x-pv-cost-rub`, `x-pv-media-job-id`. `504 cause=image_generation_timeout` — задача живёт, забирать по `GET /api/media/jobs/{id}`; история: `GET /v1/images/generations?limit=` (до 100). `410 media_result_expired` через 5 дней.

`POST /v1/images/edits` — multipart `image` / `image[]` или JSON `images:[{image_url}]`, тот же ответ/цена/ожидание. `mask` → 400 `unsupported_parameter`, модель без приёма исходника → `model_cannot_edit`. `POST /v1/images/edits` синхронно есть; видео синхронно нет (`/v1/video/generations`, `/v1/videos` → 410 `media_endpoint_retired` до авторизации).

### Price quote

`POST /api/media/price` — то же тело, что `generate`; ответ `{ ok:true, priceRub, quoteId:"mq_…", expiresAt }`. Передавать тот же `quote_id` + `max_price_rub ≥ quote` в `generate`. Невалидный ceiling → 400 `invalid_max_price_rub`; quote выше ceiling → 422; недостаток средств под ceiling → 402 `media_max_price_unfunded`. Цены на сайте — ориентировочные; точная сумма в `x-pv-cost-rub` каждого принятого ответа.

### Jobs poll

`GET /api/media/jobs/{id}`:

```
status: submitting | processing | success | fail
resultUrls: string[] — подписанные /api/media/file/{id}/{idx}?sig=… (без ключа) или https://plusvibeapi.ru/media/r/…
resultText: string — для STT (resultUrls пуст)
priceRub: number — итог списания (0 при fail)
resultsExpireAt: ISO — 5 дней после completion; потом 410 media_result_expired
errorCode / failMsg / failure{ code, advice, definitive, charged }
stage: generating | completed | failed | submission_unknown
```

`resultUrls` может содержать несколько файлов: Suno возвращает до двух треков (`GET /api/model-capabilities/suno` → `operations[0].outputContract.maxResults = 2`), а `source_track` у `suno-wav`, `suno-music-video` и других моделей — это номер дорожки в результате (индекс `resultUrls`: 0, 1, …). Приложение должно скачивать все URL из `resultUrls`, а не только первый.

Идемпотентность и двойные списания (Pots, 2026-11-12): каждый повтор создания обязан переиспользовать тот же `Idempotency-Key` и то же тело (тот же `quote_id`/`max_price_rub`). Новый ключ на каждый повтор — причина двойных списаний. При таймауте создания задача может уже существовать: не отправлять заново, а опрашивать тот же `jobId` (статус `submitting`, `failure.advice: reconcile_first`). В приложении `localId` (UUID) первого запроса служит ключом; задача, которая уже списана или завершилась, при «повторить» получает новый ключ.

Рекомендуемый polling: 3–5 с с экспоненциальной задержкой до 30 с. При `submission_outcome_unknown` (`stage: submission_unknown`, `errorCode: media_submission_uncertain`, `failure.advice: reconcile_first`) — опрашивать тот же jobId, не создавать дубль; за ~10–15 мин закрывается как `fail` (`media_submission_not_started`, без списания) — создавать новую задачу. `fail` с `definitive:true, advice:retry_later` — можно новую задачу после backoff; `fix_input` — чинить вход; `choose_other_route` — другую модель.

### Result file

`GET /api/media/file/{id}/{idx}` — подписанный прокси (HMAC `sig` в query). Открывается без ключа (`<img>`/`<video>`). `download=1` — как вложение (`.glb` для 3D). Поддерживает Range (перемотка). Провайдер скрыт, upstream-адрес клиент не видит. Результат живёт 5 дней; постоянный адрес `https://plusvibeapi.ru/media/r/…` после копирования в хранилище поставщика.

## opts — часто используемые параметры

| Параметр | Тип | Смысл |
|---|---|---|
| `aspect_ratio` | string | 1:1, 16:9, 9:16, 4:3, 3:4 |
| `duration` | string/number | Длительность видео, сек (5, 10, 15) |
| `resolution` | string | 480p, 720p, 1080p, 4K |
| `image_url` / `first_frame_url` / `last_frame_url` / `reference_image` | string URL | Публичные `https://` адреса, скачивает провайдер |
| `negative_prompt` | string | Что исключить (qwen-image, wan-2-7) |
| `guidance` / `seed` / `stability` | number | Guidance scale / seed / стабильность 0–1 |
| `camera` | string | Движение камеры (`pan left`) |
| `mode` | string | Маршрут **per-model**, значения у каждой модели свои (снимок 2026-11-17: 38 моделей объявляют `mode`, 22 из них без `image-to-image`; `nano-banana`/`nano-banana-pro` — `[text-to-image, edit]`; `kling-v3.0` — `[std, pro, 4K]`). Чужое значение → 422. Для **изображений и 3D** Pots отправляет только значение, объявленное самой моделью и принадлежащее её семейству (`image-to-image`, `image-to-3d`), плюс `edit` как image-маршрут — только если модель его объявляет И каталог документирует `edit` с обязательным image-входом (`requiredInputs.operations[]` с `when.mode="edit"` и `anyOf` из `opts.image_url`/`opts.image_file_id`/`opts.image_base64`; так ходят nano-banana, nano-banana-pro, ideogram-v3, ideogram-character). Глобальным синонимом `edit` не является и в video/3d не применяется. С 3.24.2 у **video**-моделей маршрут выбирается автоматически по `requiredInputs.operations[]` (см. «Видео + референс»); legacy `modeForReferences()` для видео больше не добавляет `mode` (у `kling-v3.0` `mode` std/pro/4K — качество, у `wan-3-0-prime` рабочая ось — `input`, у `wan-2-7` — `mode`). Если у image/3d-модели нет ни маршрута своего семейства, ни квалифицированного `edit` — ключ `mode` не отправляется, действует default провайдера. Проверка на живом generate не выполнялась (требует платного запроса) |

Неизвестный параметр игнорируется (в `strict` — 422). Машиночитаемый контракт: `GET /api/model-capabilities` / `GET /api/model-capabilities/{model}` и `GET /v1/model-capabilities/{model}` (`operations[].requestJsonSchema`).

## Свои файлы: base64 / Files API

Поля с URL принимают только публичные `https://`; `data:…;base64` в таком поле → 400. Свой файл — в парное `*_base64` поле (`image_base64` заменяет `image_url`, `input_base64[]` заменяет `input_urls` — до 16 файлов, `video_base64` заменяет `video_url`, `audio_base64`, `mask_base64`); значение — полная строка `data:<mime>;base64,…`. Документированных `first_frame_base64`, `last_frame_base64`, `reference_image_base64` нет — для них только Files API.

Files API (документирован в `https://plusvibeapi.ru/docs/files`, отсутствует в openapi):

* `POST https://plusvibeapi.ru/v1/files`, `Authorization: Bearer <ключ>`, `multipart/form-data`: `purpose=user_data`, `file` (≤ 99 614 720 байт ≈ 95 MiB, иначе 413). Ответ содержит opaque id вида `file-pv-…`; файл хранится 7 дней и привязан к аккаунту.
* `GET /v1/files/{id}`, `GET /v1/files/{id}/content`, `DELETE /v1/files/{id}`.
* Ответ разбирается устойчиво: `id` / `file_id` / `file.id`; пусто → `MediaException.Unknown("Files API returned no file id")`.
* Поля-id по докам: `image_file_id` вместо `image_url`; `first_frame_file_id`/`last_frame_file_id` вместо `first_frame_url`/`last_frame_url`; `input_file_ids` добавляются к `input_urls`; `reference_image_file_ids`/`reference_video_file_ids`/`reference_audio_file_ids` — к `reference_*_urls`; `video_file_id` вместо `video_url`.
* Кэш Pots: `mime + ":" + sha256(bytes)` → file id; общий для quote и submit и повторных запросов, под `Mutex`; ошибки не кэшируются. В лог идут размер, mime и id — без base64 и ключей.

## Видео + референс (снимок каталога 2026-12-25)

Живой снимок: `docs/design/media-expansion/pots-media-catalog-live-2026-12-25.json` (243 модели: 68 image, 99 video, 56 audio, 13 music, 7 3д; sha256 `4aec6781405387afbd5cafdfad466e93816ebea5e5399321c0d3ad30ecae3c59`). Из 99 video-моделей у 47 операции в `requiredInputs.operations[]` несут ось маршрута в `when`; у 52 все операции имеют `when: {}` (`veo-3.1`, `pika`, `wan-2-7-image`, avatar/lipsync/upscale и др.) — у `veo-3.1` ось `generationType` объявлена только в `params[]`, а у остальных одна операция без маршрутной оси и поля берутся по `params`/`availableWhen`:

* `operations[]`: `{id, when: {axis: value}, allOf, anyOf, exactlyOneOf}` — `when` выбирает маршрут (`input=image-to-video`, `mode=reference-to-video`, `version=1.0 + input=image-to-video`).
* `params[]`: `key, options, default, availableWhen: {axis: value | [values]}, maxItems`. `availableWhen` проверяется по эффективным opts: значение из запроса, иначе `default` параметра; неизвестное значение при заданном условии = поле недоступно. `anyOf` операции — группы обязательных входов (все группы, в каждой хотя бы одно поле); поля, названные в `anyOf` любой операции, «принадлежат» маршруту: под другой операцией недоступны. Если все группы `anyOf` выбранной операции не покрыты референсами и `opts`, планировщик отказывает `BadRequest` с именем недостающего входа (`ltx-2.5-audio-to-video` → `audio_url`, `kling-v4-edit` без видео → `video_url`). Поля, не заявленные ни в одной операции (`reference_image_urls` у `kling-v4-edit` рядом с обязательным `video_url`), считаются дополнительными и доступны по `params`+`availableWhen`.
* Ось маршрута ищется среди select-параметров, значения которых похожи на видео-маршруты; приоритет `input` → `mode` → `generationType` → остальные. Оси качества и служебные переключатели маршрутом не считаются: `mode` std/pro/4K (`kling-v3.0`), speed/cost/quality (`p-video-2-pro`), normal/fun/spicy (`grok-imagine-video`), `version`, `tier`, `omni_reference_task_type`, `video_mode`. Если у модели одновременно legacy `mode` и `input` (`wan-3-0-prime`) — выбирается `input`, `mode` не трогается.
* `veo-3.1`: единственная операция с `when: {}`, ось `generationType` объявлена только в `params[]` (`TEXT_2_VIDEO` по умолчанию, `FIRST_AND_LAST_FRAMES_2_VIDEO` — 1–2 изображения, `REFERENCE_2_VIDEO` — 1–3). Поле только `imageUrls` (массив, публичные https URL; локальный файл/base64/file_id отклоняются `BadRequest` до загрузки). Поэтому axis-detector дополнительно смотрит на select-параметры с route-значениями, даже если их нет в `operations[].when`.
* Поля берутся по `params` + `availableWhen` + принадлежности операции (`anyOf`); если у video-модели нет `operations` (дрейф каталога) — остаётся legacy-маппинг.

Правила автопереключения (реализация — `VideoReferences.kt`, `planVideoReferences`):

* 1 изображение → `image-to-video` (или `keyframe-to-video` у `kling-v4`), затем `reference-to-video`, `FIRST_AND_LAST_FRAMES_2_VIDEO`, `REFERENCE_2_VIDEO`; при 2 изображениях — одиночный primary (`image_url` → `first_frame_url` → `reference_image`) + второй кадр (`last_frame_url` → `end_image_url`), иначе plural с ёмкостью ≥ 2; при 3+ — только plural с ёмкостью ≥ n (`input_urls` → `image_urls` → `reference_image_urls`) и приоритет `reference-to-video`.
* Изображения + видео → только `reference-to-video` (если у модели нет такого маршрута или он не принимает оба входа, например `happyhorse`, — `BadRequest`); только видео → `reference-to-video`, иначе маршрут с `video_url` (`video-edit`/`edit`/`extend`). `extend` — полноценный видео-маршрут (`flux-3`, `pixverse-v6`: `video_url`/`video_file_id`).
* Reference-стиль (маршрут `reference-to-video`/`REFERENCE_2_VIDEO` или id операции содержит `reference-to-video`, например `p-video-2-pro-reference`) → для изображений предпочитается `reference_image_urls` (ёмкость `maxItems`, дефолт 16), иначе запасные поля маршрута: одиночные `image_url`/`first_frame_url`/`reference_image` или plural (`image_urls`, `input_urls`) — так `gemini-omni-flash-1-1-flow` получает `image_urls` + `reference_video_urls`, а `wan-2-7` с изображением+видео на `reference-to-video` — `image_base64` + `video_file_id`.
* Видео-edit модели без маршрутной оси (`kling-v4-edit`, `kling-v4-flash-edit`, `kling-v3-omni-transformation`, `p-video-edit`): видео идёт в обязательный `video_url`/`video_file_id`, изображение — в дополнительное поле (`reference_image_urls` при наличии, иначе `image_url`/`input_urls`). Одно изображение без видео отклоняется с текстом про требуемый `video_url`.
* Явный пользовательский выбор оси в `opts` не переопределяется: поля планируются под него, а если он не вмещает референсы — `BadRequest` с понятным текстом. Без явного выбора ось добавляется в `opts` (для видео legacy `modeForReferences()` не используется). Недопустимое число референсов (`grok-imagine-video` 1.0, `kling-v2.6`, `wan-2-5`, `vidu-q3`, `happyhorse-1.1` и т.п.) → `BadRequest` до платного вызова.
* Ёмкости по умолчанию при `maxItems = null`: 16 для `input_urls`/`reference_image_urls`, 10 для `image_urls`, 3 для `imageUrls` (2 на маршруте `FIRST_AND_LAST_FRAMES_2_VIDEO`), 1 для одиночных полей.
* `maxItems` не переполняется; один одиночный ключ никогда не получает два значения; массивные поля накапливаются в порядке референсов.

| Выбранное поле | Публичный https URL | Локальный файл / data URI |
|---|---|---|
| `image_url` | `image_url` (string) | `image_base64` (data URI, string; лимит 8 МиБ и сжатие) |
| `first_frame_url` | `first_frame_url` | upload → `first_frame_file_id` |
| `last_frame_url` | `last_frame_url` | upload → `last_frame_file_id` |
| `end_image_url` | `end_image_url` | UNSUPPORTED (`BadRequest`, только https) |
| `reference_image` | `reference_image` | UNSUPPORTED |
| `input_urls` | `input_urls` (array) | `input_base64` (array data URI) |
| `reference_image_urls` | `reference_image_urls` (array) | upload → `reference_image_file_ids` (array) |
| `image_urls` | `image_urls` (array) | upload → `input_file_ids` (array) |
| `imageUrls` | `imageUrls` (array) | UNSUPPORTED (veo: только публичные https) |
| `video_url` | `video_url` | upload → `video_file_id` |
| `reference_video_urls` | `reference_video_urls` (array) | upload → `reference_video_file_ids` (array) |

Особенности моделей снимка (правила общие, не список id): `kling-v4`/`kling-v4-flash` — `input` (`keyframe-to-video`: `image_url`, `keyframe_urls` до 8, `last_frame_url`; `reference-to-video`: `reference_image_urls` до 10, `reference_video_urls` до 5); `minimax-h3*` — `input` (`image-to-video`: `first_frame_url`+`last_frame_url`; `reference-to-video`: до 9 изображений/3 видео); `seedance-2.0/2.5/2.6/mini` — `input`, `image_url`/`last_frame_url`/`input_urls` до 16–30/`video_url`/`reference_video_urls`; `wan-2-7` — `mode` (`image-to-video`, `edit` — видео-вход, `reference-to-video` — принимает `image_url`/`video_url` в одной группе `anyOf`); `pixverse-v6` — `mode` (`image-to-video`: `image_url`, `input_urls` до 2; `extend`: `video_url`; `reference-to-video` объявляет массив объектов `image_references` до 7 — планировщик это поле не формирует, поэтому 3+ изображений у `pixverse-v6` → `BadRequest` до платного вызова); `pixverse-v7` — `mode` (`image-to-video`: `image_url`, `input_urls` до 1; `reference-to-video`: `reference_image_urls` до 30); `grok-imagine-video` — `version` 1.0/1.5 × `input`, `mode` normal/fun/spicy не маршрут; `p-video-2-pro-reference` — одна операция reference, `reference_image_urls` до 9 + `first_frame_url`/`last_frame_url`, `mode` speed/cost — качество; `happyhorse`/`flux-3`/`vidu-q3/q4`/`heygen-video-1`/`magi-2`/`gemini-omni-flash-1-2` — через `input`/`mode` и `reference_image_urls`/`input_urls`/`image_urls`; `kling-v3.0` — `mode` std/pro/4K только качество, `image_url`+`last_frame_url` доступны без переключения; `happywan`, `p-video-2`, `luma-ray-3-2` — одна операция, поля по `params`/`availableWhen`; модели с обязательным вторым входом (`kling-ai-avatar`, `ltx-2.5-audio-to-video`, avatar/lipsync — `audio_url` в `anyOf`) требуют этот вход в `opts`, иначе `BadRequest` с именем поля.

Проверка: **живой платный `generate` не выполнялся** (требует ключа и денег). Покрытие — unit-тесты на снимке каталога 2026-12-25 (`VideoReferenceMappingTest`) и MockEngine-тесты Files API/quote/submit (`VideoReferenceUploadTest`); старые тесты image-пути и провайдеров зелёные.

## STT / TTS / pipeline (вне скоупа v1, но тот же эндпоинт)

* STT: `model` = STT-модель (`whisper-large-v3-turbo` 0,02 ₽/мин, `nemotron-asr-multilingual`, `whisper-large-v3` 0,06 ₽/мин, `universal-2` 0,35 ₽/мин, `speech-to-text` 1 ₽/мин), `prompt:""`, `opts.audio_url` (или `audio_base64`), файл ≤ 25 МБ, `mp3/wav/m4a/flac/ogg/webm`. Готовый текст — `resultText`; итог по фактической длине.
* Pipeline фото → озвучка → говорящий аватар: `elevenlabs-v4-tts` (1–5000 символов; `voice` Rachel/Aria/Roger/Sarah/Laura/Charlie/George/Callum/River/Liam/Charlotte/Alice/Matilda/Will/Jessica/Eric/Chris/Brian/Daniel/Lily/Bill или `voice_id`; `language_code` auto/ru/en/…; `output_format` mp3/mp3_hq/opus) → `kling-ai-avatar` (`tier` std 720p/pro 1080p, `image_url`+`audio_url` обяз., до 5 мин) или `omnihuman-v2` (аудио 4 с–5 мин). Сначала `POST /api/media/price`, затем `generate` с тем же `quote_id`.

## Клонирование голоса (не v1)

`POST /api/media/voices` (`name`, `consent:true`, `engine`, `audio_url|audio_base64` или `samples[]`, только `elevenlabs`), `GET /api/media/voices`, `POST /api/media/voices/{id}/samples`, `DELETE /api/media/voices/{id}`. Одна запись ≤ 10 МБ (wav/mp3, до 60 с), ≤ 25 записей, сумма ≤ 300 с / ≤ 50 МБ, тело ≤ 70 953 644 B, ≤ 20 добавлений/сутки. Ошибки: 422 `voice_sample_too_large`/`invalid`/`samples_limit`/`samples_too_large`, 404 `voice_not_found`, 409 `voice_samples_unsupported`/`slots_full`, 502 `voice_samples_failed`, 429 `voice_samples_rate_limited`.

## Webhook (не использовать из приложения)

`PATCH /api/webhooks` — только сессия кабинета (cookie), принимает `mediaWebhookUrl`/`balanceWebhookUrl` (публичный HTTPS, SSRF-защита). Доставка `POST` на `mediaWebhookUrl` при терминальном статусе: `{ jobId, status, model, kind, resultUrls, failMsg, createdAt }`, подпись Standard Webhooks (`v1`, HMAC-SHA256 от `id.timestamp.тело`), до 5 попыток (1/2/4/8 мин), дедупликация обязательна по `jobId+status`. ПлюсVibe — держатель log: `GET /api/webhooks`, `POST /api/media/price`/`generate` с `webhook_url` подписываются секретом ключа (`secret` из `GET /api/media/webhook-secret`). Мобильный клиент не принимает вебхуки — только опрос.

## Families

Изображения (68), видео (99), аудио/TTS (56), музыка (13), 3D (7) — 243 модели на снимке 2026-12-25. Поиск по семействам: Seedance (`seedance-2.0`, `seedance-2.5`, `seedance-2.6`, `seedance-2-0-mini`), Wan (`wan-2-7`, `wan-3-0-prime`, `wan-2-6`, `wan-2-2`, `wan-speech-to-video`), Hailuo (`minimax-h3`, `minimax-h3-max`, `hailuo-2-3`), Suno (`suno`), TTS (`tts`), 3D (`hunyuan3d`, `tripo`, `meshy`, `rodin`, `trellis`).

## Ограничения и policy для Pots

* Ссылки результата живут 5 дней → копировать байты в приложение/галерею сразу.
* `n=1` только на sync-пути изображений; несколько картинок — несколько задач.
* Таймаут sync-пути 300 с — async путь предпочтителен в приложении (polling + отмена).
* Оплата в рублях, данные в РФ (152-ФЗ).
* Тестовая модель для проверок с референсами — `gpt-image-2` (0,45 ₽, принимает текст и изображение). Самая дешёвая картинка — `recraft` (0,31 ₽), но без приёма изображения, для референсов не подходит.
* `nano-banana-pro` — актуальный id (не `gemini-3-pro-image`, он принимается только в `model` запроса async-пути как алиас).

## Sources

* https://plusvibeapi.ru/docs/api-reference
* https://plusvibeapi.ru/docs/images-generations
* https://plusvibeapi.ru/docs/video-generations
* https://plusvibeapi.ru/docs/media-generation
* https://plusvibeapi.ru/docs/media-pipeline
* https://plusvibeapi.ru/docs/media-models
* https://plusvibeapi.ru/docs/media-webhooks
* `GET https://plusvibeapi.ru/api/media-catalog` (live)
