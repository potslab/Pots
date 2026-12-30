# Hands-Free Voice Mode

**Last verified:** 2026-12-30

Hands-Free turns the chat into a spoken dialogue: the app listens, sends what it heard, waits for the agent, speaks the answer and listens again. The user never has to touch the screen for the whole round trip.

## Concepts

### Voice mode

On a supported platform, the empty chat offers an animated circular voice button. Once a conversation has begun, a toggle also appears in the top bar next to speech output; it remains visible while voice mode is active even before the first message. Voice controls are only shown on platforms that have a speech recognizer — currently Android.

### Continuous session («Пин»)

The opposite of the loop: a session that ends when the user says so, records a
transcript for minutes and structures it into events, tasks and notes afterwards.
It lives in the capsule's fourth action, its own bubble and a card in the chat,
and it has its own document — `docs/features/pin-session.md`. What matters here
is the boundary between the two: they share one microphone and one recognizer, so
«Пин» refuses to start while a turn is in progress, and the voice button refuses
while a session runs.

### Recognition engines

Settings → General → Speech recognition picks the engine:

- **Vosk (offline)** — the default. The Russian small model ships inside the app, so recognition works with no network at all. Vosk streams the microphone itself and reports the end of an utterance through its own endpointer. More models (English small, a large Russian one) can be selected and are installed on first use.
- **System** — the device's own recognition service. Depending on the device it may need the network or a downloaded language pack.

The chosen engine and model are picked up by the loop the next time the chat opens the recognizer.

### Limits of the system recognizer

The system engine is not ours: its silence thresholds, whether it needs the network, and whether it delivers partial results at all are implementation-defined and differ per device and per vendor ROM. What the user can see:

- The session may end on its own after a pause that is shorter or longer than the 3.0 s the loop uses. The text recognised so far is still handed over, and the composer keeps it either way.
- `onRmsChanged` is the only level signal. On some devices it is coarse, so the wave is less lively than with Vosk.
- A session that stops answering is failed by the loop's inactivity watchdog after 15 s and reported as «Распознавание не отвечает».
- `ERROR_SPEECH_TIMEOUT` means the user said nothing in time: it is reported as «Ничего не расслышал», not as a failure, and the microphone reopens by itself.
- `ERROR_NETWORK`, `ERROR_NETWORK_TIMEOUT` and `ERROR_SERVER` mean the engine exists but its service could not be reached — no network, or the vendor's server failed. They are reported as «Сервис распознавания недоступен»; «нет распознавания на устройстве» stays for the loop's own `isRecognitionAvailable` check, which is a different situation with a different next step.

Vosk has none of these limits: it owns the microphone, measures the level from the PCM buffer it is already reading, and its endpoint no longer ends the session.

### The speaking voice

The loop speaks through the same engine the chat uses (Settings → General → Озвучивание): the bundled offline Piper voice when it is selected, otherwise the system voice. See `docs/features/voice-engines.md`.

### The loop

The loop is a small state machine with six states:

| State | What happens |
|---|---|
| Idle | The mode is off. |
| Listening | The microphone is open. The running transcript goes into the composer, and the recording indicator above it shows the level, the timer and the state. |
| Thinking | The transcript was sent; the agent is working on it. |
| Speaking | The agent's reply is being spoken. |
| NoMatch | Nothing was recognised. Shown for two seconds, then the microphone reopens by itself. |
| Error | The session failed (no recognizer on the device, no permission, an unreachable recognition service, or a recognizer that stopped answering). The recognised text stays in the composer and the indicator offers «Повторить». |

The cycle is: listen → send → wait → speak → listen. The transition back to *Listening* happens when the speech has finished, so the microphone is open again the moment the agent stops talking. Long replies are split into platform-sized chunks (under 3,000 characters) and spoken in order; this avoids the Android TTS input limit that previously cut long answers short and dropped the loop back to listening mid-reply.

**No hold-back window (3.23, archi).** The final transcript is sent the moment the engine hands it over — once. The 3,000 ms budget is entirely the engine's end-of-speech silence (`RecognitionProfile.endOfSpeechSilenceMs`); there is no extra `SUBMIT_WINDOW_MS` hold. A late second `onResult` from the closed session is dropped by the session-id guard, so one session sends exactly once. `startManual()` opens the microphone with `RecognitionProfile.ManualDictation` (no end-of-silence, no auto-send, no inactivity watchdog): the engine's result only updates the transcript, and only an explicit `sendNow` sends. `finishListening()` (both dialogue and manual) stops the engine gracefully (`stop()`, not `cancel()`), so the held last word is decoded and lands in the transcript asynchronously, and leaves the text in the field without sending. `ManualDictationController.stopAndKeep()` returns the transcript known at stop time; `stopAndKeepAndAwait()` waits for the engine's final `onResult` (or returns the accumulated transcript on timeout) when the caller needs the guaranteed tail.

**Streaming local STT.** The offline window decoder Sherpa/GigaAM feeds `StreamingDictationSession`: PCM is held as one current segment plus the `committed` text of closed segments, and decoded every `stepMs` of new speech, so the first stable-prefix hypothesis appears within 1–2 s of continuous speech. A segment is closed either by a natural pause (after `minSegmentMs` the trailing silence reaches `trailingSilenceMs` and the cut goes into that silence) or by the `maxSegmentMs` ceiling (the cut goes through the quietest 20 ms frame of the last `cutSearchMs`). Cuts land on a PCM16 frame boundary, so no word is ever sliced between segments. The left part is decoded **once** and its full text is appended to `committed`; the right part starts the next segment — there is no overlapping audio and no text merge, so each sample reaches the transcript exactly once (this is what removes the word/phrase repeats long recordings used to accumulate past ~30 s). The last (unclosed) word is held back, and tail finalisation closes it exactly once and idempotently. Manual dictation asks the profile for 15 s segments (`RecognitionProfile.ManualDictation.segmentMs`), so a long voice note is cut into ~15 s chunks while dialogue sessions keep the engine default; the WAV stays one file and the transcript one text. Segments for the continuous recorder are deltas only (new words with their own span), never the accumulated transcript, so `SegmentGate` does not glue duplicates. A delta shorter than the gate's sentence thresholds (2 words / 8 characters) is accumulated until it is gate-compatible; the final tail goes out as a delta too and a short one is glued into the previous sentence by the gate's continuation rule (a filler-only fragment is dropped before the glue). Engines that read the profile honour `maxSessionMs` as the «забыл выключить» cap: Sherpa, Vosk Android and Desktop Vosk finalise the session when the captured audio reaches it (0 disables the cap).

### The recording indicator

A strip sits directly above the composer (in `ChatModeScreen`, above `QuestionInput`) and is composed only while a session is running — *Listening*, *Speech detected*, *Finalising*, *Sending*, or an *Error* the user has not dismissed yet. It exists because the mode must never be silent about what it is doing, and must never drop text it has already recognised.

**What it contains**

| Part | Specification |
|---|---|
| Sound wave | 16 bars, 3 dp wide, 2 dp apart, 2–28 dp high, fully rounded caps. Heights come from the real microphone level, not from a canned animation: `SpeechToText` publishes RMS (Vosk, computed from the PCM read loop) or `onRmsChanged` dB (system engine). One bar ≈ 64 ms of audio, kept in a 16-slot ring buffer. Attack ≈ 90 ms, release ≈ 260 ms (25 % per frame), so the wave follows the voice and does not strobe on silence. |
| Timer | `m:ss` (`0:07`, `1:23`), `FontFamily.Monospace`, 20 sp, `PotsRecordingColors.led` — the LED-clock look without a shadow: a glow needs its own draw layer per digit and reads worse on an OLED black background. |
| State line | One short word — see the state table below. In *Error* the reason follows on a second line, `bodySmall`, `colorScheme.error`. |
| Live text | The running transcript, one line, `bodySmall`, `onSurfaceVariant`, ellipsis. The full text lives in the composer: the transcript is written into the field as it is recognised, replacing only the stretch dictation itself wrote, so text typed during the session survives and the field and the strip never disagree. |
| Actions | Three icon-only buttons, 48×48 dp targets, 8 dp apart, vector icons only (no emoji). |

**States and what the user sees**

| State | Strip | Wave | Timer | Actions |
|---|---|---|---|---|
| Listening | «Слушаю…» | flat, `waveIdle` | runs | restart · stop-and-keep · send |
| Speech detected | «Записываю…» | live, `wave` | runs | restart · stop-and-keep · send |
| Finalising | «Распознаю…» | flat, `waveIdle` | frozen | — (buttons disabled) |
| Sending | «Отправлю — тап отменит» | hidden | frozen | — (none) |
| Error | «Ошибка записи» + reason | hidden | frozen | retry · stop-and-keep · restart |

The strip has no *idle* state of its own: when the session ends the strip leaves the composition and the composer returns to normal, with the recognised text already in it.

**Actions** (icon only; the label below is the `contentDescription`)

| Icon | `contentDescription` (ru) | Effect |
|---|---|---|
| `ic_restart_dictation` (new vector: undo arrow), tinted `colorScheme.error` | «Отменить и начать заново» | Drops the text dictated in this session, restores the field without it (the draft typed before or during the session stays), and opens a new session at once. |
| `ic_mic_done` (new vector: mic + check) | «Остановить и вставить текст в поле» | Ends the session, keeps the text in the field, sends nothing. |
| `ic_send`, tinted `colorScheme.primary` | «Отправить сейчас» | Ends the session and submits the field text immediately. Disabled while the field is empty — an enabled button that does nothing is worse than a visibly disabled one. |
| `ic_refresh`, tinted `colorScheme.primary` (Error only) | «Повторить» | Opens a new session; the text stays in the field. |

In *Error* the strip offers three actions, not the four of a live session: retry, stop-and-keep (so the text can be left in the composer and the mode switched off) and restart. «Отправить сейчас» is not there because the composer's own send button is already one tap away and the text is not going anywhere.

The composer's own send button is the same path while the loop runs: `HandsFreeController.sendComposerText` closes the session and sends the field text, so the phrase leaves exactly once. Sending it straight to the chat left the session listening, and its final result sent the same phrase a second time a few seconds later. With the loop off the button sends through the chat as usual.

**Timing — the rules that make long dictation work**

- **No phrase-length limit.** The inactivity watchdog introduced for the dead-service case stays, but it measures *inactivity*, not phrase length: it fires only when no callback and no above-threshold audio have arrived for `LISTEN_TIMEOUT_MS` (15 s), and every partial result, every `onBeginningOfSpeech` and every audio frame above the speech threshold re-arms it. A session in which the user is talking is never cancelled by a timer.
- **One microphone at a time.** Session state belongs to the attempt, not to the engine: a superseded attempt keeps its own cancellation even when it was still installing or loading the model when the next one started, so it never comes back to open a second `AudioRecord`.
- **The engine's own endpoint is not the end of the session.** Vosk ends an utterance after a short trailing pause and used to close the microphone there, so the rest of a long phrase was never recorded. Its endpoint now only means "this segment is final": the segment's text is appended to the running transcript and the same session keeps listening. The system recognizer behaves the same way from the loop's point of view — it may end its own session, but nothing in the loop ends it while speech is being reported.
- **End of speech is silence, not a clock.** 3.0 s of audio below the speech threshold (level < 0.25 on the engines' 0..1 scale) finalises the utterance. 3.0 s is chosen because the bundled Vosk model is configured with trailing-silence rules of 0.5 / 1.0 / 2.0 s, so anything at or below 2 s would split a sentence at its first comma; 5 s is where a user assumes the microphone died. 3.0 s survives a normal intra-sentence pause and still feels immediate.
- **Absolute cap.** 120 s of continuous speech finalise and send the utterance, so the microphone is not held forever. Vosk itself restarts its decoder after 20,000 frames (≈ 600 s), so 120 s is well inside the engine's own limit.
- **Nothing is dropped.** Every exit path keeps what was recognised: silence, the cap and the stop button leave the text in the field, an error leaves the text in the field, and only the explicit «Отменить и начать заново» discards it — that is the user's stated intent.
- **Initial silence.** 8 s without a single above-threshold frame ends the session as *NoMatch* («Ничего не расслышал»), the two-second notice is shown and the microphone reopens.

**Colours — tokens, never raw hex in the component**

| Token (`potsRecordingColors()`) | Dark | Light | Used for |
|---|---|---|---|
| `wave` | `#00FF66` | `#00802B` | live wave bars |
| `waveIdle` | `wave` at 30 % | `wave` at 30 % | flat wave, Finalising |
| `led` | `#7CFFB2` | `#00663A` | timer digits |
| `surface` | `surfaceVariant` at 55 % | `surfaceVariant` at 70 % | plate fill (glass) |
| `border` | `primary` at 35 % | `primary` at 35 % | 1 dp plate border |

The tokens live in `ui/Theme.kt` rather than in the component so the overlay in 3.21.5 draws the same neon instead of copying hex values.

Contrast (WCAG 2.1, measured): wave on `surface` 12.3 : 1 dark / 4.6 : 1 light, LED digits 13.3 : 1 dark / 6.3 : 1 light — above 4.5 : 1 for text and far above 3 : 1 for non-text, so the wave and the digits stay readable without relying on colour alone (the state line is always text).

The plate is glass by fill, border and radius, not by blur: `Modifier.blur` is a no-op below Android 12, so legibility must not depend on it.

**Accessibility**

- Every icon button is a 48×48 dp target with a `contentDescription`; nothing is conveyed by colour only — the state is always a word, the error always a sentence.
- The state line is a `liveRegion = LiveRegionMode.Polite` node, so a screen reader announces «Слушаю…» → «Записываю…» → «Распознаю…» and any error without stealing focus.
- The timer carries `contentDescription = «Длительность записи 0:07»` and its announcement is quantised to 5 seconds — a per-second announcement would flood the screen reader.
- The wave is decorative for a screen reader (no semantics) because the same information is in the state line; it is not the only signal of anything.
- The bars ease with `animateFloatAsState`, which follows the platform animation scale: with animations switched off they snap to each new level instead of easing, so reduced motion still shows real data without motion.

### Barge-in

The agent can be interrupted while it is speaking. Tapping the voice button in the *Speaking* state cuts the reply off at the word and reopens the microphone; the user can then answer instead of waiting for the agent to finish. In every other state the button starts or stops the mode.

Recognizer and synthesizer never run at the same time. That is deliberate: with the microphone open while the agent talks, the recognizer transcribes the agent's own voice, and the agent then interrupts itself. Stopping the speech before opening the microphone is what makes the interruption predictable.

**One microphone, one speaker (3.27.2).** The rule holds in both directions and in every voice mode, not only on barge-in. `HandsFreeController` keeps one flag for "the STT session is open and capturing" (`isCapturing`), set and cleared on every session entry/exit. Any speech — a reply that arrives while the loop listens (a main answer, a crowd auto-turn, a manual play of a message) — first closes the live session (`cancel`, recording plate cleared) and only then starts TTS; late callbacks of the closed session are dropped by the session-id guard, so the assistant's own voice can never become the next request. After the speech the loop returns to *Listening*. A new reply cancels the previous speech job, and a cancelled job never reopens the microphone (cancellation is rethrown, not swallowed). The two-second *NoMatch* window is part of the same rule: speech annuls the pending reopen (and so do stop, pause and any new session), so the microphone can never come back by timer in the middle of a spoken reply — after the speech the loop listens again through its normal path. Starting speech clears the recording plate in every phase, including the *NoMatch*/*Error* notice with its «Повторить»/«Заново» buttons — those buttons open the microphone, so they are not on screen while the assistant talks. Every entry that opens the microphone (`resume`, `restartListening`, `resumeListening`, `interrupt`, `interruptAndListen`, a new session) goes through one place: `listen()` silences the synthesizer first (`silenceSpeech` cancels the speech job and calls `textToSpeech.stop()`), and only then starts the recognizer, so no tap can bring the microphone back over a voice. Stop silences the synthesizer the same way. Switching chips releases the microphone by the actual owner (`closePotsVoiceMicrophone`): a loop started off the platform (assist gesture, Quick Settings tile) lives with `mode == Off`, and `potsVoiceSelect(..., loopActive)` still emits `CloseMicrophone` before any chip opens its microphone, so the note cannot start a second session on the shared recognizer. Switching from a live dictation to another microphone (note, hands-free) is a handover, not the end of the dictation: the session is closed with `stop()` — the deferred answer is dropped and never spoken over the new microphone, and nothing stops the new session afterwards; only closing the chip to `Off` goes through `finishListening()` and reads the deferred answer.

**Manual dictation and voice notes.** While the microphone is held by manual dictation (`startManual`), no reply interrupts it: `onAssistantReply` records the reply as deferred instead of speaking it. The deferred answer is read once when the recording ends normally (`finishListening`, `sendNow` — where a new question discards the stale one), is never followed by a reopened microphone (a manual session is not a dialogue), and is dropped when read-aloud is switched off or the session is stopped. Whether a reply is read is decided when it arrives — the same rule for the dialogue, for dictation, for a paused session and for an error state, so switching read-aloud on later or re-delivering the same message id after resuming does not read an old answer. `Paused` and `Error` do not start speech in manual dictation either: the pause survives a reply and the recording plate stays. With read-aloud switched off the reply is not spoken, and a manual session already ended by «Отправить сейчас» is closed when that reply arrives instead of hanging in *Thinking* until the next tap. Tapping the top-bar loop button while a dictation is live closes the dictation and opens the loop in one tap (`isManualMode` is the owner checked, not the active status — the manual session runs on the same controller): `stop()` releases the microphone with the text kept in the field and the deferred answer dropped, then the loop starts listening — exactly one owner. In the voice-note recorder the reply is held by `LocalSpeechEffect` (`voiceNoteRecording`) and read once after the note ends. Passing the chat to a full-screen section (sandbox, media studio) releases the microphone first: the recording plate would be hidden there. The same release runs before a manual play button on a message.

### In the overlay (the cloud)

The same controller drives the capsule that opens on a double tap on Потсик outside the app — see [The Cloud](potsik-cloud.md). What differs there:

- A synthesizer is optional. The loop counts as supported when a recognizer exists (`isSupported` is `speechToText != null`): a device without a voice still listens and answers, and the microphone reopens as soon as the reply is in — the answer itself is read on the screen.
- The screen state is checked before the microphone opens. An overlay cannot raise the system permission dialog, and Android does not deliver recognition while the screen is off, so the pill says «Слушаю только при включённом экране» instead of pretending to listen.
- The microphone has one owner. While the overlay's loop runs, the text field's [Озвучить] answers «Сначала остановите голосовой режим» instead of talking over it.
- The screen going off closes the capsule, and the loop stops with it (`ACTION_SCREEN_OFF`, registered by `PotsOverlayService` for the lifetime of its window).
- Barge-in is a tap on the pill in *Speaking*, in the same order as the app's voice button: the speech stops first, the microphone opens after.
- Haptics only: a `CONFIRM` tick when the capsule opens and on a tap, a `SEGMENT_TICK` when a new recognition session starts. Nothing buzzes continuously.

## Behaviour

- The transcript is sent as an ordinary chat message, so it lands in the conversation history like a typed one and can be re-read, regenerated or answered afterwards
- While the mode is running, the regular "speak every new reply" behaviour is suspended — the loop speaks the reply itself, and letting both run would talk over each other. Only the answer a finished turn ends with is read out: a reasoning-only entry, a tool-call request and the `TOOL`/`TOOL_EXECUTING` rows of a turn are never spoken, and one answer is read once — the id of the last spoken message gates a repeat
- Starting hands-free turns speech output on automatically, because a hands-free dialogue that silently answers is not hands-free
- The speech-output toggle keeps working in both modes. Turning it off while the loop is listening means the agent still answers and the microphone still reopens, just without reading the reply out; turning it off while the agent is speaking cuts the sentence and reopens the microphone (in a manual dictation session it ends the session instead — there is no microphone to reopen). Turning it back on lets the next reply be spoken. The top-bar volume icon always shows the real state, whichever mode set it
- The microphone permission is requested when the user switches the mode on, not at first launch
- A recognition session that ends without a result («no match») is not an error: the loop announces `HandsFreeStatus.NoMatch` for two seconds and then reopens the microphone on its own. It is a status of its own rather than *Error* on purpose — the chat pauses the loop on *Error*, and a missed phrase must not pause anything; a tap on the button during the notice skips the wait instead of stopping the mode. The pending reopen lives only while the phase is *NoMatch*: a reply that starts speaking, a stop, a pause or a new session cancels it, so the microphone is never reopened by the timer over a voice
- A real failure (no recognition service, denied permission, a recognizer that stops answering) pauses the loop in the *Error* state; the recording indicator shows the reason and «Повторить», and the recognised text stays in the composer
- Every recognition session carries an id, so a late callback from a session that was already replaced — because the user interrupted, or because a new session started — is ignored and cannot derail the loop
- Leaving the chat screen (the interactive mode, Pots Build, a mini-app) stops the loop with it: the recognition session is cancelled and the recognizer released. The mode has to be switched on again when the chat comes back
- On Android 10+, the system assist gesture (long-press Home or power) and the Quick Settings tile «Pots» start a fresh chat and turn this loop on. The role cannot be requested in code — Settings → General sends the user to default apps. There is no always-on «hey pots» wake word.

## Live camera

- The camera button lives in the top bar for as long as the chat screen is open — in the plain chat and in Hands-Free alike; Hands-Free neither switches the camera on nor off, so toggling the voice mode leaves it as it is. The button is shown whenever the platform has a camera backend and hidden when it has none (desktop, web, iOS today). Tap switches the live camera on or off. A long press opens a small lens menu next to the button instead of silently cycling: one item per available camera (`Основная камера` / `Фронтальная камера`, EN `Back camera` / `Front camera`), the current lens marked with a check icon; picking an item calls `selectLens(lens)`. A single-camera device still gets the menu with its one item. With the camera switched off the menu opens on a disabled hint («Включите камеру, чтобы выбрать объектив») and never switches anything; the menu closes on an outside tap or back. The chosen lens is persisted in settings (`handsfree_camera_lens`, default back) and reused on the next enable. A small 8 dp dot sits on the button's top-right corner: it pulses in the accent colour while a shutter is open (`capturing`/`agentCapturing`), stays lit for a ~1.5 s afterglow once a frame actually reached the chat (send path or `camera_capture` — anchored to `lastFrameDeliveredAtMs`, not to the shutter flicker), and is a dim outline badge at rest. The dot state is also announced as the button's `stateDescription` (`Съёмка кадра` / `Кадр получен` / `Камера готова` / `Камера выключена`).
- Vision detection for the active model is one resolver (`RemoteDataRepository.remoteModelVisionSupported`): the capability the provider or its public catalog declared for this exact instance+model (`SettingsModel.declaredVision`, tri-state from `/v1/models` `architecture.input_modalities` or the PlusVibe/AiTunnel catalog) wins — `vision=true` makes DeepSeek V4.1 Flash multimodal even though the id heuristic treats DeepSeek as text-only, and an explicit `vision=false` (old `deepseek/deepseek-v4-flash-0731`) keeps it text-only. With no metadata the `modelSupportsImages` heuristic decides: DeepSeek V4.1+ and `-vl` are vision, older DeepSeek chat ids are text-only, GLM text models stay in `TEXT_ONLY_IMAGE_MODELS`, GLM `-v` variants stay vision, unknown models default to vision. The camera route, the file picker (`supportedFileExtensions`), the tool loop, the camera tool's `image_attached`/`delivery` and the outgoing `buildOpenAIMessages(... supportsImages=...)` payload all read the same resolver.
- The camera is Android-only in this build (CameraX on the Camera2 pipe, `CAMERA` permission requested when the button is first switched on, hardware declared optional so the APK still installs on devices without one). The camera belongs to the chat screen, not to a voice mode: it opens only while switched on inside the live chat screen (`setChatActive(true)` from `ChatModeScreen`), `bindToLifecycle` lets CameraX close it when the screen pauses, and leaving the chat screen — interactive mode, Pots Build, a mini-app, another route — or disposing it stops and releases the camera, so it never stays on in the background. Coming back to the chat starts with the camera off; only a tap switches it on. While a frame is being taken (send path or the agent's tool) the button icon pulses in the accent colour.
- Live viewfinder under the camera button: while the camera is switched on, a miniature live frame hangs right under the button — 48 dp wide (the button's own width), 3:4 portrait (64 dp), a 4 dp gap, sharing the button's left edge. It shows the bound lens through a CameraX `Preview` + `PreviewView` (`ScaleType.FILL_CENTER`, `ImplementationMode.COMPATIBLE`; the front lens is mirrored by CameraX's default `MIRROR_MODE_ON_FRONT_ONLY`). `CameraGateway.CameraPreview(modifier)` (a `@Composable` with a no-op default) hands it to common code, so platforms without a camera render nothing. The frame lives in a non-focusable `Popup` (top-start, 52 dp offset, `dismissOnBackPress`/`dismissOnClickOutside` off, `clippingEnabled` off): a separate top layer that never measures into the toolbar or the chat, so turning the camera on or off does not move or resize anything. It is passive — no click action, nothing to focus — and announced as one image (`Видоискатель камеры` / `Camera viewfinder`), with a 12 dp rounded shape, a 1 dp accent-tinted outline, a 6 dp shadow and a 140 ms fade + scale-in when it appears; switching the camera off removes it at once. `stop()` and a lens switch unbind both `Preview` and `ImageCapture`.
- Sending a request (button or voice auto-send) with the camera on takes a fresh frame and hands it to the turn inside one shared ~1.2 s budget: the shutter and any local vision description of the frame pay out of the same deadline, started when the send begins, so the provider call is never delayed by their sum (a slow shutter leaves less time for the description; an expired budget skips the describer). The deadline never awaits a step it cancelled: local LiteRT generation is stopped through `Conversation.cancelProcess()` when the coroutine is cancelled, and if a blocking native call still refuses to return immediately the send path leaves it behind and goes to the provider at the deadline. For a model that sees images the frame rides on the user message, for a text-only model it becomes a `[camera observation]` row (local vision description or an honest text-only note, see below). The frame is re-encoded as an oriented JPEG (long side 1568 px, quality 85, front camera mirrored) from a Bitmap, so EXIF/GPS of the original file never leaves the device. A shutter failure, timeout or denied permission shows a soft notice and the request still goes out without a photo — the camera never blocks the reply. Regenerations and blank questions do not take a frame.
- Frame quality gate: burst of up to three fast shots (one plus two retries) scoring Laplacian sharpness, mean brightness, clipped-pixel share and duplicate against the previously delivered frame; the highest-scoring frame wins and a still-suspect frame is marked suspect in the observation instead of failing the turn. If the 1.2 s send budget runs out mid-burst, the best frame already taken is still delivered, flagged suspect, rather than dropped. All captures — send-time and `camera_capture` — are serialized by one mutex, so parallel tool calls never open the shutter twice or race the quota counters.
- Capture policy for HDR / night mode: the shutter uses CameraX `CAPTURE_MODE_MINIMIZE_LATENCY` with no HDR, night-mode or ultra-wide extensions — those modes hold the shutter for a second or more on their own, which would break the ~1.2 s budget, and their multi-frame output would need a different orientation/EXIF pipeline. In low light the quality gate flags the frame suspect and the burst retries once or twice; if the burst stays bad the frame is delivered with the suspect flag, so the agent knows to ask for a retake instead of trusting detail that is not there.
- Agent access: the built-in `live-camera` skill explains when to ask for a retake; the `camera_capture` tool is offered to the model only while the camera is switched on and enabled in Settings → Tools. Limits are enforced by the controller: one initial frame plus at most two retakes per user request, at most three images per request context, a 2.5 s pause between captures and at most six capture calls per ten minutes. Over the limit the tool returns the structured error `camera_limit_reached` with scope (`request`, `context`, `cooldown`, `quota`) and `retry_after_ms`; with the camera off (or after the chat screen is gone) it returns `camera_unavailable`. The tool result carries the real delivery state — `image_attached` is true only when the active model really receives the JPEG, `delivery` names the route (`direct_image`, `local_description`, `text_only`) and `visible_in_current_turn` is false on the on-device chat, where the frame lands after the turn. The `note` argument is stored with the frame rather than shown to the user.
- Context delivery: a captured frame is pushed to a per-turn inbox and drained into the chat history as a `[camera observation]` user row. A vision model (cloud multimodal or on-device LiteRT vision) receives the JPEG as an attachment; a cloud text-only model receives a local vision description only when `camera_local_analysis_enabled` is on (default, switch in Settings → General), a local chat is not active and a vision model is **already loaded and READY** on the shared LiteRT engine — the reply path never starts a model load, the description spends only what is left of the single ~1.2 s send deadline after the shutter, and a cold engine degrades immediately to the honest text-only note. A description left running when the deadline expires is cancelled (`cancelProcess`) but never awaited; its mutex keeps a second inference from starting until the native call unwinds. The tool-loop drain of queued frames has its own single ~1.2 s deadline for the whole batch (not per frame). Otherwise the observation states plainly that the picture was not attached. On the on-device chat route the tool offers `camera_capture` out of the box while the camera is on (the default local set keeps it within the eight-tool cap, displacing `execute_shell_command`), and a frame captured through the tool lands as an observation row after the turn, so it is seen on the next one.
- Hermes backend: the server-side session does not read the local history rows, so the camera frame travels with the turn — as an image data URL for a vision model and as the observation text for a text-only one; a regenerate skips `[camera observation]` rows when looking for the user's question.
- The compact live-camera rules are injected into the system prompt only while the camera is on and `camera_capture` is in the tool set; with the camera off the prompt and the tool list are unchanged from earlier releases.

## UI strings

| Key | ru | en |
|---|---|---|
| `handsfree_state_listening` | Слушаю… | Listening… |
| `handsfree_state_speech` | Записываю… | Recording… |
| `handsfree_state_finalising` | Распознаю… | Finishing… |
| `handsfree_state_sending` | Отправлю — тап отменит | Sending — tap to cancel |
| `handsfree_state_error` | Ошибка записи | Recording error |
| `handsfree_error_no_speech` | Ничего не расслышал | Didn't catch that |
| `handsfree_error_mic` | Нет доступа к микрофону | No microphone access |
| `handsfree_error_engine` | Распознавание не отвечает | Speech recognition isn't responding |
| `handsfree_error_no_service` | На этом устройстве нет распознавания речи | This device has no speech recognition |
| `handsfree_error_service_unavailable` | Сервис распознавания недоступен | Speech recognition service is unavailable |
| `handsfree_error_failed` | Не удалось распознать речь | Speech recognition failed |
| `handsfree_action_restart` | Отменить и начать заново | Cancel and start over |
| `handsfree_action_keep_text` | Остановить и вставить текст в поле | Stop and keep the text |
| `handsfree_action_send_now` | Отправить сейчас | Send now |
| `handsfree_action_retry` | Повторить | Retry |
| `handsfree_timer_content_description` | Длительность записи %1$s | Recording length %1$s |

## Key Files

| File | Purpose |
|---|---|
| `composeApp/src/commonMain/.../handsfree/HandsFreeController.kt` | The listen → send → speak state machine, inactivity watchdog, silence-based end of utterance, barge-in handling and session bookkeeping |
| `composeApp/src/commonMain/.../camera/HandsFreeCameraController.kt` | Live camera state machine of the chat: toggle, chat-screen gate (`setChatActive`), lens selection (`selectLens`, `switchLens`), serialized capture with a 1.2 s send bound, delivery signal (`framesCaptured`/`lastFrameDeliveredAtMs`/`lastFrameDeliveredByAgent`), burst quality gate, limits |
| `composeApp/src/commonMain/.../camera/CameraLimits.kt` | Per-request (1 initial + 2 retakes, 3 images) and global (cooldown, 6 per 10 min) camera quota |
| `composeApp/src/commonMain/.../camera/CameraQuality.kt` | Pure luma-plane quality gate: Laplacian sharpness, brightness, clipping, duplicate, score |
| `composeApp/src/commonMain/.../camera/CameraObservation.kt` | `[camera observation]` builder and the vision router (direct image / local description / text-only note) |
| `composeApp/src/commonMain/.../camera/LocalCameraVision.kt` | Local LiteRT vision describer for text-only cloud models: serialized, READY engine only — never loads a model in the reply path |
| `composeApp/src/commonMain/.../camera/CameraFrameInbox.kt` | Queue of agent-captured frames drained into the model context |
| `composeApp/src/commonMain/.../camera/CameraGateway.kt` | Platform camera gateway contract (`rememberCameraGateway` expect) and the `CameraPreview` composable slot for the viewfinder (no-op default) |
| `composeApp/src/androidMain/.../camera/AndroidCameraGateway.kt` | CameraX implementation: permission, lens enumeration, lifecycle binding of `Preview` + `ImageCapture`, `PreviewView` viewfinder, JPEG + luma encoding without EXIF |
| `composeApp/src/commonMain/.../tools/CameraCaptureTool.kt` | `camera_capture` tool with structured errors and inbox delivery |
| `composeApp/src/commonMain/composeResources/files/skills/live-camera/SKILL.md` | Built-in `live-camera` skill |
| `composeApp/src/commonMain/.../ui/chat/composables/TopBar.kt` | Hands-Free and camera buttons: tap toggle, long-press lens menu, frame indicator dot, capture pulse, mini viewfinder popup under the camera button |
| `composeApp/src/commonMain/.../camera/CameraModels.kt` | `HandsFreeCameraState` (delivery stamp, lens and capture flags) and the pure `cameraFrameDotState` indicator rule |
| `composeApp/src/commonMain/.../data/ModelCapabilities.kt` | Vision fallback heuristic (`modelSupportsImages` with the provider declaration override) and GLM text-only list |
| `composeApp/src/commonMain/.../data/ModelTransformations.kt` | `ApiCatalogEnrichment` and the tri-state `declaredVision` merge of endpoint modalities with the PlusVibe/AiTunnel catalog |
| `composeApp/src/commonMain/.../data/providers/OpenAIMessages.kt` | `buildOpenAIMessages(..., supportsImages=)` — the resolved capability decides whether `image_url` parts are sent |
| `composeApp/src/commonMain/.../handsfree/StreamingDictation.kt` | PCM segmentation cut at silence (no overlap, no text merge); 1 s decode step, stable-prefix hypotheses within 1–2 s, single-shot tail finalisation without duplicates |
| `composeApp/src/commonMain/.../handsfree/ManualDictationController.kt` | Manual dictation without auto-stop/auto-send (`startManual`/`stopAndKeep`/`sendNow`) |
| `composeApp/src/desktopMain/.../handsfree/DesktopVoskSpeechToText.kt` | Desktop (Linux/Windows) capture via `javax.sound` + JVM Vosk; model in `~/.pots/stt/` |
| `composeApp/src/commonMain/.../handsfree/SpeechToText.kt` | Platform-independent speech recognition interface (including the microphone level) and the platform factory |
| `composeApp/src/androidMain/.../handsfree/AndroidSpeechToText.kt` | Android implementation on top of `SpeechRecognizer` |
| `composeApp/src/androidMain/.../handsfree/VoskSpeechToText.kt` | Offline Vosk implementation (bundled Russian model), own end-of-speech detection and level metering |
| `composeApp/src/jvmShared/.../handsfree/VoskSession.kt` | State of one recognition attempt (`VoskSession`) plus the host that keeps at most one live session (`VoskSessionHost`) and the load-then-listen runner; a superseded attempt keeps its own cancellation and never opens a second microphone |
| `composeApp/src/androidMain/.../speech/vosk/VoskModels.kt` | Shared Vosk model install/load (assets first, download fallback) |
| `composeApp/src/androidMain/.../handsfree/SpeechToText.android.kt` | Android factory (picks the engine from settings) |
| `composeApp/src/desktopMain/.../handsfree/SpeechToText.desktopMain.kt` | Desktop factory: Vosk local capture; Neural falls back to Vosk with `ModelMissing`; System is absent (null) |
| `composeApp/src/iosMain/.../handsfree/SpeechToText.iosMain.kt` | No recognizer on iOS — the button is hidden |
| `composeApp/src/wasmJsMain/.../handsfree/SpeechToText.wasmJsMain.kt` | No recognizer on the web — the button is hidden |
| `composeApp/src/commonMain/.../ui/chat/ChatScreen.kt` | Creates the controller, feeds assistant replies into it, wires the top-bar button and the recording strip to the composer |
| `composeApp/src/commonMain/.../ui/chat/LocalSpeechEffect.kt` | Phone read-aloud of a finished reply: skips companion-voiced rows, yields the voice to the hands-free loop, and defers a reply that arrives while a voice note is recording |
| `composeApp/src/commonMain/.../ui/chat/CrowdAutoTurn.kt` | Debounced crowd auto-turn that produces the main reply a recording must not be interrupted by |
| `composeApp/src/commonMain/.../ui/chat/composables/HandsFreeRecordingBar.kt` | The recording indicator: level wave, LED timer, state line and the three actions |
| `composeApp/src/commonMain/composeResources/drawable/ic_mic_done.xml` | «Stop and keep the text» icon (microphone + check), vector only |
| `composeApp/src/commonMain/composeResources/drawable/ic_restart_dictation.xml` | «Cancel and start over» icon (undo arrow), vector only — deliberately not the retry's `ic_refresh` |
| `composeApp/src/commonMain/composeResources/values{,-ru}/strings.xml` | The indicator's states, reasons and action labels |
| `composeApp/src/androidMain/.../overlay/PotsikCloudOverlay.kt` | The same loop in the desktop capsule's overlay window (the voice pill) |
| `composeApp/src/androidMain/.../overlay/PotsikTextInputActivity.kt` | The capsule's text field; the second owner of «Озвучить», which defers to the pill |
| `composeApp/src/commonMain/.../ui/tts/PotsTextToSpeech.kt` | Engine-independent speaking interface the loop talks to |
| `composeApp/src/commonMain/.../ui/tts/SpeechChunks.kt` | Splits long replies into platform-sized chunks |
| `composeApp/src/commonMain/.../ui/chat/composables/TopBar.kt` | The voice-mode button with its state icon and listening pulse |
| `composeApp/src/commonMain/.../ui/chat/composables/EmptyState.kt` | Animated voice-mode entry in the empty chat |
| `composeApp/src/commonMain/.../assistant/AssistantAvailability.kt` | Whether the assistant role can be held on this device |
| `composeApp/src/commonMain/.../ui/settings/AssistantSettings.kt` | Settings card that opens default-apps |
| `androidApp/.../PotsAssistTileService.kt` | Quick Settings tile that fires `ACTION_ASSIST` |
| `composeApp/src/commonMain/.../tools/PermissionController.kt` | Runtime permissions: `RECORD_AUDIO` for hands-free, `CAMERA` for the live camera |
| `androidApp/src/main/AndroidManifest.xml` | `RECORD_AUDIO`, `CAMERA` (optional hardware), `ACTION_ASSIST`, QS tile |
