package com.pusios.pots.companion

import com.pusios.pots.data.SttEngine
import com.pusios.pots.handsfree.SttRuntimeFacts
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * The rules the cube dialogue follows on the phone side (plan D4, review focus
 * 3, 4 and 5): which engine may run, and which utterance is still worth a turn.
 *
 * These are the red/green cases of the D4 test contract, run without a device:
 * the dialog owns threads and BLE, this owns the decisions.
 */
class CopotsTurnTest {

    private val facts = SttRuntimeFacts(neuralModelInstalled = true, availableMemoryMb = 4096)

    // ---- the chosen engine, never another one --------------------------------

    @Test
    fun `vosk chosen is vosk that runs`() {
        val route = copotsSttRoute(SttEngine.Vosk, facts)
        assertEquals(SttEngine.Vosk, assertIs<CopotsSttRoute.Engine>(route).engine)
    }

    @Test
    fun `neural chosen is neural that runs`() {
        val route = copotsSttRoute(SttEngine.Neural, facts)
        assertEquals(SttEngine.Neural, assertIs<CopotsSttRoute.Engine>(route).engine)
    }

    @Test
    fun `the platform recognizer refuses the cube's audio instead of being swapped for vosk`() {
        val route = copotsSttRoute(SttEngine.System, facts)
        val refused = assertIs<CopotsSttRoute.Unsupported>(route)
        assertEquals(SttEngine.System, refused.engine)
        assertTrue(refused.reason.contains("микрофон телефона"), refused.reason)
    }

    @Test
    fun `a neural model that is not installed is refused, not replaced by vosk`() {
        val missing = SttRuntimeFacts(neuralModelInstalled = false, availableMemoryMb = 4096)
        val refused = assertIs<CopotsSttRoute.Unsupported>(copotsSttRoute(SttEngine.Neural, missing))
        assertEquals(SttEngine.Neural, refused.engine)
        assertTrue(refused.reason.contains("не скачана"), refused.reason)
    }

    @Test
    fun `a memory shortfall is refused, not replaced by vosk`() {
        val low = SttRuntimeFacts(neuralModelInstalled = true, availableMemoryMb = 100)
        val refused = assertIs<CopotsSttRoute.Unsupported>(copotsSttRoute(SttEngine.Neural, low))
        assertTrue(refused.reason.contains("Мало памяти"), refused.reason)
    }

    @Test
    fun `vosk needs no facts to run`() {
        // The bundled model is what ships in the APK: no download, no memory gate.
        val route = copotsSttRoute(SttEngine.Vosk, SttRuntimeFacts(neuralModelInstalled = false, availableMemoryMb = null))
        assertIs<CopotsSttRoute.Engine>(route)
    }

    // ---- one utterance, one turn, one chat -----------------------------------

    @Test
    fun `an utterance recorded in the open chat becomes its turn`() {
        val gate = CopotsTurnGate()
        val g = gate.begin("chat-A")
        val turn = assertIs<CopotsTurnOutcome.Turn>(gate.accept(g, "  привет  "))
        assertEquals("привет", turn.text)
        assertEquals("chat-A", turn.chatId)
        assertEquals(g, turn.generation)
    }

    @Test
    fun `empty speech starts no turn`() {
        val gate = CopotsTurnGate()
        val g = gate.begin("chat-A")
        assertEquals(CopotsTurnOutcome.Empty, gate.accept(g, "   "))
        assertEquals(CopotsTurnOutcome.Empty, gate.accept(g, null))
    }

    @Test
    fun `a result that arrives after the link dropped is stale`() {
        val gate = CopotsTurnGate()
        val g = gate.begin("chat-A")
        gate.invalidate()  // the cube went away while the recognizer was running
        assertEquals(CopotsTurnOutcome.Stale, gate.accept(g, "привет"))
    }

    @Test
    fun `a result that arrives after an abort is stale`() {
        val gate = CopotsTurnGate()
        val g = gate.begin("chat-A")
        gate.begin("chat-A")  // a second capture window opened: the first result is late
        assertEquals(CopotsTurnOutcome.Stale, gate.accept(g, "привет"))
    }

    @Test
    fun `the reply is spoken only while the turn's own chat is still open`() {
        val gate = CopotsTurnGate()
        val g = gate.begin("chat-A")
        assertTrue(gate.replyBelongs(g, "chat-A"))
        assertFalse(gate.replyBelongs(g, "chat-B"), "another chat's reply must not be spoken")
        assertFalse(gate.replyBelongs(g, null))
    }

    @Test
    fun `a reply from a dead generation is never spoken`() {
        val gate = CopotsTurnGate()
        val g = gate.begin("chat-A")
        gate.invalidate()
        assertFalse(gate.replyBelongs(g, "chat-A"))
    }

    @Test
    fun `a new chat opens a new generation`() {
        val gate = CopotsTurnGate()
        val first = gate.begin("chat-A")
        val second = gate.begin("chat-B")
        assertTrue(second > first)
        assertEquals(CopotsTurnOutcome.Stale, gate.accept(first, "привет"))
        val turn = assertIs<CopotsTurnOutcome.Turn>(gate.accept(second, "привет"))
        assertEquals("chat-B", turn.chatId)
    }
}
