package com.pusios.pots.ui.chat

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PotsLayoutPolicyTest {

    @Test
    fun `width classes cover 320 600 and 1200 dp`() {
        val compact = potsLayoutPolicy(widthDp = 320, fontScale = 1f, imeVisible = false)
        val medium = potsLayoutPolicy(widthDp = 600, fontScale = 1f, imeVisible = false)
        val expanded = potsLayoutPolicy(widthDp = 1200, fontScale = 1f, imeVisible = false)

        assertEquals(PotsWidthClass.Compact, compact.widthClass)
        assertEquals(PotsWidthClass.Medium, medium.widthClass)
        assertEquals(PotsWidthClass.Expanded, expanded.widthClass)
        assertEquals(48, compact.minTouchTargetDp)
        assertEquals(48, expanded.minTouchTargetDp)
    }

    @Test
    fun `platform collapses while the keyboard is open`() {
        for (width in listOf(320, 600, 1200)) {
            assertTrue(potsLayoutPolicy(width, 1f, imeVisible = true).platformCollapsed)
            assertFalse(potsLayoutPolicy(width, 1f, imeVisible = false).platformCollapsed)
        }
    }

    @Test
    fun `chips scroll on compact widths and at large font scales`() {
        assertTrue(potsLayoutPolicy(320, 1f, imeVisible = false).platformScrollable)
        assertFalse(potsLayoutPolicy(600, 1f, imeVisible = false).platformScrollable)
        assertFalse(potsLayoutPolicy(1200, 1f, imeVisible = false).platformScrollable)
        assertTrue(potsLayoutPolicy(1200, 1.5f, imeVisible = false).platformScrollable)
    }

    @Test
    fun `panels stay inline instead of floating over messages`() {
        for (width in listOf(320, 600, 1200)) {
            assertTrue(potsLayoutPolicy(width, 1f, imeVisible = false).inlinePanels)
        }
    }
}
