package com.pusios.pots.voicenotes

/**
 * Потоковая запись PCM16 mono 16 kHz в WAV на диске.
 *
 * Заголовок пишется сразу (с нулевыми размерами), сэмплы дописываются
 * по мере поступления от микрофона, а [finish] переписывает заголовок
 * фактическими размерами. Поэтому обрезанная запись (убили процесс)
 * остаётся валидным WAV-ом с тем, что успело записаться, а не мусором
 * с заголовком-заглушкой.
 */
class VoiceNoteRecorder(private val files: VoiceNoteFiles) {

    /** Частота дискретизации записи: 16 кГц моно достаточно для речи. */
    companion object {
        const val SAMPLE_RATE = 16_000
    }

    /** Активная запись; [id] — её базовое имя без расширения. */
    data class Session(val id: String, val path: String)

    /** Итог закрытой записи. */
    data class Finished(val fileName: String, val sampleCount: Int)

    private class State(var samples: Int = 0)

    private val states = mutableMapOf<String, State>()

    /** Открывает запись и пишет 44-байтный заголовок с нулевыми размерами. */
    fun begin(name: String): Session {
        val path = "$VOICE_NOTE_DIR/$name.wav"
        files.atomicWrite(path, wavHeader(dataBytes = 0))
        states[name] = State()
        return Session(id = name, path = path)
    }

    /** Дописывает кусок PCM16 (little-endian) в файл записи. */
    fun writePcm(session: Session, samples: ShortArray) {
        val bytes = ByteArray(samples.size * 2)
        for (i in samples.indices) {
            val v = samples[i].toInt()
            bytes[i * 2] = (v and 0xFF).toByte()
            bytes[i * 2 + 1] = ((v shr 8) and 0xFF).toByte()
        }
        files.append(session.path, bytes)
        val state = states.getOrPut(session.id) { State() }
        state.samples += samples.size
    }

    /** Переписывает заголовок фактическими размерами; заголовок — последние 44 байта начала файла. */
    fun finish(session: Session): Finished {
        val state = states.remove(session.id) ?: State()
        val current = files.read(session.path) ?: ByteArray(0)
        val header = wavHeader(dataBytes = state.samples * 2)
        val fixed = if (current.size >= 44) header + current.copyOfRange(44, current.size) else header
        files.atomicWrite(session.path, fixed)
        return Finished(fileName = "${session.id}.wav", sampleCount = state.samples)
    }

    private fun wavHeader(dataBytes: Int): ByteArray {
        val out = ByteArray(44)
        fun str(off: Int, s: String) {
            for (i in 0 until 4) out[off + i] = s[i].code.toByte()
        }
        fun intLe(off: Int, v: Int) {
            out[off] = (v and 0xFF).toByte()
            out[off + 1] = ((v shr 8) and 0xFF).toByte()
            out[off + 2] = ((v shr 16) and 0xFF).toByte()
            out[off + 3] = ((v shr 24) and 0xFF).toByte()
        }
        fun shortLe(off: Int, v: Int) {
            out[off] = (v and 0xFF).toByte()
            out[off + 1] = ((v shr 8) and 0xFF).toByte()
        }
        str(0, "RIFF")
        intLe(4, 36 + dataBytes)
        str(8, "WAVE")
        str(12, "fmt ")
        intLe(16, 16)
        shortLe(20, 1)
        shortLe(22, 1)
        intLe(24, SAMPLE_RATE)
        intLe(28, SAMPLE_RATE * 2)
        shortLe(32, 2)
        shortLe(34, 16)
        str(36, "data")
        intLe(40, dataBytes)
        return out
    }
}
