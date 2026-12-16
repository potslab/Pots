package com.pusios.pots.ui.games

/**
 * The four games played with Потсик. The logic lives in pure immutable state
 * machines so that every rule — gravity, collisions, scoring, restart — can be
 * checked in a common test without a canvas or a device.
 */
enum class PotsGameKind {
    Runner,
    Pong,
    Slingshot,
    Platformer,
}

enum class PotsGameStatus {
    Playing,
    Won,
    Lost,
}

/** Logical field every game is played on; the canvas scales it to its own size. */
const val POTS_GAME_WIDTH = 1000f
const val POTS_GAME_HEIGHT = 600f

/** A tiny deterministic RNG so a seeded game replays identically on every target. */
data class PotsGameRng(val state: Long = 0x2545F4914F6CDD1DL) {
    /** Returns a value in [0, 1) and the next state. */
    fun next(): Pair<Float, PotsGameRng> {
        val next = state * 6364136223846793005L + 1442695040888963407L
        val unit = ((next ushr 40) and 0xFFFFFFL).toFloat() / 0x1000000f
        return unit to PotsGameRng(next)
    }
}

/** Clamps a floating value without pulling in an inline-only stdlib helper. */
internal fun Float.coerceTo(min: Float, max: Float): Float = when {
    this < min -> min
    this > max -> max
    else -> this
}
