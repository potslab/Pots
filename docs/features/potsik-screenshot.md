# The screen mode — «Экран»

The third button of the cloud: one frame of whatever is on the screen, then a
question about it. The frame lands in a bubble over Потсик — preview and four
icon actions — and nothing is sent until the user taps one of them.

The feature only exists where the cloud does (Android 13+, «Поверх окон» — see
[Потсики](potsiki.md)). `MediaProjection` itself is available from API 21, but
a screenshot with a question about it needs the overlay to show the answer, so
the Android 13 gate of the overlay already covers it and no extra branch was
added.

## The flow

| Step | What the user sees |
|---|---|
| Tap «Экран» | No session yet → the system consent dialog; the pill says «Нужно разрешение на снимок экрана» and offers no buttons |
| Dialog answered yes | One frame is taken; the shot bubble opens over Потсик: the frame's preview in the bubble, with four 48 dp icon actions without visible labels — cancel, add text, dictate, send. Nothing is sent |
| Tap send (paper plane) | The frame and the default caption (`potsik_cloud_shot_caption_first` / `_next`, chosen by whether the chat already has a user message) go to the current chat as one turn; `Thinking` → answer on the pill |
| Tap add text (chat glyph) | The question field opens **with the frame already attached**: a 40 dp preview row above the field, the draft kept. Send puts the typed text and the frame into the chat together; [×] returns to the bubble with the frame still in hand |
| Tap dictate (mic glyph) | Manual dictation (`HandsFreeController.startManual()`): the voice plate shows the real wave, the clock, the live transcript, and the voice actions (send / keep text / restart / cancel). Sending asks with the spoken caption and the frame; keep text opens the field with the frame attached; cancel returns to the bubble |
| Tap cancel (×) | The frame and the draft are dropped, nothing is sent, the bubble returns to the menu. The mode's session stays alive |
| Dialog refused | `errorContainer`: «Без разрешения снимок недоступен» + [Повторить]; the cloud stays open |

Every action of the bubble is an icon only; its meaning is in the
`contentDescription` (`potsik_cloud_shot_cancel`, `potsik_cloud_shot_add_text`,
`potsik_cloud_shot_add_voice`, `potsik_cloud_shot_send`). The decisions live in
the pure `PotsikShotFlow` (`commonMain`), so capture → bubble → each action are
tested without a device (`PotsikShotFlowTest`). The machine has no automatic
send at all: `captured()` only opens the bubble, and each `ask*()` needs the
user's own action.

## Why «после выбора ничего не происходит» used to happen

`PotsApplication` flipped `PotsAppForeground` from `ProcessLifecycleOwner`. The
consent activity is a transparent activity in the **same process** around the
system dialog, so for the whole time the dialog was up the process counted as
«приложение на переднем плане»: the PixelTag rule hid the pet, the cloud's
window closed (`close()` → `screenMode.exit()` → the projection listener was
nulled), and the frame that came back from the dialog had nobody left to show
it to — `PotsikScreenProjection.onReady()` found `listener == null` and stopped
the session. The app came back with the pet standing there and nothing else.

The foreground flag is now counted over the app's own activities
(`Application.ActivityLifecycleCallbacks`), and the two transparent overlay
helpers — `PotsikScreenCaptureActivity` and `PotsikTextInputActivity` — are
excluded. The consent dialog therefore leaves the cloud open and the pet in
place, and the capture's answer lands on the bubble above him. The logcat trace
of the whole chain is under the `PotsikScreen` and `PotsikCloud` tags.

## The frame is the screen the user was on

«Экран» is a button on a window that floats over *somebody else's* screen, so
the frame has to be that screen — not ours, and not the app's. Three things keep
it that way:

- **The consent activity lives in a task of its own.** It is declared with its
  own `taskAffinity` and `launchMode="singleInstance"`, and started with
  `FLAG_ACTIVITY_NEW_TASK`. Without the affinity, the intent joins the app's
  task: the system brings that whole task to the front, the transparent activity
  sits on top of the last Pots screen, and the frame taken after the answer
  shows the app's settings instead of the desktop the user was looking at. With
  it, the consent task is the only thing that comes forward and what stays
  underneath is the screen the user was on.
- **Потсик is not in the picture.** Both overlay windows carry `FLAG_SECURE`, so
  the system composites them out of the capture (see below).
- **The first frame waits for the screen to settle.** The consent activity
  finishes on the main thread of the same process, and its task leaves the front
  a frame or two later; `PotsikScreenCaptureService` asks for the first frame
  after `CONSENT_SETTLE_MS` (150 ms) instead of in the same frame the display is
  created, so the shot is of the screen that is really there. Later taps in the
  same session are not delayed: nothing is transitioning then.

If a shot ever does come out wrong on a particular OEM build, the pill still
says what it is doing («Нужно разрешение на снимок экрана» while the dialog is
up) and offers [Повторить] on failure, so the feature never looks dead.

## Consent is granted once per mode

The system dialog on every tap is a feature nobody uses, so the session is
created once and lives while the cloud is open:

- the first «Экран» in a cloud raises the dialog; every later tap in the same
  cloud takes a frame from the session that already lives — no dialog;
- [×] (cancel) on the shot bubble removes the frame and the draft but **not**
  the session: the next tap is instant;
- closing the cloud (a tap outside it, [×], a second double tap, the app coming
  back, a rotation, the screen going off) ends the mode: the projection is
  released, the foreground service stops, the notification and the status-bar
  chip go away;

The next cloud therefore asks for consent again. That is not an oversight: the
`MediaProjection` token is **one-shot**. `createVirtualDisplay()` may be called
exactly once per consent, and a second call — or reusing the consent intent —
throws `SecurityException` on Android 14+. The mode keeps the virtual display
alive and reads a frame from it on demand; that is why repeated taps are free
and a new cloud costs a new consent.

`MediaProjection.Callback` is registered **before** `createVirtualDisplay` (the
platform throws `IllegalStateException` otherwise) and is what tells the cloud
that the projection is gone: the lock screen (Android 15 QPR1+), the
status-bar chip, or the system taking it away for its own reasons. That shows as
«Доступ к экрану закрыт» + [Повторить], and nothing typed is thrown away.

## Android 14 and 15

- **Android 14+** offers «a single app» in the consent dialog by default, which
  is the wrong thing to offer for "what is on my screen". The whole display is
  asked for explicitly with
  `createScreenCaptureIntent(MediaProjectionConfig.createConfigForDefaultDisplay())`.
  The decision is the pure `potsikScreenCaptureRequest(sdkInt)`: on Android 13
  and below it returns the plain intent, which is all the platform has, and the
  screenshot works the same. The version check is inside that function, not
  around the feature.
- **Android 15 QPR1+** shows a chip in the status bar while the projection
  lives, and stops the projection when the screen is locked. The chip is the
  second reason the mode ends with the cloud: a projection with no surface on
  screen would be a chip nobody asked for.

## FLAG_SECURE: Потсик is not in his own screenshot

Both overlay windows — the character and the cloud — are created with
`FLAG_SECURE`. Without it the screenshot would show Потсик standing on it and
the capsule with the thumbnail of the previous screenshot in it, which reads as
a broken feature. The system composites those windows out of the capture.

The side effect is honest and intended: a screenshot of the desktop pet's own
window is impossible for anyone, which is also what keeps the capsule out of
screen recordings.

## The frame itself

The reader is created as `RGBA_8888` at the display's own size. The plane the
platform hands back is **not** `width * 4` bytes per row — the hardware aligns
rows to `rowStride`, usually wider than the picture. Reading the buffer as one
continuous block shears the image diagonally and tints it: the classic "the
screenshot is green noise" bug.

So the copy walks the rows itself (`potsikRepackRgba`): `width` pixels of
`pixelStride` bytes each, starting at `y * rowStride`. It is pure arithmetic on
`ByteArray`, tested on synthetic planes with a tight row stride, a padded one
and a wider pixel stride, with no device involved.

The first frame of a fresh mirror is often not there yet — the display has to
draw something first — so the reader is polled for up to a second before the
mode gives up and says «Не удалось снять экран».

The picture is written to the app cache as a PNG and handed to the chat as a
`PlatformFile`, the same type the picker and the camera produce. The chat's own
pipeline classifies, compresses and attaches it, so the message in the history
is an ordinary message with a picture — no second message format.

The write is a full screen of a few megabytes, and the asker is a tap or a
recognized phrase, so it happens on `Dispatchers.IO`: the cloud is suspended
until the file has landed and the question follows the file, instead of the main
thread of a window over somebody else's app waiting for the disk.

The frame is **claimed before it is written**, not after: `PotsikCloudQuestion`
takes it out of hand and only puts it back if the write failed. Otherwise the
window the write opens — a few hundred milliseconds of a suspending call — is a
window in which a second question finds the frame still in hand and attaches the
same picture again. Two questions about one picture are two paid vision
requests, and the second one is never what the user asked for.

A write that fails puts the frame back — unless a newer frame was taken while it
was running: «Экран» is reachable in the error phase (its [Повторить] takes a
new frame), so the newer picture is the user's latest look at the screen and
the older one must not overwrite it.

## Where the code is

| File | What it is |
|---|---|
| `composeApp/src/commonMain/.../ui/potsik/PotsikShotFlow.kt` | The shot bubble's state machine: frame in hand, the four actions, draft, errors |
| `composeApp/src/commonMain/.../ui/potsik/PotsikScreen.kt` | The plane copy, the size caption, the consent decision, the session state machine |
| `composeApp/src/commonMain/.../ui/potsik/PotsikCloudCapsule.kt` | The third button, the shot bubble, the field's attached-frame row |
| `composeApp/src/androidMain/.../overlay/PotsikScreenCaptureActivity.kt` | The consent dialog, as an activity (only an activity gets a result) |
| `composeApp/src/androidMain/.../overlay/PotsikScreenCaptureService.kt` | The session: `mediaProjection` foreground service, one virtual display, one frame on demand |
| `composeApp/src/androidMain/.../overlay/PotsikScreenCapture.kt` | The channel between the three, the projector over the service, the preview decode |
| `composeApp/src/androidMain/.../overlay/PotsikCloudOverlay.kt` | What the bubble shows, the actions, and when the mode ends |
| `composeApp/src/androidMain/.../overlay/PotsikShotFile.kt` | The frame as the chat's `PlatformFile`: the PNG in the cache, written on `Dispatchers.IO` |
| `androidApp/src/main/.../PotsApplication.kt` | The app foreground flag, counted without the overlay's transparent helpers |
| `composeApp/src/commonTest/.../ui/potsik/PotsikShotFlowTest.kt` | Capture → bubble, the four actions, the draft, errors |
| `composeApp/src/commonTest/.../ui/potsik/PotsikScreenShotTest.kt` | Row strides, the caption, the consent decision |
| `composeApp/src/commonTest/.../ui/potsik/PotsikScreenModeTest.kt` | The whole cycle against a fake projector |

## What is not here

- **Downscaling** for providers with a small image limit (the spec's «Сжато до
  1440»): the chat's pipeline already compresses images, and a second cap would
  need a measured limit per provider. Its own card if it turns out to matter.
- **The black frame** of an app that forbids screenshots (`FLAG_SECURE` under
  us — banking, DRM) is not told apart from an empty one: both end in «Не
  удалось снять экран». Telling them apart needs a heuristic on the pixels, and
  guessing wrong is worse than the honest message.
