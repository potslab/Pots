package com.pusios.pots.ui.chat

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PotsLayoutPolicyTest {

    @Test
    fun `width classes cover 320 600 and 1200 dp`() {
        assertEquals(PotsWidthClass.Compact, potsWidthClass(320))
        assertEquals(PotsWidthClass.Medium, potsWidthClass(600))
        assertEquals(PotsWidthClass.Expanded, potsWidthClass(1200))
    }

    @Test
    fun `platform collapses while the keyboard is open`() {
        for (width in listOf(320, 600, 1200)) {
            assertTrue(potsLayoutPolicy(width, 1f, imeVisible = true).platformCollapsed)
            assertFalse(potsLayoutPolicy(width, 1f, imeVisible = false).platformCollapsed)
        }
    }

    @Test
    fun `the keyboard is the only thing that collapses the platform`() {
        for (width in listOf(320, 600, 1200)) {
            for (fontScale in listOf(1f, 1.5f)) {
                assertFalse(potsLayoutPolicy(width, fontScale, imeVisible = false).platformCollapsed)
            }
        }
    }

    @Test
    fun `touch targets stay 48 dp at every width and font scale`() {
        for (width in listOf(320, 600, 1200)) {
            for (fontScale in listOf(1f, 1.5f)) {
                assertEquals(48, potsLayoutPolicy(width, fontScale, imeVisible = false).minTouchTargetDp)
            }
        }
    }
}
