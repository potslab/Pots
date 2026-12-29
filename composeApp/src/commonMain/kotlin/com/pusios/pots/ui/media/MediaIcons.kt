package com.pusios.pots.ui.media

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Redo
import androidx.compose.material.icons.filled.CenterFocusStrong
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.dp

/**
 * Icons of the studio's new actions, taken from the designer's §9 set
 * (`pots-media-icons`, path data copied verbatim). Built as `ImageVector`
 * with a black fill: `Icon` tints them with `LocalContentColor`, the same
 * pattern as `EraserIcon` in `MediaDrawMode.kt`.
 *
 * The two actions the set has no file for come from `material-icons-extended`
 * (declared as documented exceptions in the plan, §9 / W13).
 */

private fun mediaIcon(name: String, pathData: String): ImageVector = ImageVector.Builder(
    name = name,
    defaultWidth = 24.dp,
    defaultHeight = 24.dp,
    viewportWidth = 24f,
    viewportHeight = 24f,
).addPath(
    pathData = addPathNodes(pathData),
    fill = SolidColor(Color.Black),
).build()

/** `undo.svg` — canvas undo. */
internal val MediaUndoIcon: ImageVector by lazy {
    mediaIcon(
        name = "MediaUndo",
        pathData = "M12.5 8c-2.65 0-5.05.99-6.9 2.6L2 7v9h9l-3.62-3.62c1.39-1.16 3.16-1.88 5.12-1.88 " +
            "3.54 0 6.55 2.31 7.6 5.5l2.37-.78C21.08 11.03 17.15 8 12.5 8z",
    )
}

/** `folder-open.svg` — projects. */
internal val MediaProjectsIcon: ImageVector by lazy {
    mediaIcon(
        name = "MediaProjects",
        pathData = "M20 6h-8l-2-2H4c-1.1 0-1.99.9-1.99 2L2 18c0 1.1.9 2 2 2h16c1.1 0 2-.9 2-2V8c0-1.1-.9-2-2-2z" +
            "m0 12H4V8h16v10z",
    )
}

/** `project-save.svg` — export a `.potsproj`. */
internal val MediaProjectSaveIcon: ImageVector by lazy {
    mediaIcon(
        name = "MediaProjectSave",
        pathData = "M17 3H5a2 2 0 0 0-2 2v14a2 2 0 0 0 2 2h14c1.1 0 2-.9 2-2V7l-4-4z" +
            "m-5 16c-1.66 0-3-1.34-3-3s1.34-3 3-3 3 1.34 3 3-1.34 3-3 3zm3-10H5V5h10v4z",
    )
}

/** `error.svg` — generation error card. */
internal val MediaErrorIcon: ImageVector by lazy {
    mediaIcon(
        name = "MediaError",
        pathData = "M12 2C6.48 2 2 6.48 2 12s4.48 10 10 10 10-4.48 10-10S17.52 2 12 2z" +
            "m1 15h-2v-2h2v2zm0-4h-2V7h2v6z",
    )
}

/** `warning.svg` — text limit warning. */
internal val MediaWarningIcon: ImageVector by lazy {
    mediaIcon(
        name = "MediaWarning",
        pathData = "M1 21h22L12 2 1 21zm12-3h-2v-2h2v2zm0-4h-2v-4h2v4z",
    )
}

/** Material `Redo` (the set has no redo file). */
internal val MediaRedoIcon: ImageVector
    get() = Icons.AutoMirrored.Filled.Redo

/** Material `CenterFocusStrong` — recenter, no file in the set. */
internal val MediaRecenterIcon: ImageVector
    get() = Icons.Filled.CenterFocusStrong
