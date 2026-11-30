package com.pusios.pots.handsfree

import kotlin.math.max
import kotlin.math.min

/**
 * Decides where speech begins, relative to the noise of the place the user is
 * standing in.
 *
 * A fixed threshold cannot do this. `0.25` on the `0..1` scale (see
 * `audioLevelOf`) is quiet-room silence; on a street with wind and traffic the
 * same number is the background itself, so every frame counted as speech: the
 * silence counter never grew, the end-of-speech rule never fired, and the
 * session hung until its cap while the recognizer was fed nothing but noise.
 *
 * So the gate measures the room first — [calibrationFrames] frames, a low
 * percentile of them as the floor — and puts the speech threshold a fixed
 * margin above that floor. Two details matter more than the arithmetic:
 *
 * * **Hysteresis in level and in time.** Speech starts a margin above the
 *   floor and stops closer to it, and only after [SILENCE_FRAMES] quiet frames.
 *   Without that, a gust of wind and the gap between two syllables look the
 *   same, and the wave and the phase flicker.
 * * **The floor keeps following the room.** While nobody is speaking it falls
 *   fast and rises slowly, so a passing bus raises the threshold for a moment
 *   rather than for the rest of the session. It never follows during speech,
 *   or the threshold would creep up into the user's own voice.
 * * **A steady drone is not a phrase.** Wind, a fan, an engine or a badly
 *   gained microphone can sit above the onset and never come down — the same
 *   hang the fixed threshold caused, reached another way. A voice modulates
 *   from frame to frame; a drone does not. A level that barely moves for
 *   [STEADY_FRAMES] is re-learned as background and the phrase ends by itself.
 *
 * A floor set too high is the safe direction (the session ends as «ничего не
 * расслышал» instead of hanging), and it heals by itself: if calibration caught
 * the first words instead of the room, the floor drops towards the real
 * background within a few frames.
 */
internal class AdaptiveSpeechGate(
    private val calibrationFrames: Int = CALIBRATION_FRAMES,
    private val startMargin: Float = START_MARGIN,
    private val stopMargin: Float = STOP_MARGIN,
    private val maxFloor: Float = MAX_FLOOR,
) {
    private val calibration = FloatArray(calibrationFrames)
    private var calibrated = 0
    private var floor = 0f
    private var speaking = false
    private var quietFrames = 0

    /**
     * How long the level has been nearly constant while "speaking".
     *
     * Speech swings by several tenths of the scale within a word; a drone holds
     * its level. That difference is what separates «человек говорит» from «ветер
     * в микрофон» when both are above the floor.
     */
    private var steadyFrames = 0
    private var previousLevel = 0f

    /** True until the room has been measured; the caller should say so on screen. */
    val isCalibrating: Boolean get() = calibrated < calibrationFrames

    /** The measured background, `0..1` on the same scale as the level. */
    val noiseFloor: Float get() = floor

    /** True when the room is loud enough that speech needs the user closer to the mic. */
    val isTooNoisy: Boolean get() = floor >= NOISY_FLOOR

    val isSpeaking: Boolean get() = speaking

    /**
     * Feeds one audio frame and answers whether it is speech.
     *
     * During calibration every frame is background by definition — the user is
     * being told to wait, and counting those frames as silence would spend the
     * initial-silence budget before anyone had a chance to speak.
     */
    fun observe(level: Float): Boolean {
        if (isCalibrating) {
            calibration[calibrated++] = level
            if (!isCalibrating) floor = percentile(calibration, CALIBRATION_PERCENTILE)
            return false
        }
        if (speaking) {
            if (level < floor + stopMargin) {
                quietFrames++
                if (quietFrames >= SILENCE_FRAMES) {
                    speaking = false
                    quietFrames = 0
                }
            } else {
                quietFrames = 0
                trackSteadiness(level)
            }
        } else if (level >= floor + startMargin) {
            speaking = true
            quietFrames = 0
            steadyFrames = 0
        } else {
            follow(level)
        }
        previousLevel = level
        return speaking
    }

    /**
     * How far above the noise floor the frame is, `0..1`, for the wave.
     *
     * Relative, not absolute: on a street the absolute level sits near the top
     * of the scale all the time, and a wave that is always full tells the user
     * nothing. This one is flat while the room is flat and rises with the voice.
     */
    fun displayLevel(level: Float): Float {
        // Nothing to show yet: the first frames are the measurement itself, and
        // drawing them would paint the street as if it were the user's voice.
        if (isCalibrating) return 0f
        return ((level - floor) / WAVE_SPAN).coerceIn(0f, 1f)
    }

    /** Slow-tracks the room while nobody is speaking. Fast down, slow up. */
    private fun follow(level: Float) {
        val rate = if (level < floor) FLOOR_FALL else FLOOR_RISE
        floor = (floor + (level - floor) * rate).coerceIn(0f, maxFloor)
    }

    /**
     * Counts the frames of a "speech" that never moves, and turns a drone back
     * into background once it has held its level long enough.
     *
     * The floor is moved up to the drone's own level, so the very next frame is
     * already below the onset and the phrase ends. A voice is not affected: it
     * swings far more than [STEADY_DELTA] between frames, which resets the count
     * on every syllable.
     */
    private fun trackSteadiness(level: Float) {
        if (level - previousLevel in -STEADY_DELTA..STEADY_DELTA) {
            steadyFrames++
        } else {
            steadyFrames = 0
        }
        if (steadyFrames >= STEADY_FRAMES) {
            floor = level.coerceIn(0f, maxFloor)
            speaking = false
            steadyFrames = 0
            quietFrames = SILENCE_FRAMES
        }
    }

    private fun percentile(values: FloatArray, fraction: Float): Float {
        val sorted = values.sortedArray()
        val index = (sorted.size * fraction).toInt().coerceIn(0, sorted.lastIndex)
        return sorted[index]
    }

    internal companion object {
        /** ≈640 ms of audio at one 64 ms read per frame. */
        const val CALIBRATION_FRAMES = 10

        /**
         * The 40th percentile, not the minimum: a gust of wind is a peak, but a
         * lull is also a peak in the other direction, and a floor set by a lull
         * is the bug this class exists to fix.
         */
        const val CALIBRATION_PERCENTILE = 0.4f

        /** ≈7 dB on the 45 dB scale of `audioLevelOf`. */
        const val START_MARGIN = 0.16f

        /** ≈3 dB: speech has to fall back near the floor before it counts as over. */
        const val STOP_MARGIN = 0.07f

        /** ≈256 ms of quiet before speech is declared over. */
        const val SILENCE_FRAMES = 4

        /**
         * A frame-to-frame change smaller than this is "the level did not move".
         * Speech swings by tenths of the scale between syllables; wind holds.
         */
        const val STEADY_DELTA = 0.02f

        /**
         * ≈10 s of a motionless level: long past any single syllable, short
         * enough that a drone does not hold the microphone for the whole cap.
         */
        const val STEADY_FRAMES = 160

        /** A floor below this is normal; above it the room itself is the problem. */
        const val NOISY_FLOOR = 0.62f

        /** How much above the floor fills the wave, ≈16 dB. */
        const val WAVE_SPAN = 0.35f

        private const val FLOOR_FALL = 0.35f
        private const val FLOOR_RISE = 0.02f

        /** Never learn a floor louder than this: above it nothing can be heard anyway. */
        private const val MAX_FLOOR = 0.85f
    }
}
