package com.pusios.pots.ui.media

/**
 * One undo snapshot: the canvas as it was before a mutation. Layers are
 * immutable, so a snapshot is a list of references — cheap enough to take once
 * per transaction (plan §6.3, §10).
 */
internal data class UndoEntry(
    val elements: List<CanvasLayer>,
    val selectedId: String?,
    val token: String? = null,
)

/**
 * The pure undo/redo history of the studio canvas (no Compose, no ViewModel).
 *
 * The caller pushes the state *before* a mutation ([push]); [undo] hands back
 * the snapshot to restore and the caller moves the current state onto the redo
 * side with [pushRedo]. Any new push clears redo; over [limit] snapshots the
 * oldest one is dropped.
 */
internal class MediaUndoHistory(private val limit: Int = UNDO_HISTORY_LIMIT) {

    private val undoStack = ArrayDeque<UndoEntry>()
    private val redoStack = ArrayDeque<UndoEntry>()

    val canUndo: Boolean get() = undoStack.isNotEmpty()
    val canRedo: Boolean get() = redoStack.isNotEmpty()

    /** Records a before-state; redo is dropped, the oldest snapshot falls off past [limit]. */
    fun push(entry: UndoEntry) {
        redoStack.clear()
        undoStack.addLast(entry)
        while (undoStack.size > limit) undoStack.removeFirst()
    }

    /** The top before-state without removing it (used for the delete token check). */
    fun peekUndo(): UndoEntry? = undoStack.lastOrNull()

    /** Pops the top before-state; null when there is nothing to undo. */
    fun undo(): UndoEntry? = undoStack.removeLastOrNull()

    /** Pushes the current state onto the redo side; does not touch the undo stack. */
    fun pushRedo(entry: UndoEntry) {
        redoStack.addLast(entry)
    }

    /** Pops the top redo state; null when there is nothing to redo. */
    fun redo(): UndoEntry? = redoStack.removeLastOrNull()

    fun clear() {
        undoStack.clear()
        redoStack.clear()
    }

    companion object {
        const val UNDO_HISTORY_LIMIT = 30
    }
}
