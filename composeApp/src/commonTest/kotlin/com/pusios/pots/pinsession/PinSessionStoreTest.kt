// The store's promises: the transcript is not on disk in the clear, a kill costs
// one fragment and not the session, an old transcript is deleted without being
// asked about, and a session whose analysis never finished is found again.

package com.pusios.pots.pinsession

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PinSessionStoreTest {

    private val now = 1_760_000_000_000L

    private fun store(io: MemoryPinIo = MemoryPinIo(), sealer: PinSealer? = ReversingPinSealer()) =
        PinSessionStore(io, sealer, { now })

    private fun session(id: String, startedAtMs: Long = now, state: PinSessionState = PinSessionState.Recording) =
        PinSession(
            id = id,
            startedAtMs = startedAtMs,
            state = state,
            segments = listOf(PinSegment(0, 0, 10_000, "позвони маме завтра утром")),
        )

    @Test
    fun `a session comes back the way it went in`() {
        val store = store()
        val session = session("pin-1")

        assertTrue(store.save(session))

        assertEquals(session, store.load("pin-1"))
    }

    @Test
    fun `the file on disk is not the transcript`() {
        val io = MemoryPinIo()
        store(io).save(session("pin-1"))

        val bytes = io.files.getValue("pin/pin-1.pin").decodeToString()
        assertFalse(bytes.contains("позвони"), "the transcript must not be readable in the file")
    }

    @Test
    fun `without a cipher nothing is written at all`() {
        val io = MemoryPinIo()
        val store = store(io, sealer = null)

        assertFalse(store.isPersistent)
        assertFalse(store.save(session("pin-1")))
        assertTrue(io.files.isEmpty())
    }

    @Test
    fun `every kept fragment is written at once, so a kill costs one fragment`() {
        val io = MemoryPinIo()
        val store = store(io)
        var current = session("pin-1")
        store.save(current)

        current = current.copy(segments = current.segments + PinSegment(1, 10_000, 20_000, "и купи хлеба"))
        store.save(current)

        assertEquals(2, io.writes)
        assertEquals(2, store.load("pin-1")!!.segments.size)
    }

    @Test
    fun `the newest unfinished session is the one a kill left behind`() {
        val store = store()
        store.save(session("pin-old", startedAtMs = now - 60_000))
        store.save(session("pin-new", startedAtMs = now - 1_000))
        store.save(session("pin-ready", startedAtMs = now - 500, state = PinSessionState.Ready))

        assertEquals("pin-new", store.unfinished()!!.id)
    }

    @Test
    fun `a session caught in the analysis is found again`() {
        val store = store()
        store.save(session("pin-analysing", startedAtMs = now - 1_000, state = PinSessionState.Analysing))
        store.save(session("pin-ready", startedAtMs = now - 500, state = PinSessionState.Ready))

        assertEquals("pin-analysing", store.interruptedAnalysis()!!.id)
        assertNull(store.unfinished(), "an analysing session is not one to resume recording")
    }

    @Test
    fun `a transcript older than the retention is deleted without being asked about`() {
        val store = store()
        val day = 24L * 60 * 60 * 1000
        store.save(session("pin-old", startedAtMs = now - 31 * day))
        store.save(session("pin-fresh", startedAtMs = now - day))

        assertEquals(1, store.purgeExpired())

        assertNull(store.load("pin-old"))
        assertNotNull(store.load("pin-fresh"))
    }

    @Test
    fun `a decision is stored with the session, so the card survives a restart`() {
        val store = store()
        store.save(session("pin-1"))

        store.decide("pin-1", "event:0", PinItemDecision.Added)

        assertEquals(PinItemDecision.Added, store.load("pin-1")!!.decision("event:0"))
    }

    @Test
    fun `deleting a session deletes its transcript and its decisions`() {
        val store = store()
        store.save(session("pin-1"))
        store.decide("pin-1", "event:0", PinItemDecision.Added)

        assertTrue(store.delete("pin-1"))

        assertNull(store.load("pin-1"))
        assertTrue(store.list().isEmpty())
    }
}
