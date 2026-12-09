package com.pusios.pots.companion

import com.pusios.pots.ui.potsik.PotsikLook
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlin.random.Random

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

/**
 * The id every voice message carries: which turn it speaks for
 * (`utterance`, a uuid minted per turn) and where it sits in that turn
 * (`seq`, 1-based).
 *
 * The cube speaks a turn as a stream of `tts` frames — start, then one
 * `sentence_start` per bubble, then stop. A turn rewritten mid-stream (or a
 * stale thread from a cut voice) resends frames the cube already played: a
 * repeat with a seen id would speak the sentence twice, and a stop of a
 * foreign generation would close the stream the current turn is still
 * filling. Pure on purpose — the dialog owns BLE/threads, this owns the
 * rules, so the cases run in commonTest without a device.
 */
internal object CopotsTtsId {

    /** One fresh id per turn; randomness, not a counter, so a stale thread never replays it. */
    fun newUtterance(): String {
        val bytes = Random.nextBytes(16)
        // UUID v4 shape: the cube only compares strings, but a real uuid
        // reads sanely in logs on both ends.
        bytes[6] = (bytes[6].toInt() and 0x0F or 0x40).toByte()
        bytes[8] = (bytes[8].toInt() and 0x3F or 0x80).toByte()
        val h = bytes.joinToString("") { (it.toInt() and 0xFF).toString(16).padStart(2, '0') }
        return "${h.substring(0, 8)}-${h.substring(8, 12)}-${h.substring(12, 16)}-" +
            "${h.substring(16, 20)}-${h.substring(20, 32)}"
    }

    fun startFrame(utterance: String, seq: Int): String = buildJsonObject {
        put("type", "tts")
        put("state", "start")
        put("utterance", utterance)
        put("seq", seq)
    }.toString()

    fun sentenceFrame(utterance: String, seq: Int, text: String): String = buildJsonObject {
        put("type", "tts")
        put("state", "sentence_start")
        put("utterance", utterance)
        put("seq", seq)
        put("text", text)
    }.toString()

    fun stopFrame(utterance: String, seq: Int): String = buildJsonObject {
        put("type", "tts")
        put("state", "stop")
        put("utterance", utterance)
        put("seq", seq)
    }.toString()

    fun utteranceOf(frame: String): String? = try {
        (kotlinx.serialization.json.Json.parseToJsonElement(frame) as? JsonObject)
            ?.get("utterance")?.jsonPrimitive?.contentOrNull
    } catch (_: Exception) {
        null
    }

    fun seqOf(frame: String): Int? = try {
        (kotlinx.serialization.json.Json.parseToJsonElement(frame) as? JsonObject)
            ?.get("seq")?.jsonPrimitive?.intOrNull
    } catch (_: Exception) {
        null
    }

    /**
     * Drops a repeated frame id; a `turn.start` opens a new generation and
     * an old utterance goes foreign. The dialog calls [turnStart] where the
     * cube starts listening again (the voice turn's own start), so a replay
     * after that is a deliberate resend, not a dup.
     */
    internal class TurnGate {
        private var generation = 0
        private val seen = HashSet<Triple<Int, String, Int>>()

        fun turnStart() {
            generation += 1
            seen.clear()
        }

        /** True when the (utterance, seq) frame may go out; false when it is a repeat. */
        fun accept(utterance: String, seq: Int): Boolean = seen.add(Triple(generation, utterance, seq))
    }

    /**
     * Whether the cube's stream is open for [utterance]: a stop of any other
     * utterance is ignored and never closes it.
     */
    internal class StreamState {
        private var current: String? = null

        val open: Boolean get() = current != null

        fun onStart(utterance: String) {
            current = utterance
        }

        fun onStop(utterance: String) {
            if (utterance == current) current = null
        }
    }

    /**
     * The feeder latch: the id of the first new ASSISTANT row seen after the
     * turn began. Rows with any other id are foreign (a rewrite from another
     * turn, a heartbeat landing mid-answer) and are ignored.
     *
     * [known] is every assistant row that existed when the turn began. Without
     * it the latch took the newest row that was not the single "before" id —
     * and the first emission of a turn carries only the new USER row, so that
     * "newest other row" was the answer of the turn before the previous one:
     * the third request read the first answer.
     */
    internal class FeedLatch(private val known: Set<String> = emptySet()) {
        var latched: String? = null
            private set

        /** True when [id] is the latched row (latching it first if still empty). */
        fun keep(id: String): Boolean {
            if (id in known) return false
            val own = latched ?: id.also { latched = it }
            return own == id
        }
    }
}
