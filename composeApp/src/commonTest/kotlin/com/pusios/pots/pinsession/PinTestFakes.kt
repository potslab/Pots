// Fakes for the «Пин» tests: a file system and a cipher that live in memory, and
// a recognizer a test drives fragment by fragment.

package com.pusios.pots.pinsession

import com.pusios.pots.handsfree.RecognitionProfile
import com.pusios.pots.handsfree.SpeechToText
import com.pusios.pots.handsfree.SpeechToTextError
import com.pusios.pots.handsfree.SpeechToTextListener

/** The store's files, in memory: a test asserts what was written without a disk. */
class MemoryPinIo : PinFileIo {

    val files = mutableMapOf<String, ByteArray>()

    /** How many writes the store did — the kill-recovery write is one per fragment. */
    var writes = 0
        private set

    override fun write(name: String, bytes: ByteArray): Boolean {
        files[name] = bytes
        writes++
        return true
    }

    override fun read(name: String): ByteArray? = files[name]

    override fun list(): List<String> = files.keys.toList()

    override fun delete(name: String): Boolean = files.remove(name) != null
}

/**
 * A reversible stand-in for AES-GCM.
 *
 * What a unit test can check about the store is its format — that the file on
 * disk is not the transcript, that a load gives the session back, that a killed
 * process leaves one file — not the cipher, which is the vault's and is tested
 * with it.
 */
class ReversingPinSealer : PinSealer {

    override fun seal(plain: ByteArray): ByteArray = ByteArray(plain.size) { (plain[it].toInt() xor KEY).toByte() }

    override fun open(sealed: ByteArray): ByteArray = ByteArray(sealed.size) { (sealed[it].toInt() xor KEY).toByte() }

    private companion object {
        const val KEY = 0x5A
    }
}

/** A recognizer the test drives: it reports exactly the fragments it is given. */
class FakePinSpeechToText : SpeechToText {

    override val isAvailable: Boolean = true

    /**
     * Every listener the recorder has given us, in order. A resume is a new run, so
     * a test can answer the *old* one to prove its finalisation is ignored.
     */
    val listeners = mutableListOf<SpeechToTextListener>()

    /** False when the engine does not answer a stop: a cancelled recognizer says nothing. */
    var answersStop = true

    var starts = 0
        private set

    var lastProfile: RecognitionProfile? = null
        private set

    override fun start(listener: SpeechToTextListener, profile: RecognitionProfile) {
        listeners += listener
        starts++
        lastProfile = profile
    }

    /** The engine finalises asynchronously and then reports the session over. */
    override fun stop() {
        if (answersStop) listeners.lastOrNull()?.onResult("")
    }

    override fun cancel() = Unit

    fun say(text: String, startMs: Long, endMs: Long) {
        listeners.lastOrNull()?.onSegment(text, startMs, endMs)
    }

    /** Answers one run — the last by default — the way a finished engine does. */
    fun emitResult(text: String = "", run: Int = listeners.lastIndex) {
        listeners.getOrNull(run)?.onResult(text)
    }

    fun emitError(error: SpeechToTextError, run: Int = listeners.lastIndex) {
        listeners.getOrNull(run)?.onError(error)
    }
}
