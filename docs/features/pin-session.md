# «Пин» — the continuous session

**Last verified:** 2026-11-29

«Пин» is a long listening session instead of a single phrase: the user turns it
on, talks for minutes, turns it off, and gets the recording structured into
calendar events, tasks and notes — as a card in the chat, where every item still
needs a tap. Nothing is created without that tap, and no audio is kept.

Hands-free dialogue (`docs/features/hands-free.md`) is one question and one
answer; «Пин» is the opposite — the microphone stays open until the user says
stop, and the result is a document rather than a reply.

## Concepts

### Starting and ending a session

Double-tap the character to open the capsule. The fourth action — the microphone
with a dot, described as «Непрерывная запись» — starts a session. It is offered
only on a platform with a recognizer (Android) and only when the capsule is not
already busy: a voice turn in progress, a text field, a screen capture or another
session all refuse it, because one microphone cannot serve two sessions.

The session owns the microphone and the window while it runs. The bubble shows
the session clock, the number of kept fragments, the tail of the last thing that
got through the filter, and two actions: **pause** (the microphone closes, the
session stays and can be resumed) and **завершить и разобрать**. Tapping beside
the bubble does not close it — a stray touch must not throw away a session.
Closing the capsule, hiding the character, the app coming back or the screen
going off all mean the same thing as «завершить»: the transcript is analysed and
the card lands in the chat.

Pause is not finish. A pause closes the microphone and keeps the session; the
bubble then offers «продолжить», which reopens the recognizer and continues the
same transcript with the same numbering and the same clock. The recognizer counts
from the start of its own run, so the session shifts its clock past the last kept
fragment — otherwise everything said after a pause would be stamped to the first
seconds and the card would order the session wrongly. Only «завершить» (or one of
the closes above) starts the analysis.

A finish waits a moment for the recognizer's last fragment — the words the user
was saying when they tapped — and gives up after three seconds if the engine
never answers: a recognizer that was cancelled underneath the session (the
system took the microphone away) answers nothing at all, and a session that
waited for it would never produce a card and would block «Пин» until the process
restarts.

### The junk filter

Continuous recognition hears a lot of nothing. Every fragment is judged before it
is stored:

- an empty fragment is dropped — silence and background noise produce one, and
  this is the common case rather than an error;
- fewer than two words or eight characters is not a sentence;
- speech shorter than 600 ms is a cough or a door, not an utterance;
- a fragment made only of fillers («ну», «вот», «это», «угу») is dropped; a word
  repeated more than four times in a row is a decoder stutter and collapses;
- the same phrase again within a minute is a duplicate (an echo or a re-decode);
- a low-confidence fragment is dropped only when it is also short — Vosk reports
  its confidence quantised to a handful of values, so it is a tie-breaker and not
  a verdict.

A sentence the recognizer cut at its own boundary is glued back together when the
pause was shorter than 1.5 s, the previous fragment does not end a sentence and
the next one does not start with a capital — so the transcript reads as speech.
This continuation glue runs **before** the short/brief filters: a one-word
streaming delta inside a sentence is part of that sentence, not a junk fragment
on its own. The filler filter runs **before** the glue — a fragment made only of
fillers («ну») is dropped as junk even right after a kept sentence — and a
fragment that starts fresh still has to pass every filter.

Dropped fragments are counted, not stored: the bubble's counter and the card's
debug line are the proof that the filter ran.

### The analysis

When the session ends, the transcript goes through the selected provider — the
same instance the chat uses, the on-device engine when that instance is a local
one. Nothing about the transcript is added to the conversation.

The analysis is two passes. The transcript is split into windows of 30 fragments
or 6 000 characters (whichever comes first) and every window is structured on its
own; a session with a single window skips the second pass. The candidates are then
merged — by the model when it answers, deterministically in code when it does not.
A window that fails loses its part of the result and is reported, never faked: a
partial result is shown with «Разобрано N из M фрагментов», and the transcript is
always there to fall back on.

Every item must be traceable. The model is asked to name the fragments each item
came from (`sourceSegments`), and the validator drops any item that names no
source or names a fragment that does not exist in this session. Dates are checked
against the session's own window — a day in the past beyond 24 hours or more than
two years ahead is a mistake, not a plan, and the item loses its date or is
dropped. Caps keep the result readable: 20 events, 30 tasks, 20 notes, duplicates
merged by title and day.

### The card

The result is one chat message holding a fenced `pin-session` block with the
session id. The chat draws it as a native card, not as markdown, and the card
reads the rest from the store — the analysis is a document of its own and a
message is capped. The card shows the summary, the three groups with their
counts, and for every item **Добавить / Изменить / Пропустить**, plus **Добавить
всё**, the transcript toggle and **Удалить запись**.

A tap is the only way an item reaches the app:

- an event goes to the device calendar through the same repository the agent's
  calendar tool uses, permission included;
- a task goes to the task list the scheduler fires from — it needs a due date, and
  «Изменить» is where the user types one; a task without a date is refused rather
  than given an invented time;
- a note goes into the Obsidian vault the user pointed at in Settings → Tools →
  Obsidian. Without a vault there is nowhere to put it and the card says so; Pots
  keeps no notes folder of its own. A note has no date, so «Изменить» edits only
  its title.

«Добавить всё» walks the pending items in order and stops at the first refusal —
a missing calendar permission otherwise produces one error per event. A refused
item stays pending, so it can be tried again; an added one is remembered and a
second tap creates nothing. «Пропустить» creates nothing and is remembered too.

## Behaviour

- **A kill costs one fragment.** The transcript is written to the store as every
  fragment is kept, not at the end. If the process dies mid-session, the next tap
  on «Пин» resumes that session instead of starting a second one, provided it is
  less than six hours old; the fragments already stored are kept and the numbering
  continues.
- **A kill mid-analysis is re-run.** A session the process left in «разбираю» is
  analysed at the next start, in the background, and its card is posted then. The
  new session the user asked for is not affected.
- **A session that heard nothing** leaves no file and no empty card: the chat gets
  one sentence, «ничего не распознано — сессия пуста».
- **Two hours is the «забыл выключить» cap.** Past it, or past 2 000 fragments,
  the session closes softly with its result instead of running until the battery
  dies.
- **The screen off, a missing microphone permission and a turn in progress** are
  refused the same way the voice button refuses them: the pill says why.
- **A phone call** takes the microphone away, and the app does not ask for audio
  focus yet: the recognizer fails, the session goes to «пауза» with the error on
  the bubble, and «продолжить» restarts it after the call. Nothing is analysed
  until the user ends the session, so a call in the middle costs nothing. A
  session that had not kept a single fragment by then is not worth keeping: it
  ends, and the chat says it heard nothing.
- **The session is not in the logs.** No fragment, no transcript, no session id is
  written to a log line: a transcript is somebody's conversation.

## Storage and privacy

- One file per session under the app's own storage, in the `pin` directory, sealed
  with AES-256-GCM. The key is 32 random bytes generated once per install and kept
  in the platform's secure settings (encrypted preferences on Android), never in
  the repository, a log line or a backup of the sessions.
- **The `pin` directory is excluded from Auto Backup and device transfer.** The
  transcripts sit in the app's external files directory, which the vault's
  internal-files rule does not cover, so `backup_rules.xml` and both blocks of
  `data_extraction_rules.xml` exclude `external:pin/` explicitly: a ciphertext
  restored onto another device has no key, would be skipped by every read, and
  the 30-day retention could never delete it.
- **No audio is stored.** The analysis needs the text, not the sound: Opus would
  cost about 7 MB per hour and raw PCM about 115 MB, and neither is worth keeping
  for a result that fits in a few kilobytes.
- **Retention is 30 days.** A transcript nobody looked at for that long is deleted
  without being asked about. «Удалить запись» deletes the file — transcript, result
  and decisions — immediately, and there is no second copy.
- **Only the text goes to the provider**, and only when the analysis runs. A local
  instance keeps it on the device.

## What «Пин» does not do

- It does not keep the recording, so there is nothing to play back afterwards.
- It does not create anything by itself — no event, task or note appears without a
  tap on the card, and the analysis cannot be asked to write directly.
- It does not invent dates: an item without an absolute time is either shown as
  unresolved or loses its date; the user's own «Изменить» field is parsed by code,
  not by the model.
- It does not have a notes app: notes go to Obsidian or nowhere.
- It does not wake on a word; it starts when the user taps it.
- It does not run on the desktop, the web or iOS beyond reading a card recorded on
  a phone — the recognizer, the calendar seam and the vault are Android's.
- It does not offer the card's buttons on a platform without a sink: they refuse
  with a sentence rather than writing a file nothing displays.

## UI strings

| String | Where |
| --- | --- |
| `pin_session_voice` | the capsule's fourth action, «Непрерывная запись» |
| `pin_session_listening`, `pin_session_paused` | the bubble's live line |
| `pin_session_pause`, `pin_session_resume`, `pin_session_finish` | the bubble's two actions |
| `pin_session_fragments` | the kept-fragment counter |
| `pin_session_analysing` | the pill while the transcript is structured |
| `pin_session_events`, `pin_session_tasks`, `pin_session_notes` | the card's groups |
| `pin_session_add`, `pin_session_edit`, `pin_session_skip`, `pin_session_add_all` | the card's actions |
| `pin_session_added`, `pin_session_skipped`, `pin_session_added_count` | what a tap did |
| `pin_session_transcript`, `pin_session_delete` | the transcript and the way out |
| `pin_session_failed`, `pin_session_empty`, `pin_session_partial` | what the analysis managed |
| `pin_session_missing` | the card's refusal when the session is gone |
| `pin_session_edit_title`, `pin_session_edit_when`, `pin_session_save`, `pin_session_cancel` | the edit row |

## Key Files

| File | Role |
| --- | --- |
| `composeApp/.../pinsession/PinSession.kt` | the stored session, its segments, items and decisions |
| `composeApp/.../pinsession/SegmentGate.kt` | the junk filter and the sentence glue |
| `composeApp/.../pinsession/PinSessionRecorder.kt` | the microphone, the profile and the «забыл выключить» caps |
| `composeApp/.../pinsession/PinAnalyzer.kt` | the two-pass analysis |
| `composeApp/.../pinsession/PinSessionValidator.kt` | what the model said vs. what the session contains |
| `composeApp/.../pinsession/PinSessionStore.kt` | the sealed file per session, retention and kill recovery |
| `composeApp/.../pinsession/PinSessionActions.kt` | «Добавить / Изменить / Пропустить» — the only write path |
| `composeApp/.../pinsession/PinCreationSinkPlatform.kt` | the seam the three destinations sit behind |
| `composeApp/.../pinsession/PinSessionCards.kt` | the bridge between a stored session and the card |
| `composeApp/.../pinsession/PinSessionController.kt` | start, pause, finish and the one message a session posts |
| `composeApp/.../ui/pin/PinSessionCard.kt` | the card itself |
| `composeApp/.../ui/potsik/PotsikPinBubble.kt` | the session bubble in the overlay |
| `composeApp/.../overlay/PotsikCloudOverlay.kt` | the window, the taps and the lifetime |
| `composeApp/src/androidMain/.../pinsession/PinCreationSink.android.kt` | calendar, task list and Obsidian vault |
