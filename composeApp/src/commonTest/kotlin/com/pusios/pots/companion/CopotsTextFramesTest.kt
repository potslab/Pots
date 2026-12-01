package com.pusios.pots.companion

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The cube keeps one text frame in a 512-byte buffer and drops an oversized one
 * whole, without an error. Cyrillic is two bytes a letter there, so every list
 * the phone mirrors has to be fitted in bytes before it leaves.
 */
class CopotsTextFramesTest {

    private val cap = CopotsTextFrames.MAX_FRAME_BYTES

    private fun bytes(s: String) = s.encodeToByteArray().size

    private fun json(frame: String): JsonObject = Json.parseToJsonElement(frame).jsonObject

    private fun JsonObject.str(key: String) = this[key]!!.jsonPrimitive.content

    @Test
    fun `a short report is carried whole`() {
        val frame = CopotsTextFrames.notify("2", "Пульс", "Сводка готова, всё спокойно.")
        assertEquals("Сводка готова, всё спокойно.", frame.shown)
        val o = json(frame.frame)
        assertEquals("notify", o.str("type"))
        assertEquals("2", o.str("chat"))
        assertEquals("Пульс", o.str("title"))
        assertEquals("Сводка готова, всё спокойно.", o.str("text"))
    }

    @Test
    fun `a long report is cut to the cube's buffer and keeps its head`() {
        val text = "Проверил почту и календарь, ничего срочного. ".repeat(60)
        val frame = CopotsTextFrames.notify("0", "Пульс", text)
        assertTrue(bytes(frame.frame) <= cap, "frame is ${bytes(frame.frame)} bytes")
        assertTrue(frame.shown.isNotEmpty() && text.startsWith(frame.shown))
        assertTrue(frame.shown.length < text.length)
        assertEquals(frame.shown, json(frame.frame).str("text"))
    }

    @Test
    fun `the cut never splits a character`() {
        val emoji = "\uD83D\uDE00".repeat(300) // one four-byte smiley a letter
        val fitted = textThatFits(200, emoji) { bytes(it) + 20 }
        assertTrue(fitted.isNotEmpty())
        assertTrue(emoji.startsWith(fitted))
        assertTrue(!fitted.last().isHighSurrogate(), "ends in a whole character")
        assertTrue(bytes(fitted) + 20 <= 200)
    }

    @Test
    fun `a text that fits is left alone`() {
        assertEquals("короткий текст", textThatFits(480, "короткий текст") { bytes(it) })
    }

    @Test
    fun `the title is one short line`() {
        val frame = CopotsTextFrames.notify("0", "Очень\nдлинный   заголовок\tсообщения из бэкенда", "текст")
        val title = json(frame.frame).str("title")
        assertTrue(!title.contains('\n') && !title.contains('\t'))
        assertTrue(title.length <= CopotsTextFrames.MAX_TITLE_CHARS)
    }

    private fun row(i: Int, title: String, active: Boolean = false, heartbeat: Boolean = false) =
        CopotsSessionRow(i.toString(), title, messages = i % 3, active = active, heartbeat = heartbeat)

    private fun JsonObject.titles() = this["items"]!!.jsonArray.map { it.jsonObject.str("title") }

    @Test
    fun `the cube keeps eight chats at most, the most recent first`() {
        val (sent, frame) = CopotsListFrames.sessions((0 until 20).map { row(it, "Чат $it") })
        assertEquals((0 until 8).map { "$it" }, sent.map { it.id })
        val o = json(frame)
        assertEquals((0 until 8).map { "Чат $it" }, o.titles())
        assertEquals("", o.str("active"))
        assertTrue(bytes(frame) <= cap)
    }

    @Test
    fun `long Cyrillic titles are dropped from the end until the frame fits`() {
        val rows = (0 until 12).map { row(it, "Очень длинное название разговора номер $it") }
        val (sent, frame) = CopotsListFrames.sessions(rows)
        assertTrue(bytes(frame) <= cap, "frame is ${bytes(frame)} bytes")
        assertTrue(sent.size in 2..8)
        // What is left keeps its order, and the tokens are its own positions.
        assertEquals(sent.map { it.title }, json(frame).titles())
        assertEquals(sent.indices.map { it.toString() }, sent.map { it.id })
    }

    @Test
    fun `the open chat and the Pulse chat never fall off the list`() {
        val rows = (0 until 12).map {
            row(it, "Очень длинное название разговора номер $it", active = it == 11, heartbeat = it == 10)
        }
        val (sent, frame) = CopotsListFrames.sessions(rows)
        val o = json(frame)
        assertTrue(bytes(frame) <= cap)
        // Index order, not keep order: the two that must stay come last, as their
        // numbers say.
        assertEquals("Очень длинное название разговора номер 10", sent[sent.size - 2].title)
        assertEquals("Очень длинное название разговора номер 11", sent.last().title)
        assertEquals((sent.size - 1).toString(), o.str("active"))
    }

    @Test
    fun `a list of eight long chats survives even if the two that must stay are long`() {
        val rows = (0 until 8).map { row(it, "Д".repeat(80), active = it == 7) }
        val (sent, frame) = CopotsListFrames.sessions(rows)
        assertEquals(listOf("0", "7"), sent.map { it.id })
        assertTrue(bytes(frame) <= cap)
    }

    private fun JsonObject.lines() = this["items"]!!.jsonArray

    @Test
    fun `history lines are clipped and the newest are the ones that survive`() {
        val long = "Съешь же ещё этих мягких французских булок, да выпей чаю. ".repeat(4) // 216 letters
        val history = (0 until 12).map { CopotsHistoryLine(user = it % 2 == 0, text = "$it $long") }
        val frame = CopotsListFrames.history(history)
        assertTrue(bytes(frame) <= cap, "frame is ${bytes(frame)} bytes")
        val kept = json(frame).lines()
        assertTrue(kept.size >= 2 && kept.size < 12)
        val last = kept.last().jsonObject
        assertEquals(1, last["r"]!!.jsonPrimitive.int) // the 11th line is the agent's
        assertEquals("11 " + long.take(CopotsListFrames.MAX_LINE_CHARS - 3), last.str("t"))
        assertEquals("history", json(frame).str("type"))
    }

    @Test
    fun `a short history goes whole`() {
        val history = listOf(
            CopotsHistoryLine(user = true, text = "Привет"),
            CopotsHistoryLine(user = false, text = "Привет, я Потсик."),
        )
        val kept = json(CopotsListFrames.history(history)).lines().map {
            CopotsHistoryLine(it.jsonObject["r"]!!.jsonPrimitive.int == 0, it.jsonObject.str("t"))
        }
        assertEquals(history, kept)
    }

    @Test
    fun `a report names its cue, and a report without one is a message`() {
        val task = CopotsTextFrames.notify("3", "Тест сети", "Всё доступно.", CopotsCues.HEADS_UP)
        assertEquals("heads_up", json(task.frame).str("cue"))
        assertEquals("message", json(CopotsTextFrames.notify("3", "Пульс", "Тихо.").frame).str("cue"))
        // The cue is part of the frame, so the text gives way to it, never the buffer.
        val long = CopotsTextFrames.notify("0", "Пульс", "Спокойно. ".repeat(80), CopotsCues.HEADS_UP)
        assertTrue(bytes(long.frame) <= cap, "frame is ${bytes(long.frame)} bytes")
        assertEquals("heads_up", json(long.frame).str("cue"))
    }

    @Test
    fun `speech waits out the cue the cube plays, and longer for the longer one`() {
        // 150 ms for the amplifier, then the cue: message is 856 ms, heads_up 1730.
        assertTrue(CopotsCues.millis(CopotsCues.MESSAGE) >= 150 + 856)
        assertTrue(CopotsCues.millis(CopotsCues.HEADS_UP) >= 150 + 1730)
        assertTrue(CopotsCues.millis(CopotsCues.HEADS_UP) > CopotsCues.millis(CopotsCues.MESSAGE))
        // A name the cube does not know is played as message, so it waits just as long.
        assertEquals(CopotsCues.millis(CopotsCues.MESSAGE), CopotsCues.millis("no_such_cue"))
        assertEquals(CopotsCues.millis(CopotsCues.MESSAGE), CopotsCues.millis(""))
    }
}
