package com.pusios.pots.data

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * The companion origin of a reply is part of the conversation, not of one app run:
 * a chat reloaded from storage must still know that the cube spoke the answer, so
 * the phone does not offer to read it again. Old conversations saved before the
 * field existed decode as local replies — the phone keeps reading those.
 */
class CompanionReplyPersistenceTest {

    @Test
    fun `a companion reply keeps its origin through storage`() {
        val message = Conversation.Message(
            id = "m1",
            role = "assistant",
            content = "Ответ",
            spokenOnCompanion = true,
        )

        val decoded = ConversationJson.decodeFromString<Conversation.Message>(
            ConversationJson.encodeToString(message),
        )

        assertTrue(decoded.spokenOnCompanion)
    }

    @Test
    fun `a reply saved before the flag existed loads as a local reply`() {
        val legacy = """{"id":"m1","role":"assistant","content":"Ответ"}"""

        assertFalse(ConversationJson.decodeFromString<Conversation.Message>(legacy).spokenOnCompanion)
    }

    @Test
    fun `the origin survives the row mapping and is not invented for plain rows`() {
        val companion = Conversation.Message(id = "m1", role = "assistant", content = "Ответ", spokenOnCompanion = true)
        val plain = Conversation.Message(id = "m2", role = "assistant", content = "Ответ")

        assertTrue(companion.toHistory().spokenOnCompanion)
        assertFalse(plain.toHistory().spokenOnCompanion)
    }
}
