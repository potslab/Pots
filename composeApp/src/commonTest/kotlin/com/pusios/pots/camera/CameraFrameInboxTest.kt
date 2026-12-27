package com.pusios.pots.camera

import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class CameraFrameInboxTest {

    @Test
    fun `frames are delivered in order and drain clears them`() = runTest {
        val inbox = CameraFrameInbox()
        val first = testFrame(id = "frame-1")
        val second = testFrame(id = "frame-2")

        inbox.add(first)
        inbox.add(second)
        assertEquals("frame-1", inbox.peek().first().id)

        val drained = inbox.drain()
        assertEquals(listOf("frame-1", "frame-2"), drained.map { it.id })
        assertTrue(inbox.peek().isEmpty())
        assertEquals(emptyList(), inbox.drain())
    }

    @Test
    fun `clear drops pending frames`() = runTest {
        val inbox = CameraFrameInbox()
        inbox.add(testFrame())

        inbox.clear()

        assertTrue(inbox.peek().isEmpty())
    }
}
