package com.pusios.pots.ui.media

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Plan §6.3: the pure undo/redo history of the canvas. */
class MediaUndoHistoryTest {

    private fun entry(selectedId: String? = null, token: String? = null) = UndoEntry(elements = emptyList(), selectedId = selectedId, token = token)

    @Test
    fun emptyHistoryCannotUndoOrRedo() {
        val history = MediaUndoHistory()
        assertFalse(history.canUndo)
        assertFalse(history.canRedo)
        assertNull(history.undo())
        assertNull(history.redo())
        assertNull(history.peekUndo())
    }

    @Test
    fun pushThenUndoHandsBackTheBeforeState() {
        val history = MediaUndoHistory()
        history.push(entry(selectedId = "a"))
        assertTrue(history.canUndo)
        assertEquals("a", history.undo()?.selectedId)
        assertFalse(history.canUndo)
    }

    @Test
    fun redoReturnsWhatWasPushedAfterUndo() {
        val history = MediaUndoHistory()
        history.push(entry(selectedId = "before"))
        val before = history.undo()
        history.pushRedo(before!!)
        assertTrue(history.canRedo)
        assertEquals("before", history.redo()?.selectedId)
        assertFalse(history.canRedo)
    }

    @Test
    fun newPushClearsRedo() {
        val history = MediaUndoHistory()
        history.push(entry(selectedId = "a"))
        history.pushRedo(history.undo()!!)
        assertTrue(history.canRedo)
        history.push(entry(selectedId = "b"))
        assertFalse(history.canRedo)
        assertNull(history.redo())
    }

    @Test
    fun peekDoesNotConsume() {
        val history = MediaUndoHistory()
        history.push(entry(selectedId = "token"))
        assertEquals("token", history.peekUndo()?.selectedId)
        assertEquals("token", history.peekUndo()?.selectedId)
        assertTrue(history.canUndo)
    }

    @Test
    fun tokenIsKeptInTheEntry() {
        val history = MediaUndoHistory()
        history.push(entry(selectedId = "x", token = "del-1"))
        assertEquals("del-1", history.undo()?.token)
    }

    @Test
    fun oldestSnapshotFallsOffPastTheLimit() {
        val history = MediaUndoHistory()
        repeat(35) { index -> history.push(entry(selectedId = "s$index")) }
        var last: String? = null
        var count = 0
        while (true) {
            val popped = history.undo() ?: break
            last = popped.selectedId
            count++
        }
        assertEquals(MediaUndoHistory.UNDO_HISTORY_LIMIT, count)
        // Undo pops newest first, so the oldest surviving one is «s5».
        assertEquals("s5", last)
    }

    @Test
    fun limitIsThirty() {
        assertEquals(30, MediaUndoHistory.UNDO_HISTORY_LIMIT)
    }

    @Test
    fun clearDropsBothSides() {
        val history = MediaUndoHistory()
        history.push(entry(selectedId = "a"))
        history.pushRedo(history.undo()!!)
        history.push(entry(selectedId = "b"))
        history.clear()
        assertFalse(history.canUndo)
        assertFalse(history.canRedo)
        assertNull(history.peekUndo())
    }
}
