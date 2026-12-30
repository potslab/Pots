package com.pusios.pots.ui.chat

import com.pusios.pots.handsfree.HandsFreeStatus
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PotsVoiceModesTest {

    @Test
    fun `one microphone one mode - switching closes the previous one first`() {
        val dictation = potsVoiceSelect(PotsVoiceState(), PotsVoiceMode.Dictation, noteAvailable = false)
        assertEquals(PotsVoiceMode.Dictation, dictation.state.mode)
        assertEquals(listOf(PotsVoiceEffect.OpenMicrophone), dictation.effects)

        val handsFree = potsVoiceSelect(dictation.state, PotsVoiceMode.HandsFree, noteAvailable = false)
        assertEquals(PotsVoiceMode.HandsFree, handsFree.state.mode)
        assertEquals(
            listOf(PotsVoiceEffect.CloseMicrophone, PotsVoiceEffect.OpenMicrophone),
            handsFree.effects,
        )
        assertTrue(handsFree.effects.indexOf(PotsVoiceEffect.CloseMicrophone) < handsFree.effects.indexOf(PotsVoiceEffect.OpenMicrophone))
    }

    /**
     * The screen calls `potsVoiceSelect(previous, target)` — the same target the
     * user tapped. Tapping the active chip must close the mode and never reopen
     * the microphone. Also covers a caller that turns the active target into
     * `Off` itself: both conventions are safe.
     */
    @Test
    fun `tapping the active chip closes it without reopening the microphone`() {
        for (mode in listOf(PotsVoiceMode.Dictation, PotsVoiceMode.HandsFree)) {
            val state = PotsVoiceState(mode = mode)

            val sameTarget = potsVoiceSelect(state, mode, noteAvailable = false)
            assertEquals(PotsVoiceMode.Off, sameTarget.state.mode, "same target for $mode")
            assertEquals(listOf(PotsVoiceEffect.CloseMicrophone), sameTarget.effects, "same target for $mode")
            assertFalse(PotsVoiceEffect.OpenMicrophone in sameTarget.effects, "same target for $mode")

            val explicitOff = potsVoiceSelect(state, PotsVoiceMode.Off, noteAvailable = false)
            assertEquals(PotsVoiceMode.Off, explicitOff.state.mode, "explicit Off from $mode")
            assertEquals(listOf(PotsVoiceEffect.CloseMicrophone), explicitOff.effects, "explicit Off from $mode")
            assertFalse(PotsVoiceEffect.OpenMicrophone in explicitOff.effects, "explicit Off from $mode")
        }
    }

    @Test
    fun `closing dictation releases the microphone and keeps the composer text`() {
        // The transcript lives in the composer field (`applyDictation`), so the
        // mode only has to stop listening; it must not ask for text of its own.
        val off = potsVoiceSelect(PotsVoiceState(mode = PotsVoiceMode.Dictation), PotsVoiceMode.Dictation, noteAvailable = false)
        assertEquals(PotsVoiceMode.Off, off.state.mode)
        assertEquals(listOf(PotsVoiceEffect.CloseMicrophone), off.effects)
    }

    @Test
    fun `a handsfree loop that went idle drops the platform highlight`() {
        val running = potsVoiceReconcile(PotsVoiceState(mode = PotsVoiceMode.HandsFree), HandsFreeStatus.Listening)
        assertEquals(PotsVoiceMode.HandsFree, running.mode)

        val stopped = potsVoiceReconcile(PotsVoiceState(mode = PotsVoiceMode.HandsFree), HandsFreeStatus.Idle)
        assertEquals(PotsVoiceMode.Off, stopped.mode)

        // After the highlight fell, the next tap is a clean start: no stale
        // owner to close, so no CloseMicrophone/OpenMicrophone restart that
        // could auto-send a phrase.
        val nextTap = potsVoiceSelect(stopped, PotsVoiceMode.HandsFree, noteAvailable = false)
        assertEquals(PotsVoiceMode.HandsFree, nextTap.state.mode)
        assertEquals(listOf(PotsVoiceEffect.OpenMicrophone), nextTap.effects)
    }

    /**
     * «Оставить текст» ends the session through the same Idle status as a
     * hands-free goodbye, so dictation gets the same rule: the chip falls with
     * the microphone and the next tap starts a fresh session in one tap.
     */
    @Test
    fun `keep text from dictation drops the highlight and the next tap starts cleanly`() {
        val running = potsVoiceReconcile(PotsVoiceState(mode = PotsVoiceMode.Dictation), HandsFreeStatus.Listening)
        assertEquals(PotsVoiceMode.Dictation, running.mode)

        val kept = potsVoiceReconcile(PotsVoiceState(mode = PotsVoiceMode.Dictation), HandsFreeStatus.Idle)
        assertEquals(PotsVoiceMode.Off, kept.mode)

        val nextTap = potsVoiceSelect(kept, PotsVoiceMode.Dictation, noteAvailable = false)
        assertEquals(PotsVoiceMode.Dictation, nextTap.state.mode)
        assertEquals(listOf(PotsVoiceEffect.OpenMicrophone), nextTap.effects)
        assertFalse(PotsVoiceEffect.CloseMicrophone in nextTap.effects)
    }

    @Test
    fun `dictation never forces the speech output on`() {
        // Entering hands-free always starts with the voice on; entering dictation
        // must leave the user's «Озвучка» setting alone — the mode only writes
        // text and has nothing to say.
        assertFalse(
            potsVoiceShouldEnableSpeechOutput(
                mode = PotsVoiceMode.Dictation,
                status = HandsFreeStatus.Listening,
                speechOutputEnabled = false,
            ),
            "dictation must not switch the speech setting",
        )
        assertTrue(
            potsVoiceShouldEnableSpeechOutput(
                mode = PotsVoiceMode.HandsFree,
                status = HandsFreeStatus.Listening,
                speechOutputEnabled = false,
            ),
        )
        assertTrue(
            potsVoiceShouldEnableSpeechOutput(
                mode = PotsVoiceMode.Off,
                status = HandsFreeStatus.Listening,
                speechOutputEnabled = false,
            ),
            "a hands-free loop started from the top bar has no chip of its own",
        )
        assertFalse(
            potsVoiceShouldEnableSpeechOutput(
                mode = PotsVoiceMode.HandsFree,
                status = HandsFreeStatus.Idle,
                speechOutputEnabled = false,
            ),
            "an idle loop changes nothing",
        )
        assertFalse(
            potsVoiceShouldEnableSpeechOutput(
                mode = PotsVoiceMode.HandsFree,
                status = HandsFreeStatus.Listening,
                speechOutputEnabled = true,
            ),
        )
    }

    @Test
    fun `note mode is refused while its recorder is not wired and keeps state`() {
        val before = PotsVoiceState(mode = PotsVoiceMode.Off, noteDraft = "draft")
        val refused = potsVoiceSelect(before, PotsVoiceMode.Note, noteAvailable = false)
        assertEquals(before, refused.state)
        assertEquals(listOf(PotsVoiceEffect.UnavailableNoteRecorder), refused.effects)

        val started = potsVoiceSelect(before, PotsVoiceMode.Note, noteAvailable = true)
        assertEquals(PotsVoiceMode.Note, started.state.mode)
        assertTrue(PotsVoiceEffect.OpenMicrophone in started.effects)
    }

    @Test
    fun `failed voice note keeps its draft and reports the error`() {
        var state = potsVoiceSelect(PotsVoiceState(), PotsVoiceMode.Note, noteAvailable = true).state
        state = potsVoiceNoteUpdated(state, "купить хлеб").state
        assertEquals("купить хлеб", state.noteDraft)
        val failed = potsVoiceNoteFailed(state, "нет места")
        assertEquals(PotsVoiceMode.Off, failed.state.mode)
        assertEquals("купить хлеб", failed.state.noteDraft)
        assertEquals("нет места", failed.state.noteError)
        assertTrue(PotsVoiceEffect.CloseMicrophone in failed.effects)
    }

    @Test
    fun `connected note mode shares the microphone like every other mode`() {
        val started = potsVoiceSelect(PotsVoiceState(), PotsVoiceMode.Note, noteAvailable = true)
        assertEquals(PotsVoiceMode.Note, started.state.mode)
        assertEquals(listOf(PotsVoiceEffect.OpenMicrophone), started.effects)

        // Tapping the active note chip closes it without reopening the mic.
        val closed = potsVoiceSelect(started.state, PotsVoiceMode.Note, noteAvailable = true)
        assertEquals(PotsVoiceMode.Off, closed.state.mode)
        assertEquals(listOf(PotsVoiceEffect.CloseMicrophone), closed.effects)

        // Switching note -> dictation closes the note recorder before opening the mic.
        val toDictation = potsVoiceSelect(started.state, PotsVoiceMode.Dictation, noteAvailable = true)
        assertEquals(PotsVoiceMode.Dictation, toDictation.state.mode)
        assertEquals(
            listOf(PotsVoiceEffect.CloseMicrophone, PotsVoiceEffect.OpenMicrophone),
            toDictation.effects,
        )

        // Entering note from another mode follows the same close-then-open order.
        val fromHandsFree = potsVoiceSelect(
            PotsVoiceState(mode = PotsVoiceMode.HandsFree),
            PotsVoiceMode.Note,
            noteAvailable = true,
        )
        assertEquals(PotsVoiceMode.Note, fromHandsFree.state.mode)
        assertEquals(
            listOf(PotsVoiceEffect.CloseMicrophone, PotsVoiceEffect.OpenMicrophone),
            fromHandsFree.effects,
        )
    }

    @Test
    fun `saved voice note turns the mode off and keeps the text without starting a microphone`() {
        var state = potsVoiceSelect(PotsVoiceState(), PotsVoiceMode.Note, noteAvailable = true).state
        state = potsVoiceNoteUpdated(state, "черновик").state
        val saved = potsVoiceNoteSaved(state, "купить хлеб")
        assertEquals(PotsVoiceMode.Off, saved.state.mode)
        assertEquals("купить хлеб", saved.state.noteDraft)
        assertEquals(null, saved.state.noteError)
        assertFalse(PotsVoiceEffect.OpenMicrophone in saved.effects)
    }

    @Test
    fun `note transcript updates are ignored once the mode is no longer note`() {
        val off = PotsVoiceState(mode = PotsVoiceMode.Off, noteDraft = "старое")
        val update = potsVoiceNoteUpdated(off, "новое")
        assertEquals(off, update.state)
        assertTrue(update.effects.isEmpty())
    }

    /**
     * Петля, запущенная в обход площадки (assist-жест/QS-плитка), живёт при
     * `mode == Off`: чип заметки/диктовки обязан сначала закрыть её, иначе
     * откроется второй микрофон на том же распознавателе.
     */
    @Test
    fun `a loop started off the platform is closed before a chip opens another microphone`() {
        for (target in listOf(PotsVoiceMode.Note, PotsVoiceMode.Dictation, PotsVoiceMode.HandsFree)) {
            val transition = potsVoiceSelect(
                PotsVoiceState(mode = PotsVoiceMode.Off),
                target,
                noteAvailable = true,
                loopActive = true,
            )
            assertEquals(target, transition.state.mode, "target $target")
            assertEquals(
                listOf(PotsVoiceEffect.CloseMicrophone, PotsVoiceEffect.OpenMicrophone),
                transition.effects,
                "target $target",
            )
        }

        val idle = potsVoiceSelect(PotsVoiceState(mode = PotsVoiceMode.Off), PotsVoiceMode.Note, noteAvailable = true)
        assertEquals(listOf(PotsVoiceEffect.OpenMicrophone), idle.effects, "no loop — just open the microphone")
    }

    @Test
    fun `the top-bar button switches a live dictation into the loop and leaves a running loop to its toggle`() {
        assertEquals(PotsVoiceTopBarAction.StopNote, potsVoiceTopBarAction(PotsVoiceMode.Note, manualDictation = false))
        // Владелец микрофона — фактический (ручная сессия контроллера), а не «петля активна».
        assertEquals(
            PotsVoiceTopBarAction.SwitchDictationToHandsFree,
            potsVoiceTopBarAction(PotsVoiceMode.Dictation, manualDictation = true),
        )
        // Активную петлю закрывает её toggle: здесь её трогать нельзя.
        assertEquals(PotsVoiceTopBarAction.None, potsVoiceTopBarAction(PotsVoiceMode.HandsFree, manualDictation = false))
        // Диктовка уже отправлена (sendNow): ручной сессии нет, чип ещё горит — кнопка только переключает петлю.
        assertEquals(PotsVoiceTopBarAction.None, potsVoiceTopBarAction(PotsVoiceMode.Dictation, manualDictation = false))
        assertEquals(PotsVoiceTopBarAction.None, potsVoiceTopBarAction(PotsVoiceMode.Off, manualDictation = false))
    }
}
