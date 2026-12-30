# Voice engines (Piper TTS + Vosk/neural STT)

**Last verified:** 2026-12-30 (3.27.2: downloaded Piper voices no longer kill
the process — `PiperOnnxMetadata` appends the `metadata_props` (`sample_rate`,
`n_speakers`, `language`, `comment`) upstream 1.5.0 exports lack, `tokens.txt`
drops multi-codepoint symbols (`aɪ`, `aʊ`, `ɔɪ`, `eɪ`, `oʊ`), old installs are
repaired in place by `prepareForRuntime`, and a fail-closed `validateRuntime`
check runs before `OfflineTts`; 3.27.1: Piper voice `.onnx` digests are the Hugging Face LFS content SHA-256 (`x-linked-etag`), not the `x-xet-hash` storage hash — every 63 MB download used to fail checksum verification; a checksum failure now has its own settings message instead of the network one. 3.27: default TTS engine is Piper, Cloud is opt-in and its default model is `gpt-4o-mini-tts`; cloud TTS — provider/model/voice pickers, on-demand catalogs, `CloudTextToSpeech` synthesis through the media providers; Piper voices — all five Russian voices in the catalog, per-voice download/verify/tokens, selection and fallback; 3.26: GigaAM v4 quality fix — 30 s windows, 1.2 s pause cut, speech-run predicate, decode worker thread)

Pots speaks and listens out of the box, offline, on Android. Two bundled
engines make that possible: **Piper** synthesizes the voice (Ирина is built
into the APK; four more Russian Piper voices are downloaded on demand), and
**Vosk** recognizes speech. A third recognition engine — the sherpa-onnx
**neural** model (GigaAM v4), downloaded on first use — is the most
accurate of the three on Russian. The system engines remain available as
alternatives in the settings.

## Speech output (TTS)

Settings → General → Озвучивание offers three engines:

- **Piper (офлайн)** — the bundled offline voice and the **default** engine:
  a fresh install (or an unreadable `tts_engine` value) speaks with Piper.
  Ирина ships in the APK; four more Russian voices download on demand.
- **Нативный (системный)** — the platform TTS through `nl.marc-apps:tts`,
  picked by hand in the settings.
- **Облачный (TTS)** — a cloud voice from a configured media service that
  exposes TTS models (PlusVibe / PlusVibeReserve / GPTunnel family). Cloud is
  always opt-in: the user switches to it by hand, and synthesis is paid and
  runs only on a button press or when the chat actually speaks.

A saved engine choice (`tts_engine`: `Native` / `Piper` / `Cloud`) is kept
across restarts exactly as the user left it; only a missing or unknown value
falls back to Piper.

### Piper voices: five Russian voices, Irina built in

`PiperVoiceCatalog` (`commonMain/.../speech/piper/PiperVoice.kt`) is the
single source of truth for the Russian voices. All five are medium-quality
22 050 Hz VITS voices from `rhasspy/piper-voices` on Hugging Face:

| id | UI name | onnx bytes | json bytes | onnx SHA-256 | json SHA-256 |
|---|---|---|---|---|---|
| `ru_RU-denis-medium` | Денис / Denis | 63 221 984 | 6 196 | `879bc365…ec3ce841` | `5891b945…d99b9eb` |
| `ru_RU-dmitri-medium` | Дмитрий / Dmitri | 63 221 984 | 6 197 | `9ed9941b…db05193a` | `c3741c9c…bd3fbe09` |
| `ru_RU-irina-medium` (bundled) | Ирина / Irina | 63 221 984 (upstream) | 6 142 (upstream) | `4b728cb7…4011fadd` | `f525573f…10d491f` |
| `ru_RU-natasha-medium` | Наташа / Natasha | 63 221 984 | 6 205 | `e8b6fda3…d9538b7e` | `f3d57933…6e64c` |
| `ru_RU-ruslan-medium` | Руслан / Ruslan | 63 221 984 | 6 216 | `0e1ca670…39681ffa` | `430d08eb…b13de1` |

The full digests live in the catalog (pinned). The onnx digests are the
Hugging Face LFS content SHA-256 — the `x-linked-etag` of the resolve
response. The resolve response also carries an `x-xet-hash` (a storage hash,
not a digest of the bytes); pinning that value made every download fail
verification, so the catalog test rejects those values explicitly. Each
voice's URLs follow
`https://huggingface.co/rhasspy/piper-voices/resolve/main/ru/ru_RU/<slug>/medium/<id>.onnx`
and `<id>.onnx.json`; the catalog tests assert the exact URLs, sizes and
SHA-256 values, and that only irina is `bundled`.

**Irina stays the default and is never downloaded or overwritten.** The
copy inside the APK (`androidApp/src/main/assets/piper/ru_RU-irina-medium/`,
onnx 63 149 192 B, json 4 765 B, tokens 899 B) is an older export than the
current upstream one: it has a 151-symbol `phoneme_id_map` with a bundled
`tokens.txt`, while the current upstream files have 166 symbols. A stored
`ttsPiperVoice` that is empty, unknown or not installed falls back to irina
(`PiperVoiceCatalog.effectiveVoiceId`), so the app never goes mute because
of a missing voice.

The other four voices are **never downloaded automatically**. Only an explicit
tap on «Загрузить» in Settings → General → Озвучивание starts a download
(`downloadPiperVoice` runs it on a dedicated thread; the card polls the state
like the STT model card, so no frame is blocked). `PiperVoiceDownloader`
(`jvmShared/.../speech/piper/PiperVoiceFiles.kt`) mirrors the STT downloader:
connect/read timeouts, up to three attempts, a `.part` file resumed with an
HTTP `Range` request from the byte it stopped at, a server that ignores Range
(answers 200) restarts the part, and both `Content-Length` and the pinned
SHA-256 are checked before the part is renamed into place. Cancel removes the
temporary install; a failed attempt keeps the `.part` so «Повторить» resumes.
Before the download starts, free space on the app's files volume must cover
the model plus json plus an 8 MB reserve.

Downloaded files live in `filesDir/piper/<voice-id>/` (on this device that is
the app's private files directory under `files/piper/<id>`): `<id>.onnx`,
`<id>.onnx.json`, generated `tokens.txt` and the `.verified` marker — which is
written **last**, after both digests matched, so a half-downloaded or
cancelled voice is never considered installed. `isInstalled` accepts a
downloaded voice only when the marker names the pinned digests and the model,
json and tokens are present at the expected sizes; the marker is cheap to
check from composition.

Upstream ships **no `tokens.txt`** for the voices, and sherpa-onnx needs one
to map phoneme ids. The app generates it from the downloaded `onnx.json`:
`PiperVoiceCatalog.tokensFromPhonemeIdMap` writes `<symbol><space><id>` per
line in `phoneme_id_map` order (the separator is a single **space**, not a
tab — the space symbol's line therefore begins with two spaces). Running the
same generator over the bundled irina json reproduces its `tokens.txt` byte
for byte (verified by `PiperBundledTokensTest`), which is how the format was
pinned. The 166-entry maps of the upstream voices need their own tokens, not
irina's.

**Symbols longer than one UTF-16 code unit are dropped.** The upstream 1.5.0
maps carry five English vowel clusters (`aɪ`, `aʊ`, `ɔɪ`, `eɪ`, `oʊ`,
`vowel_clusters`); sherpa-onnx's `ReadPiperTokens` requires every symbol to
be exactly one Unicode code point and otherwise calls `_Exit(-1)` — the whole
process dies and no Kotlin exception can catch it. Filtering them leaves
161 tokens for denis (`PiperDenisTokensTest`); irina's 151 single-codepoint
symbols are unaffected.

**Upstream models carry no ONNX metadata.** sherpa-onnx reads `sample_rate`
and `n_speakers` from the model's protobuf `metadata_props` and calls
`_Exit(-1)` when they are missing (`offline-tts-vits-model.cc: 'sample_rate'
does not exist in the metadata`). The bundled irina export (piper 1.0.0) has
them; the upstream 1.5.0 exports (denis, dmitri, natasha, ruslan) have no
metadata at all, which killed the app on the first utterance and on the
"Прослушать голос" test. `PiperOnnxMetadata`
(`jvmShared/.../speech/piper/PiperOnnxMetadata.kt`) appends the `metadata_props`
entries (field 14 of `ModelProto`, reused protobuf: tag `0x72`, varint length,
key field 1, value field 2) to the end of `$id.onnx` — protobuf allows
repeated fields anywhere, so the 63 MB graph is not re-serialized:

| entry | source in `onnx.json` |
|---|---|
| `sample_rate` | `audio.sample_rate` (22050) |
| `n_speakers` | `num_speakers` (1) |
| `language` | `language.name_english` (`Russian`) |
| `comment` | `piper` |

`installDownloaded` injects them after the checksum check and before the
`.verified` marker; `isInstalled` accepts a patched model whose size is
`sizeBytes` + the metadata block only when the tail matches the block derived
from its own json (a raw model of exactly `sizeBytes` still counts — that is
what 3.27.1 installed). **Already installed voices are repaired in place**
without re-downloading: `PiperVoices.prepareForRuntime` →
`PiperVoiceFiles.prepareForRuntime` runs before the engine is created
(`PiperTextToSpeech.ensureEngine`), appends the metadata only when
`sample_rate` is absent (a ~70-byte append, atomic `.meta.part` rename) and
regenerates `tokens.txt` (skipped when the bytes are already identical). The
`language` entry is `Russian`, the same value irina's metadata carries and
that `piperPhonemizeText` already accepts for the `ru` espeak voice, so no
language normalisation is needed.

Before the factory call the files are checked fail-closed by
`PiperVoiceFiles.validateRuntime`: the model bytes must contain `sample_rate`
and `n_speakers`, and `tokens.txt` must be non-empty with every line being
`<one code unit><space><integer>`. Anything else is logged with `Log.w` and
the engine returns `null` (the usual «voice not available» path) instead of
calling into sherpa-onnx and losing the process.

Irina (bundled) and the downloaded voices were validated on the host with
sherpa-onnx 2.0.4 (Python wheel, same version as the vendored AAR): the raw
denis model aborts with `EXIT=255` on missing metadata and on the `aɪ` token
line, while the patched model plus filtered tokens initialise the engine
(`sample_rate: 22050, num_speakers: 1`).

`PiperTts.shared(context, voiceId)` resolves the effective voice (chosen if
installed, otherwise irina) and caches one engine per voice id. The engine
loads on the first utterance: bundled assets are copied once into the files
dir (sherpa-onnx is called with `assetManager = null`, so it needs real
paths), downloaded voices are read straight from `files/piper/<id>/` with no
copy. Switching the voice in the settings closes the previous engine; a
deleted voice also drops its cached engine. Every consumer speaks with the
selected voice — chat, hands-free loop, overlay pill, cube dialogue
(`CoPhoneTts`), the settings «Прослушать голос» test, and the media studio's
local Piper synthesizer (`LocalTts.android.kt`), which used to be pinned to
irina.

Deleting a downloaded voice is offered only for downloaded voices (never for
bundled irina) and releases its cached engine; deleting the **active** voice
first switches the setting back to irina (`piperSelectionAfterDelete`), so the
selection never points at missing files. While a voice is downloading it is
not selectable and cannot be deleted (only «Отмена»). The settings card shows
all five voices with their name, status («Встроенный», «Загружен», «Не загружен · ~60 МБ»), progress 0–100 with
«Отмена», a clear error («Не удалось скачать — проверьте соединение и повторите»
for network failures, «Скачанный файл не прошёл проверку целостности — повторите
загрузку» when a downloaded file did not match its pinned SHA-256, or
«Недостаточно места») with «Повторить», and the actions of the current status. The «Прослушать голос»
button belongs to the voice that will actually sound; if the chosen voice is
not installed the card says «Выбранный голос не загружен — звучит Ирина».

Text is phonemized with espeak-ng (the `piper-phonemize` library) and
synthesized by the sherpa-onnx runtime, streaming audio as it is produced, so
stop and barge-in cut the speech mid-sentence. The speaking rate follows the
rate slider in the settings; pitch does not apply to Piper. The streaming
callback is an explicit class (`StreamingCallback`), never a lambda: the
sherpa-onnx JNI finds it with `GetMethodID(cls, "invoke",
"([F)Ljava/lang/Integer;")` on the callback's own class, and R8 strips that
specialized method from lambdas, which aborts the process. A keep rule in
`composeApp/proguard-rules.pro` protects it in release builds.

### The cloud voice (3.27)

The Cloud card picks a provider, a model and a voice; the selected triple is
stored in `AppSettings` (`tts_cloud_service_instance_id`, `tts_cloud_model`,
`tts_cloud_voice`). The provider list is built from the **capability**, not
from fixed service ids: `MediaProvider.supportsTts` is `true` for PlusVibe,
PlusVibeReserve and Gptunnel, and `ttsServiceChoices` keeps only configured
service instances whose provider reports it. Zero candidates → the card says
«Добавьте сервис с TTS в Настройки → Сервисы»; one → it is shown and used
automatically; several → a dropdown. A saved instance that no longer exists
falls back to the first suitable one. The provider list and the effective
choice are recomputed whenever the service list changes (add/remove/reorder in
Настройки → Сервисы), so edits there reach the card without a restart; the
saved model and voice are dropped when the effective provider changes.

Catalogs are **not** fetched when the screen opens. `Загрузить модели` calls
`provider.listModels(apiKey)` and keeps models where `kind == Audio`,
`task` is `tts` (case-insensitive), `generationAvailable != false` and at
least one select parameter offers voice options; clone models whose `voice` /
`voice_id` is free text, dialogue models without options and non-TTS audio
(music, ASR) are never offered. `Загрузить голоса` refreshes the catalog of the
same provider (the button is the reload), takes the chosen model's card and
extracts the voice parameter: key `voice` when present, otherwise the first
key containing `voice` with options — so the aggregated `tts` model uses its
3-value `voice` list and never mixes in `gemini_voice`/`minimax_voice`. The
saved voice is kept while listed, otherwise the model's default or the first
option. Changing the provider resets model, voice and both lists; changing the
model resets the voice and its list.

The default cloud model is `DEFAULT_CLOUD_TTS_MODEL = "gpt-4o-mini-tts"` — the
cheapest OpenAI GPT-4o TTS in the PlusVibe catalog (label «OpenAI
gpt-4o-mini-tts», 0.07 ₽ / 1000 characters; the catalog has no separate
`gpt-4o-tts` model). On every catalog load `resolveCloudTtsModel` picks, in
order: the saved model when the fresh catalog still lists it; else
`gpt-4o-mini-tts` when the chosen provider offers it; else the first offered
TTS model. The settings screen starts with whatever model is saved (empty on a
fresh install) and never fetches a catalog until the user presses `Загрузить
модели`.

Synthesis (`ui/tts/CloudTextToSpeech.kt`) re-reads the target on every call,
caches the provider catalog per `instance:model` for the lifetime of the engine
(`App` recreates it when engine/provider/model/voice change or the configured
service list revision bumps, so a service added or removed mid-session takes
effect at once), builds a
`MediaJobRequest` with the voice under its own key verbatim and
`response_format = mp3` when the model offers an mp3 option (otherwise the
provider default), then runs the same quote-then-submit path as the media
studio (`quoteBeforeSubmit`): a quote only when the model is metered or the
provider quotes every job, `quoteId`/`maxPriceRub` passed to submit, polling
with 1 s → 3 s backoff that checks cancellation, `downloadResult` on success.
A provider/network error is logged and returns control — it never crashes the
chat and never falls back to another voice. When Cloud is chosen but no
target is configured (or playback is unsupported on the platform), the engine
resolves to `null`: the chat's read-aloud calls become silent no-ops instead of
speaking with the platform voice, and the settings card says
«Выберите модель и голос, чтобы включить облачную озвучку».

Long answers are cut inside the engine to `MAX_CLOUD_SPEECH_CHUNK_CHARS = 1000`
by sentence boundaries with a word-boundary fallback for an over-long
sentence; `say` blocks until a piece finishes, and `stop()` bumps
`stopGeneration`, cancels the in-flight job and pauses playback, so the next
chunk is never synthesized. Playback goes through `MediaAudioEngine`
(desktop JLayer/WAV, Android `MediaPlayer`; iOS/wasmJs have no embedded player
and report `isSupported = false`). The rate/pitch sliders are hidden for the
cloud voice because the provider renders the voice as-is, and the card says
so. `Проверить голос` is the only button that synthesizes without the chat —
a paid request fired only by the user's press; its result/error shows on the
card.

### Scope and fallback

Piper is Android-only in this phase. Everywhere else, and whenever no Piper
voice (not even the built-in irina) can be loaded, the app silently falls
back to the system voice — a Piper setting never leaves the app mute, so the
default Piper engine speaks with the platform voice on desktop and iOS. When
Piper is the chosen engine, the cube dialogue (`audio_down` packets for the
companion device) is synthesized with Piper as well, falling back to the
system engine if Piper fails. Cloud is deliberately different: an unconfigured
or failed cloud voice is **not** replaced by another voice.

**Not verified on a physical device in 3.27/3.27.2:** downloading a real
63 MB voice from Hugging Face over HTTPS and hearing the synthesized audio on
the phone are covered by unit tests (a local test server with tiny models) and
by the Kotlin compile/APK build only — the device run is not permitted for
these tasks. The 3.27.2 metadata/tokens fix was verified on the host against
the real `ru_RU-denis-medium.onnx` with sherpa-onnx 2.0.4 (same version as the
vendored AAR): the raw model aborts with `EXIT=255`, the model patched by
`PiperOnnxMetadata` plus the 161-line `tokens.txt` initialises
(`sample_rate: 22050, num_speakers: 1`), while a full synthesis through the
Python wheel needs a phoneme path the app does not use. The pinned upstream
json sizes and SHA-256 values were verified against Hugging Face on
2026-12-28 (the five json files fetched and hashed), and the onnx sizes by
`Content-Length`/`x-linked-size`; the onnx digests were taken from the task's
verified catalog. The format of generated tokens matches the bundled file
byte for byte. The first real device utterance with a downloaded voice remains
the acceptance step for the owner.

## Speech recognition (STT)

Settings → General → Распознавание речи (directly under Озвучивание) picks
the engine and, for the two offline engines, the model:

- **Vosk (офлайн)** — the default. The small Russian model ships inside the
  APK and is unpacked on first use, so recognition works with no network.
- **Нейро (GigaAM v4)** — the sherpa-onnx engine with a Russian GigaAM v4
  transducer (RNNT) model with punctuation and capitalisation: the most accurate
  of the three on Russian, and it adds no native code, because the runtime is
  already in the APK for Piper. The model is **not** in the APK — it is
  downloaded from the internet on first use and verified before it is used.
- **Системное** — the device's own recognition service.

Three Vosk models are selectable:

| Model | Language | Source | Size |
|---|---|---|---|
| `vosk-model-small-ru-0.22` | Russian | bundled in the APK (default) | ~45 MB |
| `vosk-model-small-en-us-0.15` | English | downloaded on first use | ~40 MB |
| `vosk-model-ru-0.42` | Russian, high accuracy | downloaded on first use | ~1.8 GB |

Downloads resume per file, verify the zip while unpacking and install into the
app's files directory. The hands-free loop and every other recognizer consumer
pick up the chosen engine and model the next time a session starts.

### The neural model

One model is selectable: `gigaam-v4-rnnt-punct-int8`, a Russian GigaAM v4
transducer (RNNT) export **with punctuation and capitalisation**, ~236 MB
installed, living in `filesDir/stt/<model-id>/`. The earlier GigaAM v3 models
(punctuated and plain) were removed in 3.25; a stored v3 id is normalised to
the v4 id on read in `AppSettings` and in `SherpaSttModels.model()`.

| Model | Task / features | Source (pinned revision) |
|---|---|---|
| `gigaam-v4-rnnt-punct-int8` (default and only) | transducer (RNNT), 64-bin mel, punctuation + capitalisation | `csukuangfj/sherpa-onnx-nemo-transducer-punct-giga-am-v4-ru-en-2026-11-28` @ `963201ca6ea635f0c37efa8b1d1ab62f9b47cdb1` |

The model is four files — `encoder.int8.onnx` (240 077 125 B),
`decoder.onnx` (4 600 143 B), `joiner.onnx` (2 712 927 B) and `tokens.txt`
(9 982 B) — fetched from the Hugging Face mirror of the upstream sherpa-onnx
release at a pinned commit, with the size and SHA-256 of every file pinned in
`SherpaSttModels.kt`. The recognizer parameters live in the pure-Kotlin
`SherpaSttConfig.GigaAmV4` (`commonMain/.../speech/SherpaSttConfig.kt`):
`sampleRateHz = 16 000`, `featureDim = 64`, `numThreads = 2`,
`modelType = "nemo_transducer"`, `decodingMethod = "modified_beam_search"`,
`maxActivePaths = 2`, `blankPenalty = 0`, `dither = 0`; Android maps them into
`OfflineRecognizerConfig` (transducer encoder/decoder/joiner + tokens, asset
manager null). The values were re-checked by A/B against greedy/beam 4/8,
blank penalty −1…+2, 1/2/4 threads and tail padding in 3.26 — see
`stt-tts-engines.md` «Implementation status (3.26)».

The card shows the size **before** the download, a progress bar with `Отменить`
while it runs, and `Удалить` once the model is installed. A dropped connection
resumes with an HTTP `Range` request from the byte it stopped at; a checksum
mismatch deletes the file and starts it over, so a half-downloaded model can
never be marked installed. Legacy `filesDir/stt/gigaam-v3-*` directories are
deleted only after the v4 install has verified; until then they simply sit
unused (the runtime never reads them and the bundled Vosk keeps offline
recognition working).

`Проверить на микрофоне` records three seconds and transcribes them with the
selected engine, through the same routing and the same decode path the dialogue
uses — the button answers «will this work when I speak to Потсик», not «does
some engine work».

### Which engine actually runs

One function decides for every consumer — the hands-free chat, the overlay pill
and dictation:

| Situation | Engine |
|---|---|
| Vosk or System selected | as picked |
| Neural selected, model installed, ≥ 700 MB free RAM | Neural |
| Neural selected, model not downloaded | **Vosk**, and the card says «Модель не скачана — пока распознаёт Vosk» |
| Neural selected, model installed, < 700 MB free RAM | **Vosk**, and the card says «Мало свободной памяти — пока распознаёт Vosk» |

Vosk is the fallback because its model ships with the app; the system
recognizer may need the network, so it is never a silent substitute. The
fallback is not silent either: the settings card renders the reason before the
user taps the microphone.

The decision is re-read at **every session start**, not once when the screen is
built: `SessionRoutedSpeechToText` swaps the engine when the answer changed, so
a model downloaded while the chat or the pill is open is used by the next
phrase instead of after a restart.

The neural engine is an **offline full-context** recognizer — it transcribes a
phrase that has already ended, so there are no word-by-word streaming partials.
Since 3.26 the session is built around that instead of cutting it the way a
streaming engine is cut:

- **Windows.** A segment grows to the whole utterance up to **30 s** (≈960 KB
  PCM) and is closed by its own silent state: a phrase pause of **1.2 s**
  after at least 4 s of speech, or the 30 s limit. The limit cut prefers the
  last real pause (≥ 120 ms of silence that has speech before it) before it,
  so words are not split; only speech with no pause at all falls back to the
  quietest 20 ms frame in the last 3 s. The old 300 ms pause / 12 s limit
  mangled boundaries (GigaAM v4 is trained on a complete utterance).
- **A window without a speech run is never decoded.** The predicate is a
  **speech run**: ≥ 6 consecutive 20 ms frames with RMS ≥ `silenceRms = 250`
  (120 ms). A window/segment without one is committed/finalised as `""`
  without a decoder call: GigaAM v4 answers 0.2–2.5 s of room noise with
  «Okay.»/«Yeah.», which used to become an extra word at the end of a phrase.
  «Every frame below 250» was not enough: in brown noise (RMS 150) single
  outliers above 250 land in almost every 2 s window (max run 4 in 120 s,
  max run 1–2 in a 2.2 s tail) and the tail was decoded again. A segment
  without a speech run is dropped at the memory limit instead of being cut
  (the old limit cut produced 20 ms windows on every 64 ms chunk — 1408
  decodes in 120 s of silence; 0 now on room noise with outliers).
- **Decode off the microphone thread.** The read loop only queues 2 KB PCM
  chunks (~4 min bounded queue); a separate decode thread feeds
  `StreamingDictationSession`. A slow decode adds latency, never dropped audio
  — decoding inline on the read loop was the instability source.
- **Partial preview.** The word-level preview updates at 1 s, then 2, 4, 8,
  16 s of the segment (the step grows with the window so partial decoding
  costs about RTF); the last word is held back, and partials never commit
  text. Partials on a silent prefix are skipped. `onFinalPcm` decodes the
  remainder on the same worker thread.
- **End of speech** still uses Vosk's rules (3 s of silence, 120 s cap), and
  `stop()` lets the queued tail finish; `cancel()` discards it. Continuous
  sessions (Пин) and manual dictation get finished fragments through
  `onSegment` as before.

Decode cost on the desktop CPU (2 threads): RTF ≈ 0.18–0.22 for 11–60 s of
speech; the phone has not been measured yet. The first hypothesis on screen
appears after 1 s of speech, but while a long window is being decoded the
preview lags behind live speech — the audio is queued, not lost.

## Size and licensing

Bundling both engines makes the debug APK about 234 MB (voice ~63 MB, Vosk
zip ~45 MB, native runtime libraries for four ABIs ~120 MB). The neural model
adds nothing to the APK: its runtime is the same sherpa-onnx AAR Piper already
links, and the model itself is a download.

| Component | Version | License |
|---|---|---|
| sherpa-onnx runtime (vendored AAR, `composeApp/libs/`) | 2.0.4 | Apache 2.0 |
| piper-phonemize (JitPack `com.github.csukuangfj.piper-phonemize`) | v1.5.9 | **GPL v3.0** |
| Piper voice `ru_RU-irina-medium` | — | MIT (Piper voice; dataset RHVoice — license marked unknown in its model card) |
| Piper voices `ru_RU-denis-medium`, `ru_RU-dmitri-medium` (downloaded, not in APK) | upstream 2026-12-28 | Piper voice; dataset OHF-Voice/voice-datasets, CC0 |
| Piper voice `ru_RU-natasha-medium` (downloaded, not in APK) | upstream 2026-12-28 | Piper voice; dataset SOVA TTS, CC BY 4.0 |
| Piper voice `ru_RU-ruslan-medium` (downloaded, not in APK) | upstream 2026-12-28 | Piper voice; dataset Ruslan corpus, CC BY-NC-SA 4.0 (**non-commercial**) |
| vosk-android | 0.3.47 | Apache 2.0 |
| Vosk models | 0.22 / 0.15 / 0.42 | Apache 2.0 |
| GigaAM v4 transducer model (downloaded on first use, not in the APK) | 2026-11-28 | MIT |

Note the GPL: `piper-phonemize` is GPLv3, and Pots links it on Android. That
is compatible with Pots because the app itself is open source and the combined
work stays under compatible terms, but keep this in mind for any proprietary
redistribution of the Android build.

## Key Files

| File | Purpose |
|---|---|
| `composeApp/src/commonMain/.../ui/tts/PotsTextToSpeech.kt` | Engine-independent speaking interface + engine resolution |
| `composeApp/src/commonMain/.../ui/tts/SpeechChunks.kt` | Long-answer chunking shared by all engines (native 3000, cloud 1000) |
| `composeApp/src/commonMain/.../ui/tts/CloudTextToSpeech.kt` | Cloud TTS engine: catalog lookup, quote→submit→poll→download, chunking, playback, stop/close |
| `composeApp/src/commonMain/.../media/CloudTtsCatalog.kt` | Cloud TTS catalog rules (`cloudTtsModels`, voice key/options, `buildCloudTtsOpts`, `CloudTtsSettings`) |
| `composeApp/src/commonMain/.../media/MediaJobRunner.kt` | Shared quote-before-submit helper and `runMediaJob` poll loop for the media studio and cloud TTS |
| `composeApp/src/commonMain/.../ui/settings/CloudTtsSettings.kt` | Cloud TTS settings UI: provider/model/voice pickers, load/test buttons, statuses |
| `composeApp/src/commonMain/.../media/MediaServiceResolver.kt` | `ttsServiceChoices` / `activeTtsService` / `pickTtsService` — provider selected by `supportsTts` |
| `composeApp/src/commonMain/.../App.kt` | Rebuilds the cloud engine when the engine/provider/model/voice settings or the configured service list revision (`AppSettings.configuredServicesRevisionFlow`) change |
| `composeApp/src/androidMain/.../speech/piper/PiperTextToSpeech.kt` | Piper engine: sherpa-onnx + phonemizer + audio streaming (`StreamingCallback` must stay an explicit class for JNI), shared per voice id with fallback |
| `composeApp/src/androidMain/.../speech/piper/PiperVoices.kt` | Device owner of Piper voices: bundled assets copy, installed check, download state, delete |
| `composeApp/src/commonMain/.../speech/piper/PiperVoice.kt` | Catalog of the five Russian voices (pinned URLs/sizes/SHA-256), `tokens.txt` generator, effective-voice fallback |
| `composeApp/src/jvmShared/.../speech/piper/PiperVoiceFiles.kt` | Resumable downloader + atomic verified install (`.part` → sha256 → metadata → tokens → marker last), `prepareForRuntime` repair of old installs, `validateRuntime` fail-closed guard before sherpa-onnx |
| `composeApp/src/jvmShared/.../speech/piper/PiperOnnxMetadata.kt` | Protobuf `metadata_props` append (`sample_rate`, `n_speakers`, `language`, `comment`) for upstream Piper exports without metadata |
| `composeApp/src/commonMain/.../ui/settings/PiperVoiceSection.kt` | Piper voice list UI (statuses, download/cancel/retry/delete, test, fallback notice) + expect hooks |
| `composeApp/src/androidMain/.../ui/settings/PiperVoiceSection.android.kt` | Android actuals: options from disk, download on a background thread, cancel, delete |
| `composeApp/proguard-rules.pro` | Keep rules for sherpa-onnx, piper-phonemize and the streaming callback |
| `composeApp/src/commonMain/.../ui/settings/PiperVoiceTest.kt` | The Settings "test the voice" button backend |
| `composeApp/src/commonMain/.../ui/settings/GeneralSettings.kt` | Engine cards and TtsSection wiring |
| `composeApp/src/androidMain/.../media/LocalTts.android.kt` | Media studio local Piper synthesis with the selected voice |
| `composeApp/src/androidMain/.../speech/vosk/VoskModels.kt` | Vosk model registry, asset install and download |
| `composeApp/src/androidMain/.../speech/sherpa/SherpaSttModels.kt` | Neural model registry (pinned URL/size/SHA-256), resumable download, verified install, recognizer cache, config builder |
| `composeApp/src/commonMain/.../speech/SherpaSttConfig.kt` | Pure-Kotlin sherpa recognizer parameters (A/B-chosen: 64 mel, beam 2, 2 threads, zero penalties) |
| `composeApp/src/commonMain/.../handsfree/StreamingDictation.kt` | Offline-window session: `DictationSegmentPolicy` (30 s / 1.2 s pause), segmentation, partial cadence, text commits |
| `composeApp/src/commonMain/.../handsfree/SpeechEngineRouting.kt` | The single engine decision (model present? enough memory?) shared by every consumer |
| `composeApp/src/androidMain/.../handsfree/SherpaSpeechToText.kt` | Neural recognizer (capture thread + decode worker thread, phrase buffering, offline decode) |
| `composeApp/src/androidMain/.../handsfree/AudioPcm.kt` | Microphone level and PCM→float conversion shared by the offline engines |
| `composeApp/src/commonMain/.../ui/settings/SttMicTest.kt` | The Settings «проверить на микрофоне» button backend |
| `composeApp/src/androidMain/.../handsfree/VoskSpeechToText.kt` | Vosk-backed recognizer (audio capture + endpointing) |
| `composeApp/src/androidMain/.../companion/cophone/CoPhoneTts.kt` | Cube dialogue TTS, Piper-first with system fallback |
| `composeApp/libs/sherpa-onnx-2.0.4.aar` | Vendored sherpa-onnx Android runtime |
| `androidApp/src/main/assets/piper/ru_RU-irina-medium/` | Bundled voice (onnx, tokens, config) |
| `androidApp/src/main/assets/vosk/vosk-model-small-ru-0.22.zip` | Bundled default Vosk model |
