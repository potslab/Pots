package com.pusios.pots.voicenotes

import android.media.MediaPlayer
import java.io.File
import java.io.FileOutputStream

/** Android-плеер заметок: [MediaPlayer] по временному файлу (байты в память он не ест). */
actual fun createVoiceNotePlayer(): VoiceNotePlayer = AndroidVoiceNotePlayer()

private class AndroidVoiceNotePlayer : VoiceNotePlayer {
    override val isSupported: Boolean = true

    private var player: MediaPlayer? = null
    private var tempFile: File? = null

    override fun load(bytes: ByteArray) {
        release()
        val file = File.createTempFile("pots-voicenote", ".wav")
        FileOutputStream(file).use { it.write(bytes) }
        tempFile = file
        player = MediaPlayer().apply {
            setDataSource(file.absolutePath)
            prepare()
        }
    }

    override fun play() {
        runCatching { player?.start() }
    }

    override fun pause() {
        runCatching { player?.pause() }
    }

    override fun stop() {
        runCatching {
            player?.stop()
            player?.prepare()
        }
    }

    override fun release() {
        runCatching { player?.release() }
        player = null
        tempFile?.delete()
        tempFile = null
    }
}
