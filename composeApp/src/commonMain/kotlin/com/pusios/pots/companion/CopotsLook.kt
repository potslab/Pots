package com.pusios.pots.companion

import com.pusios.pots.ui.potsik.PotsikLook
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * The agent's look, as the cube can draw it.
 *
 * Every agent profile in the app carries its own [PotsikLook], so the character
 * on the cube has to change with the agent that answers. The cube's costume is
 * picked by index on its own `persona` message (`App::h_persona` →
 * `potsy_glue::select_outfit`), and its table is the firmware's, not the app's:
 * the app kept costumes the firmware no longer draws and dropped ones it gained,
 * so sending the app's ordinal put the wrong costume on the device — or, worse,
 * one agent's costume on another agent.
 *
 * Hence the explicit table below, keyed by the app's own enum names. A costume
 * the firmware does not have falls back to the bare look **and** says so on the
 * cube: showing a different agent's costume would be a lie about which agent is
 * answering, while a bare look with a line of explanation is honest.
 *
 * Colours, the shade tint, the lashes and the size are app-only knobs: the
 * firmware's Potsy has a fixed palette and no per-agent tint, so they are not
 * sent. They are listed here so nobody assumes the cube mirrors them.
 */
internal object CopotsLook {

    /**
     * The costumes this firmware draws, in its own index order
     * (`OutfitId` in `core/src/potsy/potsy.cpp`). Index 0 is the bare look.
     */
    private val CUBE_OUTFITS = listOf(
        "NONE", // 0  bare: the tee, the shorts, the sneakers
        "TANOOKI", // 1
        "UNICORN", // 2
        "TINFOIL", // 3
        "SHADOW", // 4
        "PLUMBER", // 5
        "TALLBRO", // 6
        "BLUEBLUR", // 7
        "CAPTAIN", // 8
        "CHROMEWING", // 9
        "VOIDEYE", // 10
        "PARKA", // 11
        "TH3_0N3", // 12
        "SPACE", // 13
        "YZZERD", // 14
        "OVER9000", // 15
        "SHAMBLER", // 16
    )

    /** Index of the bare look on the cube. */
    const val BARE = 0

    /** The cube's index for one of the app's costumes, or null when it has no such costume. */
    fun indexOf(appOutfit: String): Int? = CUBE_OUTFITS.indexOf(appOutfit).takeIf { it >= 0 }

    /** `{"type":"persona","outfit":N}` — the cube puts that costume on at once and keeps it. */
    fun personaFrame(outfit: Int): String = buildJsonObject {
        put("type", "persona")
        put("outfit", outfit.coerceIn(0, CUBE_OUTFITS.size - 1))
    }.toString()

    /** `{"type":"notice",…}` — the status line: why the cube is not wearing the app's costume. */
    fun onlyInPotsFrame(displayName: String): String = buildJsonObject {
        put("type", "notice")
        put("text", "Костюм «" + displayName.trim().take(24) + "» есть только в Pots")
        put("ttl_s", 8)
    }.toString()

    /**
     * Everything the cube needs to show this agent's character: always the
     * costume, plus the explanation when the app's costume has no counterpart.
     */
    fun frames(look: PotsikLook): List<String> {
        val index = indexOf(look.outfit.name)
        return if (index != null) {
            listOf(personaFrame(index))
        } else {
            listOf(personaFrame(BARE), onlyInPotsFrame(look.outfit.nameRu))
        }
    }
}
