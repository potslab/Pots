package com.pusios.pots.ui.chat.composables

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlin.time.Clock

/** `0с`…`59с`, then `1:00`. Never negative, never pads the seconds under a minute. */
internal fun waitingLabel(elapsedMs: Long): String {
    val seconds = (elapsedMs / 1_000).coerceAtLeast(0)
    return if (seconds >= 60) "${seconds / 60}:${(seconds % 60).toString().padStart(2, '0')}" else "${seconds}с"
}

/**
 * A compact live waiting badge for the agent turn.
 *
 * The ring keeps moving while the model works, and the monospace timer makes it
 * obvious that Pots is doing something rather than stuck. It stops existing the
 * moment the first answer bubble appears; the frozen duration then travels to
 * the answer's metrics row.
 */
@Composable
fun WaitingTimer(
    startedAtMs: Long,
    modifier: Modifier = Modifier,
) {
    var nowMs by remember(startedAtMs) { mutableLongStateOf(Clock.System.now().toEpochMilliseconds()) }
    LaunchedEffect(startedAtMs) {
        while (true) {
            nowMs = Clock.System.now().toEpochMilliseconds()
            delay(200)
        }
    }
    val elapsedMs = (nowMs - startedAtMs).coerceAtLeast(0)
    val label = waitingLabel(elapsedMs)
    val transition = rememberInfiniteTransition(label = "waiting")
    val sweep by transition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(tween(1_400, easing = LinearEasing), RepeatMode.Restart),
        label = "sweep",
    )
    val accent = MaterialTheme.colorScheme.primary
    Box(modifier.size(38.dp), contentAlignment = Alignment.Center) {
        Canvas(Modifier.size(38.dp)) {
            val stroke = 2.5.dp.toPx()
            val inset = stroke / 2f
            val arcSize = Size(size.width - stroke, size.height - stroke)
            drawArc(
                color = accent.copy(alpha = 0.16f),
                startAngle = 0f,
                sweepAngle = 360f,
                useCenter = false,
                topLeft = Offset(inset, inset),
                size = arcSize,
                style = Stroke(stroke, cap = StrokeCap.Round),
            )
            drawArc(
                color = accent,
                startAngle = sweep - 90f,
                sweepAngle = 92f,
                useCenter = false,
                topLeft = Offset(inset, inset),
                size = arcSize,
                style = Stroke(stroke, cap = StrokeCap.Round),
            )
        }
        Text(
            text = label,
            color = accent,
            fontSize = 9.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
        )
    }
}
