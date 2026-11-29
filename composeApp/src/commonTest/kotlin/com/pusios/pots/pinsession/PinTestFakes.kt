// Fakes for the «Пин» tests: a file system and a cipher that live in memory, and
// a recognizer a test drives fragment by fragment.

package com.pusios.pots.pinsession

import com.pusios.pots.handsfree.RecognitionProfile
import com.pusios.pots.handsfree.SpeechToText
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

    private var listener: SpeechToTextListener? = null

    var starts = 0
        private set

    var lastProfile: RecognitionProfile? = null
        private set

    override fun start(listener: SpeechToTextListener, profile: RecognitionProfile) {
        this.listener = listener
        starts++
        lastProfile = profile
    }

    /** The engine finalises asynchronously and then reports the session over. */
    override fun stop() {
        listener?.onResult("")
    }

    override fun cancel() {
        listener = null
    }

    fun say(text: String, startMs: Long, endMs: Long) {
        listener?.onSegment(text, startMs, endMs)
    }
}
