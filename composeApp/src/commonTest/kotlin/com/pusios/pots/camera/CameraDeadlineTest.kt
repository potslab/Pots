package com.pusios.pots.camera

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class CameraDeadlineTest {

    @Test
    fun `one budget covers two steps so their sum never exceeds it`() = runTest {
        val deadline = CameraDeadline(1_200L)
        val timer = launch { deadline.arm() }
        val startedAt = testScheduler.currentTime

        // A slow shutter eats 700 ms of the shared budget...
        val first = deadline.run {
            delay(700L)
            "frame"
        }
        // ...so the description gets only the remaining 500 ms, not another full window.
        var descriptionRan = false
        val second = deadline.run {
            descriptionRan = true
            delay(700L)
            "description"
        }

        assertEquals("frame", first)
        assertNull(second)
        assertTrue(descriptionRan, "the step starts inside its remaining slices")
        assertEquals(1_200L, testScheduler.currentTime - startedAt)
        assertTrue(deadline.isExpired)
        timer.cancel()
    }

    @Test
    fun `an already spent budget runs nothing`() = runTest {
        val deadline = CameraDeadline(1_200L)
        deadline.expire()
        var ran = false

        val result = deadline.run {
            ran = true
            "never"
        }

        assertNull(result)
        assertTrue(!ran, "a spent deadline must not even start the work")
        assertEquals(0L, testScheduler.currentTime)
    }

    @Test
    fun `a step that ignores cancellation cannot hold the caller past the budget`() = runTest {
        val deadline = CameraDeadline(1_200L)
        val timer = launch { deadline.arm() }
        val startedAt = testScheduler.currentTime

        // NonCancellable stands in for a blocking JNI call: cancelling the job does not
        // stop the step, so awaiting it here would return long after the budget expired.
        val result = deadline.run {
            withContext(NonCancellable) {
                delay(5_000L)
                "late"
            }
        }

        assertNull(result)
        assertEquals(1_200L, testScheduler.currentTime - startedAt)
        timer.cancel()
    }

    @Test
    fun `fast work returns its value and leaves the deadline armed`() = runTest {
        val deadline = CameraDeadline(1_200L)
        val timer = launch { deadline.arm() }
        val startedAt = testScheduler.currentTime

        val result = deadline.run { "ok" }

        assertEquals("ok", result)
        assertEquals(0L, testScheduler.currentTime - startedAt)
        assertTrue(!deadline.isExpired)
        timer.cancel()
    }
}
