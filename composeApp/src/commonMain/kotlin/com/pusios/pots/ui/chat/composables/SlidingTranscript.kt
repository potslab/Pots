package com.pusios.pots.ui.chat.composables

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Index of the first line of a [window]-line tail. Below the window the whole
 * text is visible; above it the oldest lines leave the top, exactly one line
 * per new line, so the newest line is always the last one drawn.
 */
internal fun transcriptWindowStart(lineCount: Int, window: Int = 6): Int = (lineCount - window).coerceAtLeast(0)

/**
 * A six-line window over a growing transcript.
 *
 * The text is measured with the same style and width it is drawn with, so the
 * window can start at the first of the last six visual lines. When a new line
 * arrives, the oldest ones leave the top instead of the whole block being
 * ellipsized: the user always sees what was just recognised.
 */
@Composable
internal fun SlidingTranscript(
    transcript: String,
    modifier: Modifier = Modifier,
) {
    val style: TextStyle = MaterialTheme.typography.bodyMedium.copy(
        color = MaterialTheme.colorScheme.onSurface,
        lineHeight = 20.sp,
    )
    BoxWithConstraints(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 4.dp)
            .animateContentSize(),
    ) {
        val measurer = rememberTextMeasurer()
        val width = constraints.maxWidth.coerceAtLeast(1)
        val layout = remember(transcript, width, style) {
            measurer.measure(
                text = AnnotatedString(transcript),
                style = style,
                constraints = Constraints(maxWidth = width),
            )
        }
        val firstVisibleLine = transcriptWindowStart(layout.lineCount)
        val start = layout.getLineStart(firstVisibleLine)
        Text(
            text = transcript.substring(start),
            style = style,
            maxLines = 6,
            overflow = TextOverflow.Clip,
        )
    }
}
