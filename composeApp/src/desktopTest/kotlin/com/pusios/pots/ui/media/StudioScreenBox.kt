package com.pusios.pots.ui.media

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.pusios.pots.ui.potsik.LocalPotsikStage
import com.pusios.pots.ui.potsik.PotsikStage

/**
 * Hosts the whole studio screen inside a fixed box at density 1, with
 * `LocalInspectionMode` on so the screen skips Koin and the real speech
 * recognizer (plan W9: layout tests must not need the app graph).
 */
@Composable
internal fun StudioScreenBox(
    viewModel: MediaStudioViewModel,
    widthDp: Int = 393,
    heightDp: Int = 760,
    fontScale: Float = 1f,
    onExitStudio: () -> Unit = {},
) {
    CompositionLocalProvider(
        LocalInspectionMode provides true,
        LocalPotsikStage provides PotsikStage(),
        LocalDensity provides Density(1f, fontScale),
    ) {
        MaterialTheme {
            Box(Modifier.requiredSize(widthDp.dp, heightDp.dp)) {
                MediaStudioScreenFull(viewModel, onExitStudio = onExitStudio)
            }
        }
    }
}

/** Lets the view-model coroutines (the fixture's test dispatcher) catch up. */
@OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)
internal fun ComposeUiTest.settle(fixture: MediaStudioVmFixture, advanceMs: Long = 0) {
    if (advanceMs > 0) fixture.testDispatcher.scheduler.advanceTimeBy(advanceMs)
    fixture.testDispatcher.scheduler.runCurrent()
    waitForIdle()
}
