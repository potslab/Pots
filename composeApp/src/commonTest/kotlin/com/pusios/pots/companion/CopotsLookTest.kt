package com.pusios.pots.companion

import com.pusios.pots.ui.potsik.PotsikLook
import com.pusios.pots.ui.potsik.PotsikOutfit
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The character on the cube has to be the character of the agent that answers.
 * The cube picks its costume by index on its own table, so the mapping is the
 * contract: a shifted index puts another agent's costume on the device.
 */
class CopotsLookTest {

    /** The firmware's own order (`OutfitId` in potsy.cpp) — index is the value on the wire. */
    private val firmwareOrder = listOf(
        "NONE", "TANOOKI", "UNICORN", "TINFOIL", "SHADOW", "PLUMBER", "TALLBRO",
        "BLUEBLUR", "CAPTAIN", "CHROMEWING", "VOIDEYE", "PARKA", "TH3_0N3",
        "SPACE", "YZZERD", "OVER9000", "SHAMBLER",
    )

    @Test
    fun `every costume the firmware draws maps to its own index`() {
        firmwareOrder.forEachIndexed { index, name ->
            assertEquals(index, CopotsLook.indexOf(name), "$name must be $index on the cube")
        }
    }

    @Test
    fun `the bare look is index zero`() {
        assertEquals(0, CopotsLook.indexOf("NONE"))
        assertEquals(0, CopotsLook.BARE)
    }

    @Test
    fun `a costume the firmware has not got yet is not given a neighbour's index`() {
        // WOLFPELT/SHARK/STRIPES are not in this firmware build: they must not
        // silently become another costume by ordinal.
        for (gone in listOf("WOLFPELT", "SHARK", "STRIPES")) {
            assertNull(CopotsLook.indexOf(gone), "$gone is not on the cube")
        }
    }

    @Test
    fun `a supported costume is one persona frame and nothing else`() {
        val frames = CopotsLook.frames(PotsikLook(outfit = PotsikOutfit.SHADOW))
        assertEquals(1, frames.size)
        val obj = Json.parseToJsonElement(frames.single()) as JsonObject
        assertEquals("persona", obj["type"]?.jsonPrimitive?.content)
        assertEquals(4, obj["outfit"]?.jsonPrimitive?.int)
    }

    @Test
    fun `the newly added costumes ride their own firmware indices`() {
        assertEquals(13, CopotsLook.indexOf("SPACE"))
        assertEquals(14, CopotsLook.indexOf("YZZERD"))
        assertEquals(15, CopotsLook.indexOf("OVER9000"))
        assertEquals(16, CopotsLook.indexOf("SHAMBLER"))
        val frames = CopotsLook.frames(PotsikLook(outfit = PotsikOutfit.SHAMBLER))
        assertEquals(1, frames.size)
        val obj = Json.parseToJsonElement(frames.single()) as JsonObject
        assertEquals(16, obj["outfit"]?.jsonPrimitive?.int)
    }

    @Test
    fun `an unknown costume name falls back to the bare look and says why`() {
        assertNull(CopotsLook.indexOf("WOLFPELT"))
        val notice = Json.parseToJsonElement(CopotsLook.onlyInPotsFrame("Волколак")) as JsonObject
        assertEquals("notice", notice["type"]?.jsonPrimitive?.content)
        assertTrue(notice["text"]!!.jsonPrimitive.content.contains("Волколак"))
    }

    @Test
    fun `the persona frame is small enough for the cube's text buffer`() {
        for (index in 0 until firmwareOrder.size) {
            assertTrue(CopotsLook.personaFrame(index).encodeToByteArray().size <= 64)
        }
    }

    @Test
    fun `an out-of-range index is clamped instead of sent as is`() {
        val obj = Json.parseToJsonElement(CopotsLook.personaFrame(999)) as JsonObject
        assertEquals(firmwareOrder.size - 1, obj["outfit"]?.jsonPrimitive?.int)
        val low = Json.parseToJsonElement(CopotsLook.personaFrame(-3)) as JsonObject
        assertEquals(0, low["outfit"]?.jsonPrimitive?.int)
    }

    @Test
    fun `the default look of a fresh profile is the bare costume`() {
        val frames = CopotsLook.frames(PotsikLook.Default)
        assertEquals(1, frames.size)
        assertNotNull(Json.parseToJsonElement(frames.single()) as JsonObject)
    }
}
