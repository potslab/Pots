package com.pusios.pots.overlay

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Taps outside the overlay windows belong to the app underneath.
 *
 * The character's and the cloud's windows are unfocusable, and
 * FLAG_NOT_FOCUSABLE only implies FLAG_NOT_TOUCH_MODAL while it is set. The
 * cloud drops NOT_FOCUSABLE for its text field — without NOT_TOUCH_MODAL
 * spelled out, the focusable window turns modal and eats every tap on the
 * screen, the ones beside it included.
 */
class PotsOverlayWindowFlagsTest {

    @Test
    fun `both overlay windows pass taps outside their rect through`() {
        val flags = overlayWindowFlags()
        assertTrue(
            flags and WINDOW_FLAG_NOT_TOUCH_MODAL != 0,
            "an overlay window without NOT_TOUCH_MODAL is modal and swallows every touch on the screen",
        )
        assertTrue(flags and WINDOW_FLAG_WATCH_OUTSIDE_TOUCH != 0, "a tap beside the capsule is still an ACTION_OUTSIDE")
        assertTrue(flags and WINDOW_FLAG_NOT_FOCUSABLE != 0, "a menu-phase window must not steal the keyboard")
    }

    @Test
    fun `dropping focusable for the text field keeps taps outside passing through`() {
        val focused = withInputFocus(overlayWindowFlags(), focused = true)
        assertEquals(
            0,
            focused and WINDOW_FLAG_NOT_FOCUSABLE,
            "the text field needs the keyboard, so the window must be focusable",
        )
        assertTrue(
            focused and WINDOW_FLAG_NOT_TOUCH_MODAL != 0,
            "this is the defect the explicit flag prevents: focusable + no NOT_TOUCH_MODAL turns the cloud modal",
        )
        val unfocused = withInputFocus(focused, focused = false)
        assertTrue(unfocused and WINDOW_FLAG_NOT_FOCUSABLE != 0)
        assertTrue(unfocused and WINDOW_FLAG_NOT_TOUCH_MODAL != 0)
        assertEquals(overlayWindowFlags(), unfocused, "focus off restores exactly the shared flags")
    }
}
