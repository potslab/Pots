package com.pusios.pots.ui.potsik

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Where the capsule goes.
 *
 * Every branch of [potsikCloudPlacement] is checked without a device: the
 * arithmetic is the whole feature (a capsule half off the screen is a bug the
 * owner would find on his phone and nobody could reproduce), so the numbers
 * are asserted, not eyeballed.
 */
class PotsikCloudPlacementTest {

    private val density = 2f

    /** 176×72 dp at 2×. */
    private val cloudWidth = 352
    private val cloudHeight = 144

    private val margin = 16 // 8 dp
    private val aboveGap = 16 // 8 dp
    private val sideGap = 16 // 8 dp

    /** A 300 px character with the 96 dp bubble band above him: the window is 492 px tall. */
    private val characterPx = 300
    private val bubbleBand = 192
    private val petHeight = characterPx + bubbleBand
    private val petWidth = 300

    private val screenWidth = 1080
    private val screenHeight = 2400

    private fun place(
        petX: Int,
        petY: Int,
        screenWidth: Int = this.screenWidth,
        screenHeight: Int = this.screenHeight,
        petWidth: Int = this.petWidth,
        petHeight: Int = this.petHeight,
        characterPx: Int = this.characterPx,
    ) = potsikCloudPlacement(
        petX = petX,
        petY = petY,
        petWidth = petWidth,
        petHeight = petHeight,
        characterPx = characterPx,
        screenWidth = screenWidth,
        screenHeight = screenHeight,
        density = density,
        cloudWidthPx = cloudWidth,
        cloudHeightPx = cloudHeight,
    )

    @Test
    fun `over his head when there is room`() {
        val placement = place(petX = 400, petY = 1000)
        val headTop = 1000 + (petHeight - characterPx)
        assertEquals(PotsikCloudSide.Above, placement.side)
        // Centred on his head: window centre == head centre.
        assertEquals(400 + petWidth / 2, placement.x + cloudWidth / 2)
        // Its bottom sits the gap above the top of his head.
        assertEquals(headTop - aboveGap, placement.y + cloudHeight)
    }

    @Test
    fun `to the right when the head is too close to the top`() {
        // Dragged up past the edge — FLAG_LAYOUT_NO_LIMITS allows it, and the
        // capsule must still open somewhere sensible.
        val placement = place(petX = 300, petY = -100)
        assertEquals(PotsikCloudSide.Right, placement.side)
        // The gap is measured from his shoulder — the window is his width here.
        val bodyRight = 300 + (petWidth - characterPx) / 2 + characterPx
        assertEquals(bodyRight + sideGap, placement.x)
        // Vertically centred on his head.
        val headTop = -100 + (petHeight - characterPx)
        assertEquals(headTop + characterPx / 2, placement.y + cloudHeight / 2)
    }

    @Test
    fun `to the left when the right side is taken`() {
        val placement = place(petX = 700, petY = -100)
        assertEquals(PotsikCloudSide.Left, placement.side)
        val bodyLeft = 700 + (petWidth - characterPx) / 2
        assertEquals(bodyLeft - sideGap - cloudWidth, placement.x)
    }

    @Test
    fun `the side branches count from his body, not from the window's edge`() {
        // The window is wider than he is (the bubble's room), so its edges sit
        // (W − C) / 2 away from him: measuring the 8 dp gap from them hung the
        // capsule 67 dp off his shoulder at the smallest size.
        val window = 382 // a 191 dp window at 2× around a 300 px body
        val bodyLeft = 300 + (window - characterPx) / 2
        val bodyRight = bodyLeft + characterPx

        val right = place(petX = 300, petY = -100, petWidth = window)
        assertEquals(PotsikCloudSide.Right, right.side)
        assertEquals(bodyRight + sideGap, right.x)
        assertTrue(
            right.x < 300 + window + sideGap,
            "the gap must not be measured from the window's edge: x=${right.x}",
        )

        // The same on the left: 700 px from the left, the right side is taken.
        val left = place(petX = 700, petY = -100, petWidth = window)
        assertEquals(PotsikCloudSide.Left, left.side)
        assertEquals(700 + (window - characterPx) / 2 - sideGap - cloudWidth, left.x)
        assertTrue(
            left.x > 700 - sideGap - cloudWidth,
            "the capsule must not start at the window's edge: x=${left.x}",
        )
    }

    @Test
    fun `back over his head when neither side fits`() {
        // A narrow screen and a character in the middle: nowhere to go but up.
        val placement = place(petX = 60, petY = -100, screenWidth = 380)
        assertEquals(PotsikCloudSide.Above, placement.side)
        // Clamped into the visible area rather than off the screen.
        assertEquals(margin, placement.x)
        assertTrue(placement.y >= margin)
    }

    @Test
    fun `stays on the screen at every edge`() {
        val corners = listOf(
            0 to 0,
            screenWidth - petWidth to 0,
            0 to screenHeight - petHeight,
            screenWidth - petWidth to screenHeight - petHeight,
            // And past them: he can be dragged over the edge.
            -petWidth / 2 to -200,
            screenWidth to screenHeight,
        )
        for ((x, y) in corners) {
            val placement = place(petX = x, petY = y)
            assertTrue(
                placement.x >= margin && placement.x + cloudWidth <= screenWidth - margin,
                "x=${placement.x} with the character at ($x, $y)",
            )
            assertTrue(
                placement.y >= margin && placement.y + cloudHeight <= screenHeight - margin,
                "y=${placement.y} with the character at ($x, $y)",
            )
        }
    }

    @Test
    fun `a screen narrower than the capsule still puts it at the left margin`() {
        // 170 dp wide: the capsule (176 dp) does not fit at all.
        val placement = place(petX = 20, petY = 400, screenWidth = 340)
        assertEquals(margin, placement.x)
    }

    @Test
    fun `the menu window is the capsule plus its tail`() {
        assertEquals(
            PotsikCloudSize(POTSIK_CLOUD_WIDTH_DP, POTSIK_CLOUD_WINDOW_HEIGHT_DP),
            potsikCloudWindowSize(PotsikCloudState()),
        )
        assertEquals(72f, POTSIK_CLOUD_WINDOW_HEIGHT_DP)
    }

    @Test
    fun `the menu window grows by the notice line when there is no recognizer`() {
        val withVoice = potsikCloudWindowSize(PotsikCloudState(), voiceAvailable = true)
        val withoutVoice = potsikCloudWindowSize(PotsikCloudState(), voiceAvailable = false)
        assertEquals(POTSIK_CLOUD_WIDTH_DP, withoutVoice.widthDp)
        assertEquals(withVoice.heightDp + POTSIK_CLOUD_NOTICE_HEIGHT_DP, withoutVoice.heightDp)
        // The line lives on the menu only, so a pill is the same size either way.
        assertEquals(
            potsikCloudWindowSize(PotsikCloudState(phase = PotsikCloudPhase.Listening), voiceAvailable = true),
            potsikCloudWindowSize(PotsikCloudState(phase = PotsikCloudPhase.Listening), voiceAvailable = false),
        )
    }

    @Test
    fun `the thinking pill is shorter than the menu`() {
        val pill = potsikCloudWindowSize(PotsikCloudState(phase = PotsikCloudPhase.Thinking))
        assertEquals(POTSIK_CLOUD_PILL_WIDTH_DP, pill.widthDp)
        assertTrue(pill.heightDp < POTSIK_CLOUD_WINDOW_HEIGHT_DP)
    }

    @Test
    fun `listening is the voice bubble, not the pill`() {
        val bubble = potsikCloudWindowSize(PotsikCloudState(phase = PotsikCloudPhase.Listening))
        assertEquals(POTSIK_CLOUD_VOICE_WIDTH_DP, bubble.widthDp)
        assertEquals(POTSIK_CLOUD_VOICE_HEIGHT_DP + POTSIK_CLOUD_TAIL_HEIGHT_DP, bubble.heightDp)
        assertEquals(104f, bubble.heightDp)
        // The widest row is the live text plus the four 48 dp actions and their
        // 4 dp gaps, inside the plate's 8 dp padding: 4×48 + 3×4 + 2×8 = 224,
        // and the text needs room beside them, which is what the 288 buys.
        assertTrue(bubble.widthDp >= 4f * POTSIK_CLOUD_BUTTON_DP + 3 * 4 + 2 * POTSIK_CLOUD_GAP_DP)
        assertTrue(bubble.widthDp > POTSIK_CLOUD_PILL_WIDTH_DP)
    }

    @Test
    fun `a failed voice session keeps the bubble, not the pill`() {
        // With a recording behind it, the error is the plate's own row — the
        // reason, the live text and «Повторить» — and the pill cannot hold it.
        val failed = PotsikCloudState(phase = PotsikCloudPhase.Error, trouble = PotsikCloudTrouble.NoMatch)
        assertEquals(
            potsikCloudWindowSize(PotsikCloudState(phase = PotsikCloudPhase.Listening)),
            potsikCloudWindowSize(failed, voiceBubble = true),
        )
        // An error without a session behind it — a failed screen capture, an
        // unsent question — stays the pill it always was.
        assertEquals(
            potsikCloudWindowSize(PotsikCloudState(phase = PotsikCloudPhase.Thinking)),
            potsikCloudWindowSize(failed),
        )
    }

    @Test
    fun `the bubble is drawn for a live session and for a failed one`() {
        val listening = PotsikCloudState(phase = PotsikCloudPhase.Listening)
        val error = PotsikCloudState(phase = PotsikCloudPhase.Error)
        assertTrue(potsikCloudShowsVoiceBubble(listening, hasRecording = true))
        assertTrue(potsikCloudShowsVoiceBubble(error, hasRecording = true))
        assertFalse(potsikCloudShowsVoiceBubble(error, hasRecording = false))
        assertFalse(potsikCloudShowsVoiceBubble(PotsikCloudState(phase = PotsikCloudPhase.Menu), hasRecording = true))
        assertFalse(potsikCloudShowsVoiceBubble(PotsikCloudState(phase = PotsikCloudPhase.TextInput), hasRecording = true))
    }

    @Test
    fun `the bubble fits a 320 dp screen with the edge margins`() {
        // 288 + 2×8 = 304 ≤ 320: the narrowest phone the app supports.
        assertTrue(POTSIK_CLOUD_VOICE_WIDTH_DP + 2 * POTSIK_CLOUD_EDGE_MARGIN_DP <= 320f)
    }

    /** The voice bubble at 2×: 288×96 dp, plus the 8 dp tail the window carries. */
    private val bubbleWidth = 576
    private val bubbleHeight = 208

    private fun voicePlace(
        petX: Int,
        petY: Int,
        screenWidth: Int = this.screenWidth,
        screenHeight: Int = this.screenHeight,
        petWidth: Int = this.petWidth,
        petHeight: Int = this.petHeight,
        characterPx: Int = this.characterPx,
    ) = potsikVoiceBubblePlacement(
        petX = petX,
        petY = petY,
        petWidth = petWidth,
        petHeight = petHeight,
        characterPx = characterPx,
        screenWidth = screenWidth,
        screenHeight = screenHeight,
        density = density,
        bubbleWidthPx = bubbleWidth,
        bubbleHeightPx = bubbleHeight,
    )

    @Test
    fun `the voice bubble sits over his head when there is room`() {
        val placement = voicePlace(petX = 400, petY = 1000)
        val headTop = 1000 + (petHeight - characterPx)
        assertEquals(PotsikVoiceTail.Down, placement.tail)
        assertEquals(400 + petWidth / 2, placement.x + bubbleWidth / 2)
        assertEquals(headTop - aboveGap, placement.y + bubbleHeight)
    }

    @Test
    fun `at the top edge the bubble goes under him instead of on his head`() {
        // Dragged up past the top edge: there is no room above for 104 dp, and
        // the pill's own «beside him» branch can never fit 288 dp — the old rule
        // ended in «above, clamped», which covered his head by 16 dp.
        val placement = voicePlace(petX = 300, petY = -100)
        val headTop = -100 + (petHeight - characterPx)
        assertTrue(headTop - aboveGap - bubbleHeight < margin, "the premise: no room above")
        assertEquals(PotsikVoiceTail.Up, placement.tail)
        // Below the whole window: his feet plus the same 8 dp gap.
        assertEquals(-100 + petHeight + aboveGap, placement.y)
        // And clear of his head, which is what the bubble is for.
        assertTrue(placement.y >= headTop + characterPx)
    }

    @Test
    fun `the voice bubble stays on the screen at every edge`() {
        val corners = listOf(
            0 to 0,
            screenWidth - petWidth to 0,
            0 to screenHeight - petHeight,
            screenWidth - petWidth to screenHeight - petHeight,
            -petWidth / 2 to -200,
            screenWidth to screenHeight,
        )
        for ((x, y) in corners) {
            val placement = voicePlace(petX = x, petY = y)
            assertTrue(
                placement.x >= margin && placement.x + bubbleWidth <= screenWidth - margin,
                "x=${placement.x} with the character at ($x, $y)",
            )
            assertTrue(
                placement.y >= margin && placement.y + bubbleHeight <= screenHeight - margin,
                "y=${placement.y} with the character at ($x, $y)",
            )
        }
    }

    @Test
    fun `nowhere to go falls back to above, clamped, with the tail down`() {
        // A screen shorter than the character's own window: neither above nor
        // below fits, and half a bubble on the screen beats none.
        val placement = voicePlace(petX = 100, petY = 0, screenHeight = 300)
        assertEquals(PotsikVoiceTail.Down, placement.tail)
        assertEquals(margin, placement.y)
        assertEquals(margin, placement.x)
    }

    @Test
    fun `a snapshot from the assist invocation adds the note above the pill`() {
        val without = potsikCloudWindowSize(PotsikCloudState(phase = PotsikCloudPhase.Listening))
        val with = potsikCloudWindowSize(
            PotsikCloudState(phase = PotsikCloudPhase.Listening, assistContext = true),
        )
        assertTrue(potsikCloudShowsAssistNote(PotsikCloudState(phase = PotsikCloudPhase.Listening, assistContext = true)))
        assertEquals(without.widthDp, with.widthDp)
        assertEquals(without.heightDp + POTSIK_CLOUD_NOTICE_HEIGHT_DP, with.heightDp)
        // No snapshot, no note — the window is the plain pill.
        assertTrue(!potsikCloudShowsAssistNote(PotsikCloudState(phase = PotsikCloudPhase.Listening)))
        // The field and the shot pill are windows of their own size: no line.
        assertTrue(!potsikCloudShowsAssistNote(PotsikCloudState(phase = PotsikCloudPhase.TextInput, assistContext = true)))
        assertEquals(
            potsikCloudWindowSize(PotsikCloudState(phase = PotsikCloudPhase.TextInput)),
            potsikCloudWindowSize(PotsikCloudState(phase = PotsikCloudPhase.TextInput, assistContext = true)),
        )
    }

    @Test
    fun `the text field is wider than the menu and tall enough for the field`() {
        val field = potsikCloudWindowSize(PotsikCloudState(phase = PotsikCloudPhase.TextInput))
        assertEquals(POTSIK_CLOUD_INPUT_WIDTH_DP, field.widthDp)
        assertTrue(field.widthDp > POTSIK_CLOUD_WIDTH_DP, "a sentence has to be readable while it is typed")
        // A 56 dp OutlinedTextField plus the 8 dp padding on both sides and the tail.
        assertEquals(POTSIK_CLOUD_INPUT_HEIGHT_DP, field.heightDp)
        assertEquals(56f + POTSIK_CLOUD_GAP_DP * 2 + POTSIK_CLOUD_TAIL_HEIGHT_DP, field.heightDp)
    }

    @Test
    fun `the text field's window is lifted above the keyboard`() {
        // A field in the bottom half would be drawn under the IME: an overlay
        // is always below the keyboard, and no inset ever moves it.
        val height = 144
        val screen = 2400
        assertEquals(2400 / 2 - height, potsikCloudInputTop(y = 1900, windowHeightPx = height, screenHeightPx = screen))
        // Already high enough: the placement above his head is left alone.
        assertEquals(600, potsikCloudInputTop(y = 600, windowHeightPx = height, screenHeightPx = screen))
        // A screen shorter than the window keeps the field on it.
        assertEquals(0, potsikCloudInputTop(y = 900, windowHeightPx = 2000, screenHeightPx = screen))
    }

    @Test
    fun `the capsule is built from its own parts`() {
        // Four 48 dp slots — voice, text, «Пин» and the screen — three 8 dp gaps
        // between them and an 8 dp padding on each side.
        assertEquals(
            POTSIK_CLOUD_WIDTH_DP,
            POTSIK_CLOUD_BUTTON_DP * 4 + POTSIK_CLOUD_GAP_DP * 3 + POTSIK_CLOUD_GAP_DP * 2,
        )
        // One row of 48 dp inside an 8 dp padding on each side.
        assertEquals(POTSIK_CLOUD_HEIGHT_DP, POTSIK_CLOUD_BUTTON_DP + POTSIK_CLOUD_GAP_DP * 2)
    }
}
