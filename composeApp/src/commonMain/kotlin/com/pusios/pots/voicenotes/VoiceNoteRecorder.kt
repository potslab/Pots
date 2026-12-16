package com.pusios.pots.voicenotes

/**
 * Потоковая запись PCM16 mono 16 kHz в WAV на диске.
 *
 * Заголовок пишется сразу (с нулевыми размерами), сэмплы дописываются
 * по мере поступления от микрофона, а после каждого [writePcm] заголовок
 * переписывается фактическими размерами. Поэтому убитый до [finish] процесс
 * оставляет валидный WAV с уже записанными сэмплами (в худшем случае —
 * без последнего недописанного чанка), а не мусор с заголовком-заглушкой.
 * [finish] перечитывает длину файла и закрывает заголовок по факту.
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
        // Держим заголовок согласованным с файлом на каждом шаге: если процесс
        // убьют до finish, запись всё равно откроется как валидный WAV.
        files.writeAt(session.path, 0, wavHeader(dataBytes = state.samples * 2))
    }

    /**
     * Отменяет запись: удаляет недописанный WAV и забывает сессию. Отмена
     * пользователем не должна оставлять осиротевший файл в хранилище.
     */
    fun abort(session: Session) {
        states.remove(session.id)
        files.delete(session.path)
    }

    /**
     * Переписывает 44-байтный заголовок в начале файла фактической длиной
     * данных из файла и возвращает число сэмплов.
     */
    fun finish(session: Session): Finished {
        states.remove(session.id)
        val current = files.read(session.path) ?: ByteArray(0)
        val dataBytes = (current.size - 44).coerceAtLeast(0)
        val sampleCount = dataBytes / 2
        val header = wavHeader(dataBytes = sampleCount * 2)
        val tail = if (current.size >= 44) current.copyOfRange(44, current.size) else ByteArray(0)
        files.atomicWrite(session.path, header + tail)
        return Finished(fileName = "${session.id}.wav", sampleCount = sampleCount)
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
