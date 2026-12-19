package com.pusios.pots.ui.miniapp

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class MiniAppBackStackTest {

    @Test
    fun backWalksTheScreensItVisited() {
        val stack = MiniAppBackStack()
        assertTrue(stack.isAtRoot)

        stack.push("home")
        stack.push("details")

        assertFalse(stack.isAtRoot)
        assertEquals("details", stack.peek())
        assertEquals("details", stack.pop())
        assertEquals("home", stack.pop())
        assertNull(stack.pop())
        assertTrue(stack.isAtRoot)
    }

    @Test
    fun pushesCollapseConsecutiveDuplicatesAndBlanks() {
        val stack = MiniAppBackStack()
        stack.push("home")
        stack.push("home")
        stack.push("  ")
        stack.push("details")

        assertEquals(2, stack.size)
        assertEquals("details", stack.pop())
        assertEquals("home", stack.pop())
    }

    @Test
    fun clearReturnsToTheRootScreen() {
        val stack = MiniAppBackStack()
        stack.push("home")
        stack.push("details")
        stack.clear()

        assertTrue(stack.isAtRoot)
        assertNull(stack.pop())
    }
}
