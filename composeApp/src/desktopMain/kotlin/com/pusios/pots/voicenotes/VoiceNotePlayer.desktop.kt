package com.pusios.pots.voicenotes

import java.io.ByteArrayInputStream
import javax.sound.sampled.AudioFormat
import javax.sound.sampled.AudioSystem
import javax.sound.sampled.Clip

/** Desktop-плеер заметок: WAV через `javax.sound` (`Clip` — байты из памяти). */
actual fun createVoiceNotePlayer(): VoiceNotePlayer = DesktopVoiceNotePlayer()

private class DesktopVoiceNotePlayer : VoiceNotePlayer {
    override val isSupported: Boolean = true

    private var clip: Clip? = null

    override fun load(bytes: ByteArray) {
        release()
        val stream = AudioSystem.getAudioInputStream(ByteArrayInputStream(bytes))
        val format = AudioFormat(
            stream.format.encoding,
            stream.format.sampleRate,
            stream.format.sampleSizeInBits,
            stream.format.channels,
            stream.format.frameSize,
            stream.format.frameRate,
            stream.format.isBigEndian,
        )
        val newClip = AudioSystem.getClip()
        newClip.open(format, bytes, 44, bytes.size - 44)
        clip = newClip
    }

    override fun play() {
        runCatching { clip?.start() }
    }

    override fun pause() {
        runCatching { clip?.stop() }
    }

    override fun stop() {
        runCatching {
            clip?.stop()
            clip?.framePosition = 0
        }
    }

    override fun release() {
        runCatching { clip?.close() }
        clip = null
    }
}
