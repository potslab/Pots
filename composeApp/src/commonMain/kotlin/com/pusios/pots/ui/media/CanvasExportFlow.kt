package com.pusios.pots.ui.media

// The export flow's two decisions that are not drawing: which state the frame
// tool is in, and which gesture one finger on the canvas gets.
//
// They live here, apart from the screen and the canvas composables, because
// both are the kind of thing that goes wrong silently — a mode nobody can leave,
// a drag that selects when it should pan — and neither needs a composition to
// be checked. The screen and the canvas call these; nothing here draws.

/**
 * The export flow's state: the armed frame tool and the frame.
 *
 * Whether the export dialog itself is open is owned by [MediaOverlayStack]
 * (`MediaOverlay.Export`, plan W1): arming the tool pops that frame, a finished
 * drag or «Отмена» pushes it back. One value here instead of three flags, so no
 * state can be left half-set (an armed tool with a closed dialog and no way
 * back, which is what a user who armed it by mistake used to be stuck in).
 */
internal data class ExportUiState(
    val regionTool: Boolean = false,
    val region: ExportScope.Region? = null,
) {
    /** «Выделить на канвасе»: the canvas takes the drag, the dialog steps aside. */
    fun armRegion(): ExportUiState = copy(regionTool = true)

    /** The drag finished: the dialog comes back on the frame. */
    fun takeRegion(frame: ExportScope.Region): ExportUiState = copy(regionTool = false, region = frame)

    /**
     * «Отмена» on the armed tool: the mode is off and the dialog is back with no
     * frame. Without this the only way out of the mode was to drag a frame
     * nobody wanted — the dialog was gone and the canvas read every drag as a
     * selection.
     */
    fun cancelRegion(): ExportUiState = copy(regionTool = false, region = null)

    /**
     * The frame is in screen px of the view it was dragged in, so a pan or a
     * recentre voids it: kept, it would hang over other content and the export
     * would crop the old view.
     */
    fun dropRegion(): ExportUiState = copy(region = null)
}

/** What one finger on the canvas does. */
internal enum class CanvasGesture {
    /** Inks a stroke (the draw dock is open). */
    Draw,

    /** Drags the export frame (the region tool is armed). */
    RegionFrame,

    /** Pans and zooms; a tap selects or clears the selection. */
    MoveAndZoom,
}

/**
 * The gesture the canvas takes. The armed frame tool owns the drag — panning
 * and zooming are off while it is on, a drag would otherwise do both — and every
 * other state pans and zooms, so cancelling the tool gives the canvas back.
 */
internal fun canvasGesture(draw: Boolean, regionTool: Boolean): CanvasGesture = when {
    draw -> CanvasGesture.Draw
    regionTool -> CanvasGesture.RegionFrame
    else -> CanvasGesture.MoveAndZoom
}
