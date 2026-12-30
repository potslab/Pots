package com.pusios.pots.ui.media

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.focus.FocusRequester

/**
 * Focus triggers of the studio (plan §6.8, W10): every control that opens a
 * modal keeps a [FocusRequester] so the screen can return focus to it when the
 * modal closes. One holder instead of a dozen local remembers, passed down to
 * the top bar that owns the buttons.
 */
internal class StudioFocusRequests {
    val topBarImport = FocusRequester()
    val topBarModels = FocusRequester()
    val topBarProjects = FocusRequester()
    val topBarHistory = FocusRequester()
    val topBarSequence = FocusRequester()
    val topBarOverflow = FocusRequester()
    val chipModels = FocusRequester()
    val chipAspect = FocusRequester()
    val chipParam = FocusRequester()
    val statusHistory = FocusRequester()
    val errorAnotherModel = FocusRequester()
}

@Composable
internal fun rememberStudioFocusRequests(): StudioFocusRequests = remember { StudioFocusRequests() }
