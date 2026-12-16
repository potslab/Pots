package com.pusios.pots.ui.chat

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
            listOf(
                PotsVoiceEffect.CloseMicrophone,
                PotsVoiceEffect.KeepDictationDraft,
                PotsVoiceEffect.OpenMicrophone,
            ),
            handsFree.effects,
        )
        assertTrue(handsFree.effects.indexOf(PotsVoiceEffect.CloseMicrophone) < handsFree.effects.indexOf(PotsVoiceEffect.OpenMicrophone))
    }

    @Test
    fun `tapping the active mode switches it off and keeps dictation text`() {
        val held = potsVoiceDictationTranscript(PotsVoiceState(mode = PotsVoiceMode.Dictation), "привет").state
        val off = potsVoiceSelect(held, PotsVoiceMode.Dictation, noteAvailable = false)
        assertEquals(PotsVoiceMode.Off, off.state.mode)
        assertTrue(PotsVoiceEffect.CloseMicrophone in off.effects)
        assertTrue(PotsVoiceEffect.KeepDictationDraft in off.effects)
        assertEquals("привет", off.state.dictationDraft)
        assertFalse(PotsVoiceEffect.OpenMicrophone in off.effects)
    }

    @Test
    fun `dictation appends speech to an editable draft and never sends`() {
        var state = PotsVoiceState(mode = PotsVoiceMode.Dictation, dictationDraft = "черновик")
        state = potsVoiceDictationTranscript(state, "первое").state
        state = potsVoiceDictationTranscript(state, "второе").state
        assertEquals("черновик первое второе", state.dictationDraft)

        val held = potsVoiceDictationHeld(state, "черновик первое второе")
        assertEquals(PotsVoiceMode.Off, held.state.mode)
        assertEquals("черновик первое второе", held.state.dictationDraft)
        assertTrue(PotsVoiceEffect.KeepDictationDraft in held.effects)
    }

    @Test
    fun `handsfree waits three seconds of silence before one request`() {
        assertEquals(3_000L, POTS_HANDSFREE_SILENCE_MS)
    }

    @Test
    fun `note mode is refused while its recorder is not wired and keeps state`() {
        val before = PotsVoiceState(mode = PotsVoiceMode.Off, dictationDraft = "draft")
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
}
