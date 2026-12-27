# Media Studio

**Last verified:** 2026-12-27

Media Studio is the in-app creative surface for generating and editing images, video and audio with the currently active cloud media provider (PlusVibeAPI first). The main chat top bar switches to it: the media icon opens the studio, and while the studio is open the same slot shows a chat icon that returns to chat. The studio takes over the chat area. While it is open, the chat input is hidden: the studio has its own single prompt field in the dock. Speech output, if on, announces “генерация готова” in Russian when a job finishes.

## Concepts

### Media provider

A cloud service exposing a model catalog with prices, an async generation queue, and signed result URLs. The provider adapter owns its HTTP contract (catalog, price quote, submit, poll, download). Pots ships PlusVibeAPI first; the adapter interface accepts further providers without changing the studio, the settings UI, or the agent tools.

### Media instance

The service instance that bills generation. It is the first configured instance that has an API key; if none has a key, the first configured instance is used and the studio reports the missing key with a shortcut to settings.

### Media job

One async generation task. The client submits the model id, prompt, options and references, receives a `jobId`, polls the provider until a terminal status (`success` / `fail`), and downloads the result bytes immediately. Providers keep results only a few days (PlusVibe: 5 days). Paid generation is charged once on `success`; `fail` is free.

Each job has a local `localId` (UUID) that is also the `Idempotency-Key` of its first submit. The journal persists every job to `media/history.json` in app storage. On restart:

* an entry still in `Sending` without a `jobId` becomes `Failed`;
* an entry with a `jobId` is resumed by polling the same job. If the provider no longer knows the job, the entry becomes `Failed` with “Провайдер не знает эту задачу”.

A submit that timed out is never resent with a new key. The client reconciles it by polling the same `jobId`. A failed submit with no `jobId` is retried with the same key, the saved `quoteId` and `maxPriceRub`, so the body matches.

### Generation journal

A top-bar button (with a badge for active jobs) opens a sheet listing every generation, newest first, with the local time. From it the user can:

* open an entry in the lightbox or place it on the canvas;
* save a finished result to the phone gallery;
* regenerate an entry (a finished or charged job gets a new key);
* remove an entry from the list. Removing an entry does not cancel the provider job, and the user is warned.

Queued and running entries show a progress bar, the model, the provider and the price. Errors are shown in Russian.

A music provider can return several tracks for one generation (Suno returns up to two in `resultUrls`). The app downloads every track to its own indexed local file (`media/jobs/{jobId}/{index}.{ext}`), and every track of a finished result is auto-placed on the canvas as a separate audio layer. The journal shows each version as its own card with a unique list key and the meta line suffix “версия X из Y”; for a single-track entry the card looks unchanged. Open, save to gallery (files named `pots-<localId8>-v1`, `-v2`) and “place on canvas” act on the chosen version, while regenerate and delete act on the whole generation — the delete dialog says both versions are removed.

### Audio mode

The third generation mode, next to image and video. The mode switch is a three-button segment; audio uses a music-note icon with no label. Audio mode has two flows: **Озвучить текст** (TTS) and **Создать музыку** (music and sound effects). The first tap on the audio segment turns the mode on with the last remembered flow; a repeat tap while audio is active opens a two-option dropdown. The flow choice is stored globally under `media_audio_flow`, while the per-flow model selection is per instance (`instance_<id>_media_audio_tts_model_id` / `instance_<id>_media_audio_music_model_id`).

The model sheet is filtered by the active flow: the TTS flow lists models of class `tts`, the music flow lists `music` and `sfx`; `suno-replace-section` appears only when the journal already contains a `suno` job (it needs one). Each row shows the price together with its billing unit (“за 1000 символов”, “за трек”, “за секунду”, “за файл”), and price-range models show a tier badge built from the parsed `tiers` catalog field. STT/analytical models (input `audio_url`) and transformation models never appear in the sheet. When no audio model is saved, the research defaults apply: `gpt-4o-mini-tts` for the TTS flow and `suno:white` for the music flow.

TTS parameters ride the existing axis-chip mechanism: voice and speed axes map to chips (“Голос”, “Скорость”, plus technical aliases like `gemini_voice`), every other visible axis to a generic chip, at most four in the top bar; each chip opens the value sheet, and the chosen values land in the job `opts` under the axis name (booleans become `"true"`/`"false"`, numbers stay strings). Models without axes get no chips.

A flow keeps its own prompt draft: drafts are keyed by mode plus flow in `MediaSettings` and survive mode/flow switches and generation errors; entering a flow restores its draft. The prompt field expands into a near-full-height editor (line breaks kept, live `{len}/{limit}` counter from the model's documented character limit, the text is never truncated). When the selected model's limit is exceeded, the counter turns to the error color and create is blocked; switching to a model with a smaller limit under an over-long text only offers trimming via snackbar action. The prompt-enhance button works for both flows through the active chat model.

Metered models (“за 1000 символов”, “за секунду”) and `mirelo-sfx-2` are quoted via `POST /api/media/price` before submit; fixed prices submit directly without the extra request.

Audio jobs go through the same submit/poll/download contract and the same queue and journal (`media/history.json`) as image and video; the journal entry carries an `isAudio` flag and the result is downloaded to bytes immediately (signed URLs live 5 days). Retry reuses the same `Idempotency-Key`, so a repeated submit never charges twice.

A finished audio result lands on the canvas as an audio element with a full in-app player: a real waveform (peaks decoded from the audio bytes; a decorative pattern stands in where decoding is unavailable), play/pause, ±10 s, tap-to-seek, position/duration, and — in the lightbox and the editor — playback-speed presets (0.5× / 0.75× / 1× / 1.25× / 1.5× / 2×), a volume slider with mute and looping. Desktop plays MP3 (JLayer) and WAV with all extended controls; Android uses the system media player (speed/volume/looping included); iOS and web show a static card (playback not wired yet). Editing is the audio editor below.

### Audio editor

Entry: the «Редактировать» chip in the selected audio element's toolbar. The editor opens full-screen with the real waveform, tap-to-seek and a drag-to-select range with two edge handles. Three operations, each non-destructive — the source element is never modified, the result is always a NEW audio element on the canvas plus a WAV file under `media/edits/` in app storage:

* **Обрезка** — «Обрезать до выделения» renders the selected range.
* **Скорость** — a 0.25–4× slider with 0.5 / 1 / 1.5 / 2 presets; speed and pitch change together (tape behavior — honest about what linear resampling does; pitch-preserving time-stretch is a later version).
* **Склейка** — «Добавить трек» picks other canvas audio elements; the ordered list (move up/down, remove) joins top-to-bottom into one file. Mixed formats are converted to the first track's channel count and sample rate.

Rendering runs in the background with a progress bar and a cancel button («Отмена» stops the operation; the source stays intact). Failures show the §8 error card (title, human detail, rescue action) inside the sheet. Decoding is the only platform-dependent step: desktop understands MP3 and WAV, every other target decodes WAV in pure common code and refuses MP3 with «Формат не поддерживается» (playback of MP3 still works where the platform player exists).

Audio processing is PCM sample math in pure Kotlin `commonMain` (trim = slice, speed = linear-interpolation resample, concat = copy), not a local `ffmpeg`. Reasons: (1) no new dependency — ffmpeg would mean shipping a ~100 MB binary per OS/arch just for three operations that fit in deterministic sample loops; (2) the pure logic is unit-tested in CI without any binary; (3) the output is always lossless WAV, so no MP3 encoder is needed (the spec's MP3 export chip waits for a later version together with time-stretch).

### Drawing (pencil)

Entry: the brush icon in the studio top capsule draws on an empty canvas — a fixed transparent 1024×1024 sketch sheet shown over a checkerboard so the transparency is visible; the «Карандаш» chip in a selected image element's toolbar draws on top of that image (annotation). Both chips appear only on image elements — video elements have no pixel data to draw on or edit. The drawing sheet is full-screen: a palette of colors, a brush width slider, undo of the last stroke, «Очистить» to wipe all strokes, and «Применить» to bake. Strokes are a separate layer — the source image is never touched until the user applies. Applying flattens strokes onto the base pixels and exports one PNG: on an image element the result keeps the element's size; an empty-canvas sketch is baked transparent and trimmed to the drawn bounding box (nothing drawn — apply is blocked). The result lands as a NEW canvas element via `media/edits/<uuid>.png`, so it can immediately be used as a reference for the next generation (dock strip, `*_base64`, `mode=image-to-image`) — the intended use is a visual hint for a generation prompt. Esc closes the sheet (asking first when strokes are not applied yet), Ctrl+Z undoes.

### Image editor

Entry: the «Редактировать» chip in a selected image element's toolbar. The editor opens full-screen with four operations, each non-destructive — the source element is never modified, the result is always a NEW canvas element plus a PNG file under `media/edits/` in app storage:

* **Обрезка** — an interactive frame with draggable corners, drag-to-move and a rule-of-thirds grid over the fitted preview; aspect chips (Свободно, 1:1, 4:3, 3:4, 16:9, 9:16) snap the frame, «Обрезать» renders the selected region.
* **Размер** — a width × height form (pixels, both required), a lock that keeps the aspect ratio, and 512 / 1024 / 2K quick presets (each sets the longer side; the other side follows the aspect ratio).
* **Наложение** — overlay another canvas image element or a file from disk on top: drag to position, sliders for scale (relative to the base) and opacity (0–100 %), straight-alpha over blending.
* **Корректировки** — brightness (−100…+100 %) and contrast (0…400 %, 100 % = unchanged) sliders, 90° turns in both directions and horizontal/vertical flips, composed into one render.

Rendering runs in the background with a progress bar and a cancel button («Отмена» stops the operation; the source stays intact). Failures show the §8 error card (title, human detail, rescue action) with a retry that repeats the last operation. The pipeline is pure pixel math in `commonMain` (`PixelGrid`, straight-alpha ARGB `0xAARRGGBB`, row-major): crop = slice, resize = bilinear resample, rotate/flip = index remap, adjustments = per-channel clamp math, overlay = premultiplied-free over blending with clipping. Decoding and PNG encoding are the only platform-dependent steps (`ImageCodec` expect/actuals): desktop uses ImageIO (direct `getRGB`, no premultiplying intermediate), Android uses `BitmapFactory`/`Bitmap.compress`, iOS and web use Skia (`Image.makeFromEncoded` + `readPixels(RGBA_8888, UNPREMUL)`). The output is always lossless PNG, so no encoder dependency was added.

### Video editor

Entry: the «Редактировать» chip in a selected video element's toolbar. Video editing is local desktop processing and ships desktop-only — other targets compile but never show the chip (the same honesty as local TTS). The editor opens full-screen with three operations, each non-destructive — the source element is never modified, the result is always a NEW video element on the canvas plus an MP4 file under `media/edits/` in app storage:

* **Обрезка** — interactive start/end handles over a filmstrip of real frames grabbed from the clip (the desktop canvas has no embedded player, so the filmstrip is the preview); excluded tails are dimmed, the handles keep a minimum gap, and «Обрезать» re-encodes the selected range frame-accurately.
* **Скорость** — a 0.25–4× slider with 0.5 / 1 / 1.5 / 2 presets and the computed new duration; video is retimed with `setpts`, audio with cascaded `atempo`, and pitch follows speed (tape behavior — the same honesty as the audio editor). Speed 1× is blocked as pointless.
* **Аудиодорожка** — «Убрать звук» mutes the clip, «Заменить дорожку» swaps the soundtrack for a canvas audio element or a picked file (mp3/wav/m4a/ogg/opus/flac/aac). Both copy the video stream bit-for-bit, so they finish in seconds; a short replacement track is padded with silence and a long one is cut at the video end — the picture never changes length.

Rendering runs with a progress bar and a cancel button («Отмена» destroys the ffmpeg process; the source stays intact). Failures show the §8 error card (title, human detail, rescue action) with a retry that repeats the last operation.

Video tooling decision: the **system `ffmpeg`/`ffprobe` binaries** driven through `ProcessBuilder`, not a library wrapper. Reasons: (1) no new dependency — wrapper libraries bundle 100–300 MB of native codecs per OS/arch, while the binary is already present on the Linux desktop this app targets; (2) runtime detection — the sheet probes the binaries on open and, when missing, shows the §8 card with per-OS install commands and a «Проверить снова» re-probe; (3) the command building, trim/speed timecode math and `-progress` parsing are pure `commonMain` code unit-tested without any binary, plus desktop integration tests run against the real ffmpeg on a synthetic lavfi clip (skipped cleanly when the binary is absent). Future timeline export and audio-clip assembly tasks reuse this same processor contract.

### Video sequence (assembly)

Entry: the capsule button with the film-strip icon, shown only where local video processing exists (desktop — the same honesty as the video editor). The sheet lines photo/video canvas elements up in playback order — add from the canvas (a video's duration is probed at add time), reorder, remove; an image clip is a still frame with 1–10 s screen time. One button assembles the finished clip:

* **Transitions** — every gap carries one, no jump cuts (the hyperframes pattern): crossfade (the default), slide, wipe, or an explicit hard cut, all fixed at 0.5 s. A junction whose neighbours are too short to host the transition degrades to a cut instead of failing the render; the xfade offsets track the shrunk visible timeline, so overlaps never desync.
* **Soundtrack** — an optional canvas audio element or file (mp3/wav/m4a/ogg/opus/flac/aac). A short track loops to cover the whole result, a long one is trimmed to the clip's duration (a duration cut — the running time, not individual frames) and fades out over the last half second. Clip sound is not mixed in v1: the result carries exactly one audio track — the picked one, or silence.
* **Subtitles** — optional plain text from existing sources only (a manual text or a transcript the user already has; no STT runs here). The text splits into phrases of at most 4 words (a sentence boundary closes a phrase early) and the phrases are spread evenly over the whole clip duration — the even split stands in while per-word timecodes are absent; a future STT `resultText` plugs into the same cue model unchanged. Phrases burn into the frame (v1 hardsub) via SRT + libass: white text on a 60 % dark box, bottom-centered, font size scaled off the frame height so 720p and 1080p read alike.
* **Output** — 720p or 1080p, 24 or 30 fps (default 1080p/30). Every input is normalized to the output resolution/fps/SAR (letterbox pad, black) before the junction chain.

Rendering rides the video editor's ffmpeg contract: a progress bar fed by `-progress`, «Отмена» destroys the process, failures show the §8 card (title, human detail, rescue action) with a retry, and the missing-binary gate offers the install steps with «Проверить снова». The result is a NEW mp4 under `media/edits/` placed as a new canvas element plus a journal entry («локально», 0 ₽, persisted once in its terminal state — the local-TTS precedent); failed assemblies are journaled too. Source elements are never touched. The sequence is persisted by the project autosave (below).

### Audio-reactive clip (one button, no LLM)

Entry: select an audio element on the canvas → «Сделать клип» chip (desktop only — the render rides the system ffmpeg, the same gate as the video editor and the sequence). The whole flow is deterministic and free: no LLM, no provider calls, no quote — the journal marks the result «клип, 0 ₽».

The track is analyzed ONCE when the sheet opens, locally: per-frame band envelopes (bass / mid / treble / overall amplitude) from pure sample math — a pair of cascaded one-pole low-pass filters (150 Hz / 3 kHz) compared in the energy domain, each band with an instant-attack / ~150 ms-decay follower, normalized independently so quiet tracks drive the visuals too. No FFT, no realtime analysis at playback.

* **Visual row** — multi-select of canvas photo/video elements and journal results; order is the scene order (up/down, the sequence-sheet precedent). With an empty selection the clip rides a deterministic gradient background seeded by the track bytes — a clip is always possible.
* **Styles** — exactly three presets, no more (the §7 transition rule): «Пульс» (bass zoom pulse 1.00–1.06 on the beat), «Свечение» (soft treble-driven overexposure flashes + gentler zoom), «Кино» (linear zoom ramps alternating per scene + vignette). Anti-patterns are banned by design: no equalizer bars, no spectrum analyzers, no rainbow cycles.
* **Edit** — scenes are the selected elements in order; scene cuts align to the strongest energy peaks (bass-weighted composite, salience-gated against the track mean, so a flat ambient track falls back to an even cut grid); junctions are fade-through-black 0.3 s, degrading to a cut when a neighbour is too short to host the fade (the sequence honesty). Bass onsets pulse the zoom inside their scene, loud passages drift the color temperature warm, and the track itself is the soundtrack (trimmed to the render, half-second fade-out).
* **Duration** — equals the track, not editable: the clip is cut to the music. Output is one fixed 720p30 target.

Preview and render: the sheet renders a fast preview of the first 10 s for a look before the commit; «Собрать клип» runs the full render with the standard progress bar and «Отмена». Failures show the §8 card («Рендер видео» row, retry) and land in the journal; a track ffmpeg cannot decode (anything but MP3/WAV on desktop) shows its own «Не удалось разобрать трек» card. The result is a NEW mp4 under `media/edits/` placed as a canvas video element plus the «клип, 0 ₽» journal entry. Sources are never touched.

### Media projects (save / import / export)

Everything the studio builds is a project: a versioned local `.potsproj` JSON file (format mark `pots-media-studio`, `schemaVersion` 1). A project captures the canvas elements with their transforms (position, scale, rotation, layer order), the assembly sequence (clips plus transitions), the active mode and audio flow, the per-flow model selections, the parameter choices and the prompt drafts. Media files themselves are not part of the file — elements reference files in app storage.

* **Autosave** — about two seconds after the last change the studio silently writes the active snapshot (`media/projects/active.potsproj`); reopening the studio restores it. No modals, no prompts. A discreet «Сохранено» mark appears in the top capsule and fades away on its own after a moment (spec §12) — no action required.
* **Manual save** — the projects sheet («Проекты» button in the top capsule) saves the current state as a named project (auto-name «Проект, 14 ноя»). Named projects list newest first with their element count and date, and each can be opened (replaces the canvas state), exported or deleted.
* **Export** — any saved project, or the current state, is exported as a `.potsproj` file through the system file saver.
* **Import** — picking a `.potsproj` opens it as a new project; existing projects are never touched. An unknown schema version, malformed JSON or an unreadable file is refused with a §8 Russian error card; an import never leaves partial state behind.

The mode segment and the parameter chips are view-model state (`selectMode` / `setParam`), so the snapshot always carries the actually selected mode and chips, and opening or importing a project switches them on screen. The wiring is covered end to end by `MediaStudioProjectWiringTest` (desktop): snapshot and autosave write the selected values to disk, open/import flip the observed flows, and the «Сохранено» mark is set by a save and cleared by the UI acknowledge.

The store sits over the platform app-storage primitives under `media/projects/`, so the logic is unit-tested without the filesystem. Projects are local — no cloud sync in v1.

### Local TTS (offline)

The TTS flow ends with a «Локально · 0 ₽» group that never touches a provider. Local synthesis is honest about platforms: only Android can synthesize into a FILE, so the group exists there and only there — the system engine (`TextToSpeech.synthesizeToFile`) and the bundled Piper voice «Ирина» (sherpa-onnx, the same engine Settings → Озвучивание uses; no new dependency). Desktop, iOS and web native engines only play speech and expose no audio data, so those targets show no group at all — no disabled rows, no “unavailable” notes, no fake local models.

Synthesis writes a WAV into app storage; the result then rides the regular flow: an audio element on the canvas and one journal entry with the friendly engine name and the «локально» mark instead of a provider, price 0 ₽. No API key, no billing, no polling — the entry is persisted once, in its terminal state. Speed rides the standard chip (both engines accept a rate; pitch is not supported by either). Local engines are never auto-picked as the default model and never hide cloud models; repeating a local journal entry synthesizes offline again.

### Voice cloning «Мой голос»

Cloud-only voice cloning through the provider voices API; the local TTS path never sees cloned voices. Models that accept a cloned voice (`voice-clone-tts`, `elevenlabs-v4-tts`, `tts`) render their free-text `voice_id` axis as a «Мой голос» chip: the sheet lists the model's built-in voices, the account's cloned voices with a mic mark and their status (ready / processing / error), and a «+ Мой голос» entry that opens the creation sheet. Only ready voices can be selected; the chosen id lands in the generation `opts` under the axis key.

Creation validates before upload: wav or mp3, at most 10 МБ, duration 3–60 s (Standard) or 10–60 s (ElevenLabs, Premium) — WAV duration is parsed exactly, MP3 estimated from the first frame. The sheet offers a listen-before-send player, a voice name, the level with its price note (only levels whose creation engine is documented by the provider are creatable — currently ElevenLabs), and a mandatory consent checkbox without which the create button stays disabled. `POST /api/media/voices` sends `name`, `consent: true`, `engine` and `audio_base64` as a `data:<mime>;base64,…` string with an `Idempotency-Key`, so a retry never creates a duplicate voice; the list (`GET`) refreshes on every sheet open, and deletion (`DELETE`) asks for confirmation with the voice name. Errors map to Russian cards: rejected sample, sample-count limit (25 recordings / 300 s), daily addition limit (20), engine refusal, missing voice, key and balance problems.

### Image quality and video parameters

The image/video toolbar is driven by the model's catalog axes (the generalized «axis → chip» mechanism, in chip order resolution → quality → duration → sound, at most four chips).

Image quality gets one selector: a chip indicator right after the resolution chip opens a dropdown of the model's quality levels with Russian labels. It renders only for models whose `quality` axis has at least two real levels — degenerate one-option axes and models whose `quality` axis holds resolution values (`pixverse`, `runway`) have no selector; the latter render that axis as the resolution chip instead. The default is the lowest level: the cheapest option by catalog price, ties or missing prices fall back to the first option (so `gpt-image-2-6` defaults to Low although the catalog default is `high`, and `flux-3` video quality defaults to draft). The choice is stored per model in `MediaSettings`, applies to generation and editing alike, and is always sent explicitly in `opts.quality`; a stale stored value that no longer exists in the axis silently rolls back to the default.

Dropdown prices come from the public `GET /api/media/price-table?model=<id>`, cached per model: exact lines only for rows matching the current (price-affecting axes) combination — resolution, quality and generation/editing mode. A combination without a table row shows no price and no note; when the table is unavailable, flat equal catalog prices render with a «Качество не влияет на цену» note and anything else shows the conservative «Среднее ≈ ×2, высокое ≈ ×3» note without numbers. Tables whose rows carry `chargeBasis=quote` are quoted via `POST /api/media/price` before submit, exactly like metered audio.

Video mode adds a «Со звуком / Без звука» toggle chip (VolumeUp/VolumeOff icons) for models with an `audio` or `generate_audio` axis; the toggle rides the catalog default until flipped. Models without the corresponding axes show no controls. Switching model or mode drops parameter selections the new model does not accept.

### Canvas element

A placed image, video or audio item on the studio canvas. Image and video elements are scaled, rotated and moved independently, with their own gestures. Elements can be stacked (bring forward / send back), duplicated, deleted, saved to the device gallery, or used as a reference for the next generation (image/video only). A tap selects an element and shows its toolbar. Audio elements skip transform and reference actions; their toolbar keeps layers, duplicate, edit (opens the audio editor), «Сделать клип» (opens the audio-reactive clip sheet, desktop only), open player, save and delete. Image elements additionally get «Карандаш» (opens the drawing sheet on top of the element) and «Редактировать» (opens the image editor). Video elements get «Редактировать» (opens the video editor: trim, speed, audio track) on desktop only. The canvas pans and zooms with a two-finger gesture (or the matching trackpad gesture on desktop).

### Canvas element toolbar

The toolbar appears over the selected element in icon rows. The first row holds the quick transform actions. For image elements the second row holds «Карандаш», «Редактировать», layers and duplicate; for video elements it holds «Редактировать» (desktop only, where ffmpeg runs), layers and duplicate. The last row holds use as reference, save to gallery and delete. Audio elements render rows without the transform/drawing/edit-image actions. The old text menu was removed, so the toolbar never overlaps another menu.

### References

The dock shows a strip of reference thumbnails for the next generation. References come from three places: the file picker in the strip, the “Как референс” action on a canvas element, or the agent. A reference is either a public `https://` URL, which the provider downloads itself, or app-storage bytes. The picker keeps the source extension (`png/jpg/jpeg/webp/mp4/mov`; unknown → `png` for a picture, `mp4` for a video), so the data-URI MIME and the Files API filename match the real file. Inline image bytes are sent as `data:<mime>;base64,…` in the matching `*_base64` field (`image_base64`, `input_base64[]`); inline bytes are capped at 8 MB; larger files are refused with a Russian message asking the user to compress them, and the journal entry is removed so that a compressed retry does not create a duplicate. Fields with no documented inline variant (`first_frame_url`, `last_frame_url`, `reference_image_urls`, `*_urls` arrays, video fields) upload the local file through the Files API (`POST /v1/files`, `purpose=user_data`, ≤ 95 MiB, cached by `mime:sha256`) and send the returned `file-pv-…` id (`first_frame_file_id`, `last_frame_file_id`, `reference_image_file_ids`, `reference_video_file_ids`, `input_file_ids`, `video_file_id`). Models that do not accept an image reference refuse the request before submit.

For image and 3d models, when references are attached, the request carries a `mode` only if the model declares one of its own kind family — `image-to-image` for image models, `image-to-3d` for 3d (video models route through `VideoReferences.kt`, see below). The value is taken from the model's own catalog options, never from a fixed list: a value the model does not declare is rejected by the provider (422), which is what broke the reference flow on the 22 models of the live catalog that ship `mode` without `image-to-image` (nano-banana, nano-banana-pro and others). `edit` names no family, but the provider documents it as an image-input route: it counts as an image route **only** for a model that declares it *and* whose catalog operation documents `edit` with a mandatory image input (`requiredInputs.operations[]`, `anyOf` with `opts.image_url` / `opts.image_file_id` / `opts.image_base64`) — that is how nano-banana, nano-banana-pro, ideogram-v3 and ideogram-character take references. The alias is never a global synonym and never applies to video or 3d (wan-2-7 declares `edit` too, but its operation takes a video, so it keeps `image-to-video`). A non-video model whose `mode` values offer neither a family route nor a qualified `edit` (`recraft`, `grok-imagine-2.0-ext`, the service values `std` / `pro` / `4K` / `remove-bg`) has no route Pots can select: the key is left out, the provider default stands, and the dock says so in Russian under the reference strip («Модель … не переключается в режим референса»; video models never show this warning). Without references the mode is always left at the model's default. The price dropdown looks its row up under the same mode the request will carry.

How many references one request may carry is the model's **arity**, decided by the image fields it declares (`ImageReferenceFields.kt`): a plural field (`input_urls`, `image_urls`, `reference_image_urls`) takes several pictures through `input_urls` / `input_base64[]`, a single-key field (`image_url`, `reference_image`, `first_frame_url`) takes exactly one through the paired `*_base64`. A request with several pictures therefore uses the plural field and a request with one keeps the single key; the mapper never writes one key per reference. This is not cosmetic: on a model that declares both `image_url` and `input_urls`, the old single-key mapping put the second picture into the same `image_url` and silently replaced the first — a canvas plus its zone became the zone alone.

**Video + image reference (3.24.2).** Video models route themselves from the attached references instead of a `mode` guess: `VideoReferences.kt` reads the model's `requiredInputs.operations[]` (`when` routes), `params[].availableWhen`/`maxItems` and the operation `anyOf` groups, then picks the route and target fields (one image → `image-to-video`/`keyframe-to-video`; two → primary + `last_frame_url` pair or a plural field; three and more → `reference-to-video`/plural; images + videos → only `reference-to-video`; videos only → `reference-to-video` else a `video_url` route). The route axis (`input` → `mode` → `generationType`) is switched automatically and never conflicted with quality axes (`kling-v3.0` `mode` std/pro/4K stays out); an explicit user choice in `opts` is honoured. `veo-3.1` switches `generationType` (`FIRST_AND_LAST_FRAMES_2_VIDEO` for 1–2, `REFERENCE_2_VIDEO` for 3) and accepts only public `https://` URLs in `imageUrls` — a local image is a `BadRequest` with an explanation before any upload. Local bytes use the documented base64 or Files API field per table, URLs stay URLs; unsupported counts (`grok-imagine-video` 1.0, `kling-v2.6`, `wan-2-5`, `vidu-q3` with two images, etc.), duplicate single keys and capacity overflow are refused with a Russian `BadRequest` before the paid call. The old «Модель … не переключается в режим референса» warning is shown only for non-video models (image/3d); video models never display it.

### Agent photo edits

When the user attaches a photo in chat and asks the agent to improve it or place the person somewhere, the agent calls `generate_image` with `reference_image="attachment"`. The tool takes the last image attached to a user message in the active chat. The tool does not switch models. If the selected model cannot take a reference, the tool returns a clear error that names the model, so the user can pick a suitable one.

## Behaviour

* Async generation with provider-recommended polling (PlusVibe: 3 s, doubling to 30 s), no duplicate submit on `submitting`, and transient poll errors retried with backoff.
* HTTP timeouts for the provider client: connect 30 s, request and socket 180 s. The default OkHttp timeout is too short for generation submits.
* Result URLs are downloaded to bytes immediately and cached under the app storage; the canvas keeps the remote URL as a fallback until the download completes.
* Top bar (main chat bar, shown in both modes): the media icon opens the studio; in the studio the same slot shows a chat icon that returns to chat.
* Studio top capsule: recenter canvas, import a file, draw (brush icon, opens the drawing sheet on an empty canvas), pick a model, and the generation journal. The sparkle icon recenters the canvas. It is not prompt enhancement.
* Studio second row: the image/video/audio switch (three icon buttons; audio is a music note), the current model chip (opens the model sheet), and, in image mode only, the aspect-ratio chip. The chip opens a sheet with a rectangle preview for each ratio and its name. Image/video models then show axis-driven chips: resolution, the quality dropdown (default Low), duration and the sound toggle — each only when the model declares the axis.
* Audio mode has a remembered flow (TTS / music): the first tap on the audio segment restores it, a repeat tap on the active segment opens the flow dropdown; the flow, its model and its draft persist separately from the other flow.
* Audio mode swaps the resolution/aspect chips for the selected audio model's parameter chips from the catalog axes; switching the audio model or flow resets the chosen values.
* Dock: one prompt field (draft kept separately per mode, and per audio flow inside audio mode), the prompt-enhance button (small, icon only, left of the send button), a round create button with a progress indicator while a job runs, a reference strip, and the duration and resolution chips when the model declares them. Aspect ratio is not in the dock. The audio dock adds an expand button that opens the expanded prompt editor with line breaks, a `{len}/{limit}` counter and the same enhance/create actions.
* Prompt enhance shows progress while it runs, blocks repeat presses until the first request finishes, and uses the active chat model.
* Generation lock: while a submit is starting or any journal entry is active, the create button is disabled.
* Model sheet: image, video and audio models from the provider catalog, each with a price badge; audio rows are filtered by the active flow (TTS / music+SFX) and also show the billing unit and the tier badge for price-range models. The selected row uses the theme’s container colors, so its text stays readable. When no model is saved, the first catalog model of the mode is picked and persisted (audio uses the research defaults per flow). The selected model is never changed by the app during generation.
* Canvas import accepts image, video and audio files; an imported audio file lands on the canvas as a playable audio element.
* Errors follow one unified pattern (spec §8): every failure — studio snackbar, journal fail text or editor card — shows a Russian essence plus one human sentence of cause and a rescue action, from the single `MediaErrors.kt` model. Covered: missing API key («Настройки» shortcut), insufficient balance (HTTP 402), refused parameters (HTTP 400/422), model or upstream unavailable (HTTP 502/503), timeout and connection loss, corrupt or unsupported files, oversized references, missing ffmpeg/ffprobe («Проверить снова»), and storage writes that fail. An error never clears the input.
* Every catalog load, quote, submit, poll, download and reference mapping is logged under the `PotsMedia` tag (logcat on Android, stdout on desktop).
* Chat history and canvas stay independent: generating in the studio does not write into the conversation.

### Text layers

The «Текст» button in the top toolbar adds a text layer whose box lands in the middle of the visible canvas and opens the editor: the formatting panel sits in the bottom bar (part of the layout, riding above the keyboard with `imePadding`), so the text being typed can never end up under it. The caret lives in the panel's input field only; the canvas shows the result. A tap on an existing text layer opens the editor again, «✓» keeps the text (an empty layer is dropped), «×» restores the state from before the edit.

The panel offers two families — **Sans** (the platform default, no file) and **Serif** (`composeResources/font/pots_text_serif.ttf`, DejaVu Serif with Cyrillic; the Bitstream Vera notice is under Settings › Licenses) — a size stepper (16–160 canvas units), three inks (white, black, red) and left/centre/right alignment. The box width is the wrapping width: long text wraps inside it, and the «Уже»/«Шире» chips in the selection toolbar change it (64–960 units).

The text is measured once, in canvas units (`Density(1f, 1f)`, fixed width), and drawn by the one `DrawScope` renderer: the screen and an export differ only by the factor they scale the layer with, so line breaks never depend on the device density, the system font scale or the export size. A layer's own scale grows the whole box (frame and glyphs together) instead of re-wrapping the text; the font size stays what the panel shows. The selection frame and the hit target are the measured box.

### Project file schema 3

The text formatting (`fontId`, `textWidthPx`, `textAlign`) is written into the flat element DTO; `schemaVersion` is 3 and older files (1 and 2) read through the defaults. The bump is the same guard as schema 2: a schema-2 build would read the text, drop the formatting on autosave and lose it silently, so it now refuses a v3 file with «Формат не поддерживается» instead.

### Canvas export

The «Сохранить» icon in the layers strip (and in the open layers sheet) opens the export dialog: **«Весь канвас»** or **«Выделенная область»**, a background choice (transparent / dark / light) and the button «Сохранить в галерею». «Выделенная область» steps the dialog aside and arms a frame gesture on the canvas — one finger drags a rectangle (pan and zoom are off while it is armed), and the finished frame reopens the dialog on that rectangle. The armed mode is escapable: a hint band over the canvas carries «Отмена», which disarms the tool and brings the dialog back with no frame (a tap on the empty canvas is not a cancel — the finger is aiming, and only the button leaves the mode). The frame is UI only: the file is rendered from the layers, so the frame itself never lands in a saved picture — the model path included, which sends the zone as its own crop instead (see «Спросить модель по канвасу» below).

The export is not a screen capture: it calls the same `DrawScope` renderer the screen uses, into a bitmap of the exported size, off the main thread, in the **screen's own space**. The renderer mixes two quantities — a layer's position is canvas px and is not multiplied by the render factor, while its box is canvas units and is — so the export passes the display density (the factor the canvas passes) and scales only the whole scope by its own export factor. An export that rendered at factor 1 would place the cards at the right coordinates with three times smaller boxes on a 2.75-density phone: the same positions, a different composition. «Весь канвас» means the bounding box of the **visible** layers with a small padding — not the viewport and not an unbounded sheet; a layer's box is taken after its own scale and rotation, so a layer turned by 45° widens the canvas instead of being clipped. «Выделенная область» is the rectangle the finger framed, in screen px, at the canvas pan and zoom it was framed at: the file contains exactly what was inside the frame (a crop of the screen at the zoom the user saw), and nothing outside it, **at the screen's own resolution** — a region is a crop, so its factor is 1 even when a 2048 px picture sits behind a 400 px frame (picking the factor from the source would upsample the crop: a bigger file with the same detail). An empty canvas (no visible layers, a region with no area) has nothing to save and the button stays off with «Нечего сохранять» in place of the preview. Resolution of a whole-canvas export follows the source: the factor is the widest image's own pixel width against the 232-unit card, clamped to 1–4× and then capped so the longest side stays 2048 px (a 2048² ARGB bitmap is 16 MB); that cap only ever downscales, a region included. Hidden layers are not drawn and do not affect the bounds; audio layers are a player, not a picture. Video layers are exported as one still frame where the platform can capture one (desktop); elsewhere the card has no picture inside it, and if the whole frame ends up fully transparent the export refuses («Нечего сохранять») instead of handing over a blank PNG. Annotation arrows are dropped for the gallery: they are markup for the model path, not part of the picture.

The preview in the dialog is the very bitmap that will be encoded — not a second drawing — so the file cannot differ from what the user approved; the transparency checkerboard behind it is UI only. Saving reuses the studio's existing writer, with a time-stamped name (`pots-canvas-2026-11-22-1435.png`). The per-element export from the element chip is unchanged.

### «Спросить модель по канвасу»

The export dialog's «Спросить модель по канвасу» opens a request screen instead of saving: a field for the instruction, the preview of the picture that will be sent, and the line «Уйдёт: …» naming exactly what leaves the device — «Уйдёт: канвас 1280×720 + зона 300×200», «Уйдёт: канвас 1280×720» or «Уйдёт: фрагмент 300×200». The user sees it before pressing anything; the numbers are the attached bitmaps' own sizes. Only the pictures that actually travel are encoded — on a one-picture model the whole canvas is not rendered at all.

A mask is not an option on this provider — `POST /v1/images/edits` rejects the `mask` parameter with `400 unsupported_parameter`, and only two image models in the live catalog declare `mask_url` at all (`flux-fill`, `qwen-image-2-1`; a separate card). The annotation is therefore **visible ink in the picture**: the arrows and strokes the user drew land in the PNG, together with a sentence of text naming the zone. The whole-canvas picture is rendered with `includeAnnotation = true` and an opaque background (models read transparency badly); the zone is the same renderer over `ExportScope.Region`, so the two pictures are the same composition, cropped.

No frame is drawn around the zone. A dragged rectangle cannot be expressed in the renderer's space: cards and text grow around their own centre while strokes and arrows grow from the origin, so no single affine map covers both and a baked frame would sit in the wrong place at any zoom but 1. The crop needs no such math — it carries the pan and the zoom it was dragged at, so it is exactly the screen rectangle the finger saw, at any zoom.

What travels is decided by the model's arity. On a plural-field model the request carries the canvas **and** the zone as a second picture, and the text says «Зона правки приложена отдельным фрагментом W×H — измени только её». On a single-key model the zone alone travels (a second picture would overwrite the first, and the whole canvas is not what was asked to change): the text says «Приложен фрагмент канваса W×H — это область, которую нужно изменить», and the screen's «Уйдёт:» line names the fragment, not the canvas. With no zone a one-picture model gets the canvas as before. Neither picture ever contains a frame line.

The send goes to the **image** model, whatever mode the studio is in: the screen and the send read the same resolver (`canvasPromptModel`), so the line «Модель: …» cannot name a video or audio model while the request goes to an image one. The request reuses the ordinary image-edit route of «Как референс» and the agent's photo edits — the screenshots become the references (`_references` replaced, not appended: the screen promised «Уйдёт: …»), the instruction plus the canvas/zone sentence becomes the prompt, and only the image model's own parameter axes ride along (a video mode's `duration`/`resolution` stay behind). The answer lands as a **new layer** on top through the journal's own auto-place; the canvas is never re-layered or replaced. A model that takes no picture is refused before submit with «Модель не принимает картинку» naming the model — never a silent generation from scratch. Oversized screenshots go through the existing compression ladder (`oversizedReferenceIndex` → «Сжать»). While the screenshots are being encoded the screen stays up, the send button is off and reads «Готовим скриншот…», and it closes once the request is submitted — so a second tap cannot submit the same request twice.

## Key Files

| File | Purpose |
|---|---|
| `composeApp/src/commonMain/.../media/MediaModels.kt` | Media kinds, catalog items, references, job requests and results |
| `composeApp/src/commonMain/.../media/MediaProvider.kt` | Provider interface (catalog, price table, quote, submit, poll, download) |
| `composeApp/src/commonMain/.../media/PlusVibeMediaProvider.kt` | PlusVibeAPI adapter; body building, `mode` injection, reference mapping, `HttpTimeout` |
| `composeApp/src/commonMain/.../media/MediaModeOptions.kt` | `mode` policy: the model's own family route and the catalog-qualified `edit` image alias (`modeForReferences`), the no-route case (`modeHasNoReferenceRoute`) |
| `composeApp/src/commonMain/.../media/MediaGenerationRepository.kt` | Async queue, submit reconcile, polling with backoff, dedup, quote reuse, download-and-cache, resume |
| `composeApp/src/commonMain/.../media/MediaHistory.kt` | Journal model and `MediaHistoryStore` (`media/history.json`) |
| `composeApp/src/commonMain/.../media/AudioModels.kt` | Generative audio filter, flows (TTS / music), flow filtering, price label with unit, tier parsing, voice/speed axis aliases, quote policy, toolbar chips, clone-voice axis |
| `composeApp/src/commonMain/.../media/LocalTts.kt` | Local TTS honesty contract, synthetic catalog entries; actuals: `androidMain` (system `synthesizeToFile` + Piper), empty catalogs on `desktopMain`/`iosMain`/`wasmJsMain` |
| `composeApp/src/commonMain/.../media/WavAudio.kt` | Pure common WAV codec, duration parsing and 16-bit PCM decoding (local synthesis output, voice-sample pre-check, MP3 CBR estimate, editor/waveform input) |
| `composeApp/src/commonMain/.../media/AudioEdit.kt` | Audio editing core: `AudioPcm`, trim/speed/concat as pure cancellable sample math, §8 editor errors; `decodeAudioToPcm` actuals — `desktopMain` (WAV + MP3 via JLayer), `androidMain`/`iosMain`/`wasmJsMain` (WAV only) |
| `composeApp/src/commonMain/.../media/ImageEdit.kt` | Image editing core: `PixelGrid` (straight-alpha ARGB), crop/resize/rotate/flip/adjust/overlay/bake as pure cancellable pixel math, drawing strokes layer, §8 editor errors |
| `composeApp/src/commonMain/.../media/ImageCodec.kt` | `decodeImageToGrid` / `encodeGridToPng` expect/actuals — `desktopMain` (ImageIO), `androidMain` (BitmapFactory/Bitmap), `iosMain`/`wasmJsMain` (Skia decode + PNG encode) |
| `composeApp/src/commonMain/.../media/VideoEdit.kt` | Video editing core: ffmpeg command building, trim/speed timecode math, `-progress` parsing, §8 editor errors; `VideoProcessor` contract (incl. `assembleSequence` and `assembleAudioClip`) with actuals — `desktopMain` (system ffmpeg/ffprobe via `ProcessBuilder`), unsupported stubs on `androidMain`/`iosMain`/`wasmJsMain` |
| `composeApp/src/commonMain/.../media/VideoSequence.kt` | Sequence assembly core: transitions, junction resolution with clamping, duration math, subtitle grouping/timecodes, SRT rendering and the ffmpeg assembly command building |
| `composeApp/src/commonMain/.../media/AudioAnalysis.kt` | Local audio analysis (no LLM): cascaded one-pole band split, per-band envelope followers, independent normalization, salience-gated energy peak detection for scene cuts |
| `composeApp/src/commonMain/.../media/AudioClip.kt` | Audio-reactive clip core: style presets, scene spans over energy peaks, fadeblack junctions on the shrunk timeline, bass-onset zoom expressions, treble/loudness overlay windows, gradient background and vignette grids, the clip ffmpeg command |
| `composeApp/src/commonMain/.../ui/media/MediaSequenceSheet.kt` | Full-screen assembly sheet: clip strip with junction rows, soundtrack picker (canvas element or file), subtitle text, 720/1080 and 24/30 fps, progress, cancel and §8 error cards |
| `composeApp/src/commonMain/.../ui/media/MediaAudioClipSheet.kt` | Full-screen audio-reactive clip sheet: local track analysis on open, visual multi-select (canvas + journal), three style presets, 10 s preview, build with progress/cancel and §8 error cards |
| `composeApp/src/commonMain/.../ui/media/MediaVideoEditorSheet.kt` | Full-screen video editor: filmstrip trim handles, speed slider with presets, audio track remove/replace (canvas element or file), progress, cancel and §8 error cards |
| `composeApp/src/commonMain/.../media/MediaVoices.kt` | Voice cloning domain: levels, pre-upload sample validation, voices payload parsing, create body, §8 error mapping |
| `composeApp/src/commonMain/.../media/MediaQualityParams.kt` | Axis→chip mechanism: quality selector visibility, the Low default, audio toggle axes, explicit opt defaults |
| `composeApp/src/commonMain/.../media/MediaMinimalDefaults.kt` | Minimal-price opts for the agent media tools: validates explicit opts, picks the cheapest matching tier and the cheapest cost/quality options (`gpt-image-2-6` never gets `high` by default) |
| `composeApp/src/commonMain/.../media/MediaPriceTables.kt` | Price-table parsing and quality price rules (exact lines, flat/conservative notes, quote basis) |
| `composeApp/src/commonMain/.../media/MediaSettings.kt` | Per-instance image/video/audio model selection, audio flow, per-flow models, prompt drafts and the per-model quality selection, media instance resolution |
| `composeApp/src/commonMain/.../media/MediaLog.kt` | `PotsMedia` logger; platform actuals under `androidMain`, `desktopMain`, `iosMain`, `wasmJsMain` |
| `composeApp/src/commonMain/.../media/PromptEnhancer.kt` | Prompt cleanup used by the `enhance_prompt` tool and the enhance button |
| `composeApp/src/commonMain/.../tools/MediaTools.kt` | `generate_image` (with `reference_image`), `generate_video`, `generate_music`, `generate_speech`, `list_media_models`, `enhance_prompt` agent tools |
| `composeApp/src/commonMain/.../ui/media/MediaStudioScreenFull.kt` | Studio composer: canvas, dock, snackbars, sheets, lightbox |
| `composeApp/src/commonMain/.../ui/media/MediaStudioTopBar.kt` | Studio top capsule (recenter, import, models, journal) and second row (three-mode switch, model, ratio/param chips) |
| `composeApp/src/commonMain/.../ui/media/MediaCanvas.kt` | Dotted canvas, independent element gestures, two-row element toolbar, skeletons, empty state |
| `composeApp/src/commonMain/.../ui/media/MediaDock.kt` | Prompt field, enhance/expand and create buttons, reference strip, parameter chips, flow dropdown on the active audio segment |
| `composeApp/src/commonMain/.../ui/media/MediaPromptSheet.kt` | Expanded near-full-height prompt editor: line breaks, `{len}/{limit}` counter, enhance, create |
| `composeApp/src/commonMain/.../ui/media/MediaAudioPlayer.kt` | Audio element player: real waveform with decorative fallback, play/pause, ±10 s, seek, speed presets, volume with mute, loop |
| `composeApp/src/commonMain/.../ui/media/MediaAudioEngine.kt` | Audio playback contract incl. extended transport (speed/volume/loop); actuals in `desktopMain` (MP3 via JLayer, WAV), `androidMain` (MediaPlayer), `iosMain`/`wasmJsMain` (unsupported) |
| `composeApp/src/commonMain/.../ui/media/MediaAudioEditorSheet.kt` | Full-screen audio editor: waveform selection with handles, trim/speed/concat with progress and cancel, §8 error cards, non-destructive WAV results |
| `composeApp/src/commonMain/.../ui/media/MediaDrawSheet.kt` | Full-screen drawing sheet: palette, width, undo/clear, strokes as a separate layer, bake to PNG element (empty-canvas sketch or annotation over an image) |
| `composeApp/src/commonMain/.../ui/media/MediaImageEditorSheet.kt` | Full-screen image editor: crop frame, resize form, overlay (element or file, drag/scale/opacity), brightness/contrast/rotate/flip with progress, cancel and §8 error cards |
| `composeApp/src/commonMain/.../ui/media/MediaHistorySheet.kt` | Generation journal sheet: open, save to gallery, regenerate, remove |
| `composeApp/src/commonMain/.../ui/media/MediaAspectRatioSheet.kt` | Aspect-ratio sheet with rectangle previews |
| `composeApp/src/commonMain/.../ui/media/MediaModelSheet.kt` | Model picker sheet with price badges; local group with friendly engine names |
| `composeApp/src/commonMain/.../ui/media/MediaVoiceSheet.kt` | «Мой голос» picker: built-in voices, cloned voices with status and mic mark, delete confirmation |
| `composeApp/src/commonMain/.../ui/media/MediaVoiceCloneSheet.kt` | Voice creation sheet: file picker, pre-upload validation, preview player, levels, consent |
| `composeApp/src/commonMain/.../media/MediaProject.kt` | Project format (versioned `.potsproj` JSON, schema mark, codec, sequence/mode restore) and `MediaProjectStore` (`media/projects/`, autosave target) |
| `composeApp/src/commonMain/.../ui/media/CanvasRenderer.kt` | The one `DrawScope` renderer for the screen and the export: cards, frames, text, strokes, annotation arrows |
| `composeApp/src/commonMain/.../ui/media/CanvasExport.kt` | Canvas export: the exported rectangle (whole canvas by content bounds, or a dragged region), the resolution factor (source for the whole canvas, 1:1 with the screen for a region), background/alpha, the zone frame baked for the model path, bitmap→PNG grid, file name |
| `composeApp/src/commonMain/.../ui/media/CanvasExportFlow.kt` | The export flow's state (`ExportUiState`: dialog / armed frame tool / frame, with the cancel path) and the canvas gesture it picks (`canvasGesture`) |
| `composeApp/src/commonMain/.../ui/media/MediaExportDialog.kt` | Export dialog: whole canvas / selection, transparent-dark-light background, the preview that *is* the file, «Сохранить в галерею», «Спросить модель по канвасу» |
| `composeApp/src/commonMain/.../ui/media/MediaCanvasPrompt.kt` | «Спросить модель по канвасу» plan: arity (`CanvasPromptImages`), support/refusal, the request text, the send button's state |
| `composeApp/src/commonMain/.../ui/media/MediaCanvasPromptDialog.kt` | The request screen: what goes (canvas + zone previews, «Уйдёт: …»), the instruction field, the model line, send that waits while encoding |
| `composeApp/src/commonMain/.../media/ImageReferenceFields.kt` | Where a picture goes in `opts` and how many fit: plural `input_urls`/`input_base64[]` vs the single `image_url`/`image_base64` key (`imageReferenceLimit`) |
| `composeApp/src/commonMain/.../media/VideoReferences.kt` | Video routing + reference plan (`planVideoReferences`): route axis from `operations[]`, `availableWhen`/`maxItems` fields, URL/base64/Files-API formats for image/video references |
| `composeApp/src/commonMain/.../media/ReferenceFiles.kt` | Reference picker extension + MIME helpers (`referenceFileExtension`, `mediaMimeForPath`) and the Files API upload cap |
| `composeApp/src/commonMain/.../ui/media/MediaText.kt` | Text measurement (`Density(1f, 1f)`, fixed box width) and the font map resolved in the composition |
| `composeApp/src/commonMain/.../ui/media/MediaTextPanel.kt` | The text formatting panel (font, size, ink, alignment) in the studio's bottom bar |
| `composeApp/src/commonMain/composeResources/font/pots_text_serif.ttf` | Bundled DejaVu Serif for the «Serif» text option |
| `composeApp/src/commonMain/.../media/MediaErrors.kt` | Unified §8 error pattern: categories, `MediaErrorInfo`, exception→card mapping, missing-key and storage helpers |
| `composeApp/src/commonMain/.../ui/media/MediaProjectSheet.kt` | Projects sheet: manual save, open, export/import `.potsproj`, delete |
| `composeApp/src/commonMain/.../ui/media/MediaStudioViewModel.kt` | Studio state: jobs, elements, references, model selection, generation lock, mode and parameter chips (part of the snapshot), project autosave/restore, «Сохранено» mark, typed errors |
| `composeApp/src/desktopTest/.../ui/media/MediaStudioProjectWiringTest.kt` | §12 wiring end to end: snapshot/autosave carry the selected mode+chips, open/import switch them, «Сохранено» set/acknowledge |
| `composeApp/src/commonMain/.../ui/settings/MediaModelsSettings.kt` | Media model picker in Settings → Services → Media |
| `composeApp/src/commonMain/.../ui/chat/composables/TopBar.kt` | Main top bar: media icon opens the studio, chat icon returns from it |
| `composeApp/src/commonMain/.../ui/chat/ChatScreen.kt` | `isMediaOpen` state and the top bar wiring |
| `docs/knowledge/media-providers/` | Provider contracts and refresh playbook |

See also: [multi-service.md](multi-service.md) (chat services, API keys), [tools.md](tools.md) (agent tool registry), [hands-free.md](hands-free.md) (voice loop), [chat.md](chat.md) (inline media in chat).
