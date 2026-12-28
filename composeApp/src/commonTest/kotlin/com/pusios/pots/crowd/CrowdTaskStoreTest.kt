package com.pusios.pots.crowd

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CrowdTaskStoreTest {

    private class FakePersistence(var raw: String? = null) : CrowdTaskPersistence {
        var saves = 0

        override fun loadRaw(): String? = raw

        override fun saveRaw(raw: String) {
            saves++
            this.raw = raw
        }
    }

    private fun task(
        id: String,
        status: CrowdTaskStatus = CrowdTaskStatus.QUEUED,
        createdAt: Long = 0L,
        finishedAt: Long? = null,
        resultFull: String? = null,
        resultSummary: String? = null,
        cancelRequested: Boolean = false,
    ) = CrowdTask(
        id = id,
        title = "Title $id",
        brief = "Brief $id",
        status = status,
        createdAt = createdAt,
        queuedAt = createdAt,
        finishedAt = finishedAt,
        resultFull = resultFull,
        resultSummary = resultSummary,
        cancelRequested = cancelRequested,
    )

    @Test
    fun `round trip keeps every field`() {
        val original = task("a", status = CrowdTaskStatus.COMPLETED, createdAt = 100, finishedAt = 200, resultFull = "full", resultSummary = "sum")
            .copy(priority = CrowdPriority.HIGH, tokensIn = 3, tokensOut = 4, iterations = 2, toolCalls = 1, idempotencyKey = "key")
        val persistence = FakePersistence()
        CrowdTaskStore(persistence, clock = { 300 }).save(listOf(original))

        val loaded = CrowdTaskStore(persistence, clock = { 300 }).load()

        assertEquals(listOf(original), loaded)
        assertTrue(persistence.raw!!.contains("\"version\":1"))
    }

    @Test
    fun `running task becomes interrupted after restart with its partial result`() {
        val persistence = FakePersistence(
            CrowdTaskCodec.encode(listOf(task("r", status = CrowdTaskStatus.RUNNING, createdAt = 100, resultFull = "partial", resultSummary = null))),
        )

        val loaded = CrowdTaskStore(persistence, clock = { 500 }).load()

        val recovered = loaded.single()
        assertEquals(CrowdTaskStatus.INTERRUPTED, recovered.status)
        assertEquals("partial", recovered.resultFull)
        assertEquals("partial", recovered.resultSummary)
        assertEquals(500L, recovered.finishedAt)
        assertNotNull(recovered.error)
    }

    @Test
    fun `running task with cancel requested becomes cancelled after restart`() {
        val persistence = FakePersistence(
            CrowdTaskCodec.encode(listOf(task("r", status = CrowdTaskStatus.RUNNING, createdAt = 100, cancelRequested = true))),
        )

        val recovered = CrowdTaskStore(persistence, clock = { 500 }).load().single()

        assertEquals(CrowdTaskStatus.CANCELLED, recovered.status)
        assertNotNull(recovered.error)
    }

    @Test
    fun `queued task stays queued after restart`() {
        val persistence = FakePersistence(CrowdTaskCodec.encode(listOf(task("q"))))

        val loaded = CrowdTaskStore(persistence, clock = { 500 }).load()

        assertEquals(CrowdTaskStatus.QUEUED, loaded.single().status)
        assertNull(loaded.single().finishedAt)
    }

    @Test
    fun `old finished tasks are pruned and recent ones kept`() {
        val day = 24 * 60 * 60 * 1000L
        val now = 10 * day
        val tasks = listOf(
            task("old", status = CrowdTaskStatus.COMPLETED, createdAt = 1 * day, finishedAt = 1 * day),
            task("recent", status = CrowdTaskStatus.COMPLETED, createdAt = now - day, finishedAt = now - day),
            task("queued-old", status = CrowdTaskStatus.QUEUED, createdAt = 1 * day),
        )
        val persistence = FakePersistence(CrowdTaskCodec.encode(tasks))

        val loaded = CrowdTaskStore(persistence, clock = { now }).load()

        assertEquals(setOf("recent", "queued-old"), loaded.map { it.id }.toSet())
    }

    @Test
    fun `corrupt json yields an empty queue instead of a crash`() {
        val persistence = FakePersistence("{not json at all")

        val loaded = CrowdTaskStore(persistence, clock = { 500 }).load()

        assertTrue(loaded.isEmpty())
        assertTrue(persistence.saves >= 1, "corrupt payload is rewritten")
    }

    @Test
    fun `legacy bare array is migrated to the versioned envelope`() {
        val raw = """[{"id":"legacy","title":"T","brief":"B","status":"completed","createdAt":10,"queuedAt":10,"finishedAt":20}]"""
        val persistence = FakePersistence(raw)

        val loaded = CrowdTaskStore(persistence, clock = { 100 }).load()

        assertEquals("legacy", loaded.single().id)
        assertEquals(CrowdTaskStatus.COMPLETED, loaded.single().status)
        assertTrue(persistence.raw!!.startsWith("{"), "rewritten into envelope: ${persistence.raw}")
    }

    @Test
    fun `one malformed task is dropped without losing the rest`() {
        val good = task("good")
        val raw = """{"version":1,"tasks":[{"id":"good","title":"Title good","brief":"Brief good","status":"queued","createdAt":0,"queuedAt":0},{"id":"broken"}]}"""
        val persistence = FakePersistence(raw)

        val loaded = CrowdTaskStore(persistence, clock = { 100 }).load()

        assertEquals(listOf(good.id), loaded.map { it.id })
        assertTrue(persistence.saves >= 1, "dropped entry triggers a rewrite")
    }
}
