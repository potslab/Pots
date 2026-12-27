package com.pusios.pots.ui.potsik

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * The screenshot bubble's state machine: capture → bubble (nothing sent by
 * itself), the four actions, the draft and the errors.
 *
 * The owner's defect was that the frame was sent at once and the bubble never
 * appeared; the rule that replaces it is «снял → облачко, запрос отправляет
 * пользователь». These tests prove the rule without a phone: the machine has no
 * side effects at all, and [PotsikShotFlow.captured] cannot ask anything.
 */
class PotsikShotFlowTest {

    private fun shot(width: Int = 1080, height: Int = 2400) = PotsikShot(width, height, ByteArray(4))

    @Test
    fun `a captured frame opens the bubble and asks nothing`() {
        val flow = PotsikShotFlow()
        val frame = shot()

        flow.captured(frame)

        val state = flow.state.value
        assertEquals(PotsikShotStep.Preview, state.step)
        assertSame(frame, state.shot)
        assertTrue(state.hasShot)
        // No automatic send exists on the machine at all: the only way to get a
        // question is to call one of the ask functions, and each of them needs
        // the user's own action (text, voice, or the bubble's send).
        assertEquals(PotsikShotAction.Nothing, flow.askText(), "the bubble itself has not asked anything")
    }

    @Test
    fun `cancel drops the frame and the draft`() {
        val flow = PotsikShotFlow()
        flow.captured(shot())
        flow.editDraft("черновик")
        flow.openText()

        flow.cancel()

        val state = flow.state.value
        assertEquals(PotsikShotStep.None, state.step)
        assertNull(state.shot)
        assertEquals("", state.draft, "отмена очищает и черновик")
    }

    @Test
    fun `text opens the field with the frame attached and keeps the draft`() {
        val flow = PotsikShotFlow()
        flow.captured(shot())
        flow.editDraft("что на экране")

        assertTrue(flow.openText())
        assertEquals(PotsikShotStep.Text, flow.state.value.step)
        assertTrue(flow.state.value.hasShot, "the frame is already attached when the field opens")
        assertEquals("что на экране", flow.state.value.draft, "opening the field must not lose the draft")

        val action = flow.askText()
        assertEquals(PotsikShotAction.Ask("что на экране"), action)
        assertIs<PotsikShotAction.Ask>(action)
        flow.sent(flow.state.value.shot)
        assertEquals(PotsikShotStep.None, flow.state.value.step)
        assertNull(flow.state.value.shot, "the frame goes with the question")
    }

    @Test
    fun `closing the field keeps the frame and returns to the bubble`() {
        val flow = PotsikShotFlow()
        val frame = shot()
        flow.captured(frame)
        flow.editDraft("недописано")
        flow.openText()

        val step = flow.closeText()

        assertEquals(PotsikShotStep.Preview, step)
        assertEquals(PotsikShotStep.Preview, flow.state.value.step)
        assertSame(frame, flow.state.value.shot)
        assertEquals("недописано", flow.state.value.draft)
    }

    @Test
    fun `voice keeps the frame and sends the spoken caption with it`() {
        val flow = PotsikShotFlow()
        val frame = shot()
        flow.captured(frame)

        assertTrue(flow.startVoice())
        assertEquals(PotsikShotStep.Voice, flow.state.value.step)
        assertSame(frame, flow.state.value.shot)

        val action = flow.askVoice("что за окно")
        assertEquals(PotsikShotAction.Ask("что за окно"), action)
        // The bare send and the typed send are not the voice step's actions.
        assertEquals(PotsikShotAction.Nothing, flow.askText())
        assertEquals(PotsikShotAction.Nothing, flow.askBare("подпись"))

        flow.sent(frame)
        assertEquals(PotsikShotStep.None, flow.state.value.step)
        assertNull(flow.state.value.shot)
    }

    @Test
    fun `voice cancel returns to the bubble with the frame still in hand`() {
        val flow = PotsikShotFlow()
        val frame = shot()
        flow.captured(frame)
        flow.startVoice()

        val step = flow.stopVoice()

        assertEquals(PotsikShotStep.Preview, step)
        assertSame(frame, flow.state.value.shot)
    }

    @Test
    fun `dictation can be folded into the field without sending`() {
        val flow = PotsikShotFlow()
        flow.captured(shot())
        flow.startVoice()

        assertTrue(flow.voiceToText("наговорено"))
        assertEquals(PotsikShotStep.Text, flow.state.value.step)
        assertEquals("наговорено", flow.state.value.draft)
        assertEquals(PotsikShotAction.Ask("наговорено"), flow.askText())
    }

    @Test
    fun `send bare uses the default caption`() {
        val flow = PotsikShotFlow()
        flow.captured(shot())

        val action = flow.askBare("Это скриншот моего экрана. Посмотри, что на нём.")

        assertEquals(PotsikShotAction.Ask("Это скриншот моего экрана. Посмотри, что на нём."), action)
        // The typed and voiced sends are not the bubble's own send.
        assertEquals(PotsikShotAction.Nothing, flow.askText())
        assertEquals(PotsikShotAction.Nothing, flow.askVoice("сказано"))
    }

    @Test
    fun `an empty question is not sent`() {
        val flow = PotsikShotFlow()
        flow.captured(shot())
        assertEquals(PotsikShotAction.Nothing, flow.askBare("   "))

        flow.openText()
        assertEquals(PotsikShotAction.Nothing, flow.askText(), "an empty field sends nothing")
        flow.editDraft("   ")
        assertEquals(PotsikShotAction.Nothing, flow.askText())

        flow.startVoice()
        assertEquals(PotsikShotAction.Nothing, flow.askVoice("  "))
        assertTrue(flow.state.value.hasShot, "a refused question does not spend the frame")
    }

    @Test
    fun `a failed ask keeps the frame for a retry`() {
        val flow = PotsikShotFlow()
        val frame = shot()
        flow.captured(frame)
        flow.askBare("подпись")

        flow.failed()

        assertEquals(PotsikShotStep.Preview, flow.state.value.step)
        assertSame(frame, flow.state.value.shot)
        assertEquals(PotsikShotAction.Ask("подпись"), flow.askBare("подпись"))
    }

    @Test
    fun `text and voice need a frame in hand`() {
        val flow = PotsikShotFlow()

        assertFalse(flow.openText())
        assertFalse(flow.startVoice())
        assertFalse(flow.voiceToText("текст"))
        assertEquals(PotsikShotAction.Nothing, flow.askBare("подпись"))
        assertEquals(PotsikShotStep.None, flow.state.value.step)
    }

    @Test
    fun `a second capture replaces the frame in hand`() {
        val flow = PotsikShotFlow()
        val first = shot(width = 100)
        val second = shot(width = 200)
        flow.captured(first)

        flow.captured(second)

        assertEquals(PotsikShotStep.Preview, flow.state.value.step)
        assertSame(second, flow.state.value.shot)
        // An older question completing later must not throw the newer frame away.
        flow.sent(first)
        assertSame(second, flow.state.value.shot)
        assertEquals(PotsikShotStep.Preview, flow.state.value.step)
    }

    @Test
    fun `a newer capture while typing keeps the draft and opens a fresh bubble`() {
        val flow = PotsikShotFlow()
        flow.captured(shot(width = 100))
        flow.editDraft("набранное")
        flow.openText()

        flow.captured(shot(width = 200))

        assertEquals(PotsikShotStep.Preview, flow.state.value.step)
        assertEquals("набранное", flow.state.value.draft, "the draft survives a new frame")
    }

    @Test
    fun `dropping the frame ends the request without sending`() {
        val flow = PotsikShotFlow()
        flow.captured(shot())
        flow.editDraft("черновик")

        flow.dropped()

        assertEquals(PotsikShotStep.None, flow.state.value.step)
        assertNull(flow.state.value.shot)
        assertEquals(PotsikShotAction.Nothing, flow.askBare("подпись"))
    }
}
