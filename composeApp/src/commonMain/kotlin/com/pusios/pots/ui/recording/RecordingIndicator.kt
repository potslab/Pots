package com.pusios.pots.ui.recording

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pusios.pots.handsfree.AdaptiveSpeechGate
import com.pusios.pots.handsfree.HandsFreeRecording
import com.pusios.pots.handsfree.RecordingPhase
import com.pusios.pots.handsfree.SpeechToTextError
import com.pusios.pots.ui.handCursor
import com.pusios.pots.ui.potsRecordingColors
import kotlinx.coroutines.delay
import org.jetbrains.compose.resources.stringResource
import org.jetbrains.compose.resources.vectorResource
import pots.composeapp.generated.resources.Res
import pots.composeapp.generated.resources.handsfree_error_engine
import pots.composeapp.generated.resources.handsfree_error_failed
import pots.composeapp.generated.resources.handsfree_error_mic
import pots.composeapp.generated.resources.handsfree_error_no_service
import pots.composeapp.generated.resources.handsfree_error_no_speech
import pots.composeapp.generated.resources.handsfree_error_service_unavailable
import pots.composeapp.generated.resources.handsfree_hint_noisy
import pots.composeapp.generated.resources.handsfree_state_error
import pots.composeapp.generated.resources.handsfree_state_finalising
import pots.composeapp.generated.resources.handsfree_state_listening
import pots.composeapp.generated.resources.handsfree_state_paused
import pots.composeapp.generated.resources.handsfree_state_sending
import pots.composeapp.generated.resources.handsfree_state_speech
import pots.composeapp.generated.resources.handsfree_timer_content_description
import kotlin.math.max
import kotlin.math.sin

/** Bars in the wave: one slot per ≈64 ms of audio, so the strip shows the last second. */
private const val WAVE_BARS = 16
private val BAR_WIDTH = 3.dp
private val BAR_GAP = 2.dp
private val BAR_MIN_HEIGHT = 2.dp
private val BAR_MAX_HEIGHT = 28.dp

/** One bar eases towards its new height; short enough to follow the voice, long enough not to strobe. */
private const val BAR_ANIMATION_MS = 90

/** One bar push per ≈64 ms of audio — the same cadence the engine reports frames at. */
private const val WAVE_TICK_MS = 64L

/**
 * The silent-room breath: when the engine reports a level of zero the bars ride
 * this small wave instead of sitting flat, so a live microphone is always
 * visible. Real levels above it simply drown it.
 */
private const val IDLE_RIPPLE_MIN = 0.08f
private const val IDLE_RIPPLE_MAX = 0.22f

/** The LED clock ticks four times a second — a per-second jump would look dead. */
private const val TIMER_TICK_MS = 250L

/**
 * The recording indicator's content: the level wave, the LED clock, the live
 * transcript and a slot for the host's own actions.
 *
 * It exists because the hands-free mode must never be silent about what it is
 * doing: the user has to see that the microphone is open, that the voice is
 * being heard, how long it has been recording, and — when something breaks —
 * why. The wave is real data: [HandsFreeRecording.level] comes from the audio
 * the engine is recognising (RMS of the PCM buffer for Vosk, `onRmsChanged` for
 * the system recognizer). Nothing here is a canned animation.
 *
 * There are two hosts and one implementation: the chat draws it above the
 * composer ([background] = true, the plate's own glass), and the «облачко» in
 * the overlay draws it inside the capsule, which already has a background of
 * its own ([background] = false). The actions differ — the chat has three, the
 * bubble has four — so they come in as a slot rather than as parameters.
 *
 * The height is fixed by the layout, not by the content: an 8 dp padding, a
 * 28 dp wave row, a 4 dp gap and a 48 dp action row — 96 dp, which is what
 * `POTSIK_CLOUD_VOICE_HEIGHT_DP` is built from.
 */
@Composable
internal fun RecordingPlate(
    recording: HandsFreeRecording,
    transcript: String,
    modifier: Modifier = Modifier,
    // Draw the plate's own glass and border; false when the host already draws one.
    background: Boolean = true,
    actions: @Composable RowScope.() -> Unit,
) {
    val colors = potsRecordingColors()
    val elapsedMs = rememberRecordingElapsed(recording)
    val phase = recording.phase
    // Calibration is half a second and nothing is expected of the user during
    // it, so it reads as «Слушаю…» rather than flickering its own caption (and
    // its own screen-reader announcement) on every session start.
    val stateText = when (phase) {
        RecordingPhase.Calibrating,
        RecordingPhase.Listening,
        -> stringResource(Res.string.handsfree_state_listening)

        RecordingPhase.SpeechDetected -> stringResource(Res.string.handsfree_state_speech)

        RecordingPhase.Finalising -> stringResource(Res.string.handsfree_state_finalising)

        RecordingPhase.Sending -> stringResource(Res.string.handsfree_state_sending)

        RecordingPhase.Error -> stringResource(Res.string.handsfree_state_error)

        RecordingPhase.Paused -> stringResource(Res.string.handsfree_state_paused)
    }
    val errorText = recording.error?.let { reason ->
        when (reason) {
            SpeechToTextError.NoMatch -> stringResource(Res.string.handsfree_error_no_speech)
            SpeechToTextError.PermissionDenied -> stringResource(Res.string.handsfree_error_mic)
            SpeechToTextError.Unavailable -> stringResource(Res.string.handsfree_error_no_service)
            SpeechToTextError.ServiceUnavailable -> stringResource(Res.string.handsfree_error_service_unavailable)
            SpeechToTextError.Timeout -> stringResource(Res.string.handsfree_error_engine)
            SpeechToTextError.Failed -> stringResource(Res.string.handsfree_error_failed)
        }
    }
    val timerText = formatElapsed(elapsedMs)
    // A room the engine itself calls loud is the one failure the user can fix
    // on the spot: the hint takes the transcript's line until there is text.
    val noisyHint = if (
        recording.noiseFloor != null &&
        recording.noiseFloor >= AdaptiveSpeechGate.NOISY_FLOOR &&
        (phase == RecordingPhase.Calibrating || phase == RecordingPhase.Listening)
    ) {
        stringResource(Res.string.handsfree_hint_noisy)
    } else {
        null
    }
    // The screen-reader text changes every five seconds, not on every tick: a
    // per-quarter-second announcement would flood the reader.
    val announcedMs = (elapsedMs / 1_000 / 5) * 5 * 1_000
    val timerDescription = stringResource(
        Res.string.handsfree_timer_content_description,
        formatElapsed(announcedMs),
    )
    val shape = RoundedCornerShape(20.dp)

    Column(
        modifier = modifier
            .then(
                if (background) {
                    Modifier
                        .clip(shape)
                        .background(colors.surface)
                        .border(1.dp, colors.border, shape)
                } else {
                    Modifier
                },
            )
            .padding(horizontal = 8.dp, vertical = 8.dp),
    ) {
        // The wave and the clock share the first row: the number is what tells a
        // user the microphone is really open, so it never scrolls away.
        Row(verticalAlignment = Alignment.CenterVertically) {
            RecordingWave(
                level = recording.level,
                // Live whenever the microphone is open, not only once the gate
                // has called it speech: a quiet voice that has not crossed the
                // onset yet still moves the wave, which is the feedback that
                // tells the user the microphone hears them. A paused session is
                // the one time the wave must lie still — it is the visible proof
                // that nothing is being recorded.
                active = phase.isLive,
                color = colors.wave,
                idleColor = colors.waveIdle,
            )
            Spacer(Modifier.weight(1f))
            Text(
                text = timerText,
                style = MaterialTheme.typography.titleMedium.copy(
                    fontFamily = FontFamily.Monospace,
                    fontSize = 20.sp,
                ),
                color = colors.led,
                modifier = Modifier.clearAndSetSemantics { contentDescription = timerDescription },
            )
        }
        Spacer(Modifier.height(4.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(
                    text = stateText,
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    // A screen reader announces the phase changes without
                    // stealing focus from the composer.
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                )
                val line = errorText ?: transcript.ifEmpty { noisyHint ?: "" }
                if (line.isNotEmpty()) {
                    Text(
                        text = line,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (errorText != null) {
                            MaterialTheme.colorScheme.error
                        } else if (noisyHint != null && transcript.isEmpty()) {
                            MaterialTheme.colorScheme.tertiary
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Row(
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically,
                content = actions,
            )
        }
    }
}

/**
 * The level wave: one bar per recent audio frame, right to left.
 *
 * Bars are pushed on a fixed cadence ([WAVE_TICK_MS]), sampling the engine's
 * latest report, instead of on every change: a level that stays the same — a
 * quiet room, a held noise floor — must still produce new bars, or the strip
 * freezes and the user cannot tell a live microphone from a hung one. Heights
 * are smoothed with a fast attack and a slow release, so the wave rises with
 * the voice and falls back instead of flickering on every quiet frame. The
 * easing itself is [animateFloatAsState], which follows the platform animation
 * scale — with animations switched off the bars simply snap to the new level.
 *
 * When the room is truly silent the real level decays to zero, and a small
 * per-bar breath ([IDLE_RIPPLE_MIN]..[IDLE_RIPPLE_MAX]) keeps the strip moving:
 * the microphone is open, and the picture has to say so. Speech drowns the
 * breath the moment its level arrives — nothing here is a canned loop instead
 * of real data, the ripple only fills the silence the engine reports as such.
 */
@Composable
internal fun RecordingWave(
    level: Float,
    active: Boolean,
    color: Color,
    idleColor: Color,
) {
    // The engine's latest report, read by the tick loop below: composition
    // runs on the tick's own state, not on the level's changes.
    val latestLevel by rememberUpdatedState(level)
    val bars = remember { mutableStateListOf<Float>().apply { repeat(WAVE_BARS) { add(0f) } } }
    var tick by remember { mutableIntStateOf(0) }
    LaunchedEffect(active) {
        if (!active) return@LaunchedEffect
        while (true) {
            delay(WAVE_TICK_MS)
            val previous = bars.last()
            val current = latestLevel
            val smoothed = if (current > previous) current else previous * 0.75f + current * 0.25f
            bars.removeAt(0)
            bars.add(smoothed)
            tick++
        }
    }
    Row(
        horizontalArrangement = Arrangement.spacedBy(BAR_GAP),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        for (index in 0 until WAVE_BARS) {
            val target = if (active) {
                val room = bars[index]
                // Phase-offset per bar, so the breath travels along the strip
                // instead of pulsing as one block.
                val breath = IDLE_RIPPLE_MIN + (IDLE_RIPPLE_MAX - IDLE_RIPPLE_MIN) *
                    0.5f * (1f + sin((tick + index * 4) * 0.5f))
                max(room, breath)
            } else {
                0f
            }
            val height by animateFloatAsState(
                targetValue = target,
                animationSpec = tween(BAR_ANIMATION_MS),
                label = "recordingWaveBar",
            )
            Box(
                modifier = Modifier
                    .width(BAR_WIDTH)
                    .height(BAR_MIN_HEIGHT + (BAR_MAX_HEIGHT - BAR_MIN_HEIGHT) * height)
                    .clip(RoundedCornerShape(BAR_WIDTH))
                    .background(if (active) color else idleColor),
            )
        }
    }
}

/** One icon-only action: a 48 dp target, a vector icon and a spoken label. */
@Composable
internal fun RecordingAction(
    icon: org.jetbrains.compose.resources.DrawableResource,
    description: String,
    tint: Color,
    onClick: () -> Unit,
    enabled: Boolean = true,
) {
    IconButton(
        modifier = Modifier.size(48.dp).handCursor(),
        enabled = enabled,
        onClick = onClick,
    ) {
        Icon(
            imageVector = vectorResource(icon),
            contentDescription = description,
            tint = tint.copy(alpha = if (enabled) 1f else 0.38f),
            modifier = Modifier.size(24.dp),
        )
    }
}

/**
 * The session length, counted from the session start and frozen once the engine
 * stops listening: *Finalising*, *Error*, *Sending* and *Paused* must not keep
 * counting, or the number would claim the microphone was open when it was not.
 * A paused recording shows exactly what it had listened to — the carry in
 * [HandsFreeRecording.elapsedOffsetMs] — and a resumed session continues from
 * it, so the clock neither restarts nor jumps over the pause.
 */
@Composable
private fun rememberRecordingElapsed(recording: HandsFreeRecording): Long {
    val running = recording.phase.isLive
    val paused = recording.phase == RecordingPhase.Paused
    var elapsed by remember(recording.startedAt, recording.elapsedOffsetMs) {
        mutableStateOf(recording.elapsedOffsetMs)
    }
    LaunchedEffect(recording.startedAt, recording.elapsedOffsetMs, running, paused) {
        if (paused) {
            elapsed = recording.elapsedOffsetMs
            return@LaunchedEffect
        }
        if (!running) {
            elapsed = recording.elapsedOffsetMs + recording.startedAt.elapsedNow().inWholeMilliseconds
            return@LaunchedEffect
        }
        while (true) {
            elapsed = recording.elapsedOffsetMs + recording.startedAt.elapsedNow().inWholeMilliseconds
            delay(TIMER_TICK_MS)
        }
    }
    return elapsed
}

/** `m:ss` — the LED-clock format, always two digits for the seconds. */
private fun formatElapsed(elapsedMs: Long): String {
    val totalSeconds = (elapsedMs / 1_000).coerceAtLeast(0)
    val minutes = totalSeconds / 60
    val seconds = totalSeconds % 60
    return "$minutes:${seconds.toString().padStart(2, '0')}"
}
