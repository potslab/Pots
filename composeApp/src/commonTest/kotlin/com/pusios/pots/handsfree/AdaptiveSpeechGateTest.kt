package com.pusios.pots.handsfree

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * The street case the owner reported: wind and traffic on the 0..1 scale sit
 * above the old fixed `0.25` threshold, so every frame counted as speech and the
 * session never ended. These tests pin the gate against that, and against the
 * quiet room it must not break.
 */
class AdaptiveSpeechGateTest {

    private fun calibratedGate(floor: Float): AdaptiveSpeechGate {
        val gate = AdaptiveSpeechGate()
        repeat(AdaptiveSpeechGate.CALIBRATION_FRAMES) { gate.observe(floor) }
        assertFalse(gate.isCalibrating, "the room is measured after the calibration window")
        return gate
    }

    @Test
    fun theQuietRoomStillWorks() {
        val gate = calibratedGate(floor = 0.10f)

        assertFalse(gate.observe(0.12f), "the room is not speech")
        assertTrue(gate.observe(0.70f), "a voice in a quiet room is speech")
    }

    @Test
    fun aNoisyStreetIsBackgroundNotSpeech() {
        // Wind and traffic at 0.45 — far above the old fixed threshold of 0.25.
        val gate = calibratedGate(floor = 0.45f)

        repeat(40) { assertFalse(gate.observe(0.45f), "the street is not speech") }
        assertFalse(gate.observe(0.55f), "a gust just above the street is still not speech")
    }

    @Test
    fun aVoiceOnTheStreetIsSpeech() {
        val gate = calibratedGate(floor = 0.45f)

        assertTrue(gate.observe(0.80f), "a voice well above the street is speech")
    }

    @Test
    fun speechEndsAfterSustainedQuietNotAfterOneQuietFrame() {
        val gate = calibratedGate(floor = 0.10f)
        assertTrue(gate.observe(0.80f), "speech starts")

        // One quiet frame is a gap between syllables, not the end of the phrase.
        assertTrue(gate.observe(0.10f), "a single quiet frame does not end speech")
        repeat(AdaptiveSpeechGate.SILENCE_FRAMES) { gate.observe(0.10f) }
        assertFalse(gate.observe(0.10f), "sustained quiet ends speech")
    }

    @Test
    fun theFloorFollowsTheRoomButNotTheVoice() {
        val gate = calibratedGate(floor = 0.10f)
        val before = gate.noiseFloor

        // The room gets louder while nobody is speaking — below the onset
        // margin, which is what "nobody is speaking" means here.
        repeat(120) { gate.observe(0.22f) }
        assertTrue(gate.noiseFloor > before, "the floor follows a louder room")

        // Then the user talks. The floor must not creep into the voice.
        val floorBeforeSpeech = gate.noiseFloor
        repeat(60) { gate.observe(0.90f) }
        assertTrue(gate.isSpeaking, "the voice is speech")
        assertEquals(floorBeforeSpeech, gate.noiseFloor, "the floor does not follow speech")
    }

    @Test
    fun aFloorCaughtOnTheFirstWordsHealsItself() {
        // Calibration landed on the user's first words instead of the room.
        val gate = calibratedGate(floor = 0.80f)
        assertFalse(gate.observe(0.80f), "the mistaken floor swallows the voice at first")

        // The real background is quiet, and the gate notices within a second.
        repeat(20) { gate.observe(0.10f) }
        assertTrue(gate.noiseFloor < 0.30f, "the floor drops towards the real room")
        assertTrue(gate.observe(0.80f), "and the voice is heard again")
    }

    @Test
    fun calibrationFramesAreNeverCountedAsSpeech() {
        val gate = AdaptiveSpeechGate()
        repeat(AdaptiveSpeechGate.CALIBRATION_FRAMES) {
            assertFalse(gate.observe(0.95f), "the calibration window is not speech")
        }
        assertFalse(gate.isCalibrating)
    }

    @Test
    fun aSteadyDroneDoesNotHoldThePhraseForever() {
        // Wind in the microphone: above the onset and never coming down. The
        // fixed threshold used to hang here; the gate must end the phrase.
        val gate = calibratedGate(floor = 0.10f)
        assertTrue(gate.observe(0.70f), "the drone is above the onset at first")

        var speaking = true
        repeat(AdaptiveSpeechGate.STEADY_FRAMES + 4) {
            speaking = gate.observe(0.70f)
        }
        assertFalse(speaking, "a motionless level is background, not a phrase")
        assertTrue(gate.noiseFloor >= 0.6f, "the drone became the new floor")
    }

    @Test
    fun aModulatedVoiceIsNotMistakenForADrone() {
        val gate = calibratedGate(floor = 0.10f)
        val voice = floatArrayOf(0.80f, 0.55f, 0.85f, 0.60f, 0.75f, 0.50f)

        var speaking = false
        // Ten seconds of speech, swinging the way syllables do.
        repeat(AdaptiveSpeechGate.STEADY_FRAMES + 40) { index ->
            speaking = gate.observe(voice[index % voice.size])
        }
        assertTrue(speaking, "a voice that keeps moving is still speech")
    }

    @Test
    fun theWaveIsRelativeToTheRoom() {
        val gate = calibratedGate(floor = 0.45f)

        assertEquals(0f, gate.displayLevel(0.45f), "the street itself is the bottom of the wave")
        assertTrue(gate.displayLevel(0.80f) > 0.8f, "a voice fills the wave")
    }
}
