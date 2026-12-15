package com.pusios.pots.voicenotes

import kotlinx.serialization.Serializable

/**
 * Одна диктофонная заметка: Markdown-файл + WAV-аудио с тем же именем.
 *
 * [isDraft] = true, пока заметка только в локальном хранилище приложения;
 * после успешной синхронизации в Obsidian vault становится false, а
 * [vaultPath] указывает на Markdown внутри vault.
 */
@Serializable
data class VoiceNote(
    val id: String,
    val fileName: String,
    val text: String,
    val translatedText: String? = null,
    val audioFileName: String? = null,
    val markdownPath: String,
    val vaultPath: String? = null,
    val isDraft: Boolean = true,
    val createdAtMs: Long,
    val updatedAtMs: Long,
)

/** Что создать: текст обязателен или аудио (пустая заметка не создаётся). */
data class VoiceNoteDraft(
    val text: String = "",
    val audioFileName: String? = null,
)

/**
 * Запрос к модели перевода: системный промпт, текст и выбор
 * провайдера/модели пользователем.
 */
data class VoiceNoteModelRequest(
    val system: String,
    val user: String,
    /** Конкретный инстанс провайдера из настроек; null — выбор чата. */
    val instanceId: String? = null,
    /** Модель внутри инстанса; null — выбранная в настройках. */
    val modelIdOverride: String? = null,
)

/** Что перевод должен сделать: язык — свободная строка пользователя («испанский», «English»…). */
data class VoiceNoteTranslation(
    val language: String,
    val instanceId: String? = null,
    val modelId: String? = null,
)

/**
 * Модель перевода заметки.
 *
 * Реализация по умолчанию в приложении — `DataRepository.askOnce` с
 * передачей [VoiceNoteModelRequest.instanceId]/[VoiceNoteModelRequest.modelIdOverride]:
 * провайдер/модель выбирает пользователь (как в чате, включая локальные),
 * без записи в историю чата. Возвращает null, когда запрос сделать не
 * удалось — вызывающий сохраняет оригинал.
 */
fun interface VoiceNoteModel {
    suspend fun complete(request: VoiceNoteModelRequest): String?
}

/**
 * Хранилище диктофонных заметок: локальный черновик + опциональная
 * синхронизация пары Markdown/WAV в Obsidian vault.
 *
 * ## Создание из Compose
 *
 * ```kotlin
 * // В AppModule (или в фабрике экрана):
 * val store = VoiceNoteStore(
 *     files = createVoiceNoteFiles(),
 *     model = VoiceNoteModel { req ->
 *         dataRepository.askOnce(req.system, req.user, req.instanceId, req.modelIdOverride)
 *     },
 *     vault = createObsidianVoiceNoteSink(context, appSettings), // Android
 *     // vault = createObsidianVoiceNoteSink(appSettings)        // Desktop
 * )
 *
 * // В Compose-экране: записать звук потоково, затем одной строкой сохранить.
 * val session = recorder.begin(voiceNoteBaseName(nowMs, randomSuffix()))
 * recorder.writePcm(session, pcmChunk)          // по мере поступления от микрофона
 * val finished = recorder.finish(session)
 * val note = store.create(
 *     VoiceNoteDraft(text = transcript, audioFileName = finished.fileName)
 * )
 * if (note.isDraft) { /* показать «черновик, синхронизируется позже» */ }
 * val synced = store.syncToVault(note.id)      // no-op без настроенного vault
 * ```
 *
 * Перевод — только по явному действию пользователя и с явным языком:
 * `store.translate(note.id, VoiceNoteTranslation("испанский", instanceId, modelId))`.
 * По умолчанию ничего никуда не отправляется.
 *
 * Ошибки перевода и синхронизации не теряют текст: оригинал всегда
 * остаётся в локальном Markdown, а [translate] при отказе модели
 * возвращает заметку как есть.
 */
class VoiceNoteStore(
    private val files: VoiceNoteFiles,
    private val model: VoiceNoteModel,
    private val clock: () -> Long = { kotlin.time.Clock.System.now().toEpochMilliseconds() },
    private val uuid: () -> String = { kotlin.uuid.Uuid.random().toString() },
    private val vault: VoiceNoteSink? = null,
) {
    private val notes = linkedMapOf<String, VoiceNote>()

    init {
        // Восстанавливаем список из локальных Markdown заметок при старте:
        // индекс на диске — сам Markdown, без отдельной базы.
        for (path in files.list(VOICE_NOTE_DIR)) {
            if (!path.endsWith(".md")) continue
            val raw = files.read(path)?.decodeToString() ?: continue
            val parsed = parseMarkdownSidecar(path, raw) ?: continue
            notes[parsed.id] = parsed
        }
    }

    /** Все заметки, новые первыми. */
    fun list(): List<VoiceNote> = notes.values.sortedByDescending { it.createdAtMs }

    fun get(id: String): VoiceNote? = notes[id]

    /**
     * Создаёт заметку: пишет локальный Markdown-черновик атомарно и,
     * если аудио уже на диске, запоминает пару. Бросает
     * [IllegalArgumentException] на пустой заметке (нет ни текста, ни аудио).
     */
    suspend fun create(draft: VoiceNoteDraft): VoiceNote {
        require(draft.text.isNotBlank() || draft.audioFileName != null) {
            "Заметка пуста: нет ни текста, ни аудио."
        }
        val now = clock()
        val id = uuid()
        val base = voiceNoteBaseName(now, id.take(4))
        val note = VoiceNote(
            id = id,
            fileName = base,
            text = draft.text.trim(),
            audioFileName = draft.audioFileName,
            markdownPath = "$VOICE_NOTE_DIR/$base.md",
            createdAtMs = now,
            updatedAtMs = now,
        )
        files.atomicWrite(note.markdownPath, renderMarkdown(note).encodeToByteArray())
        notes[note.id] = note
        return note
    }

    /** Переписывает текст заметки (редактирование черновика). */
    suspend fun updateText(id: String, text: String): VoiceNote {
        val note = notes[id] ?: throw NoSuchElementException("Заметка не найдена: $id")
        val updated = note.copy(text = text, updatedAtMs = clock())
        files.atomicWrite(updated.markdownPath, renderMarkdown(updated).encodeToByteArray())
        notes[id] = updated
        return updated
    }

    /**
     * Переводит текст на выбранный пользователем язык выбранной
     * моделью/провайдером и дописывает перевод в Markdown. При отказе
     * модели возвращает заметку без изменений — оригинал не теряется.
     * Вызывается только по явному действию.
     */
    suspend fun translate(id: String, translation: VoiceNoteTranslation): VoiceNote {
        val note = notes[id] ?: throw NoSuchElementException("Заметка не найдена: $id")
        if (note.text.isBlank()) return note
        val language = translation.language.trim().ifBlank { return note }
        val request = VoiceNoteModelRequest(
            system = "Переведи текст заметки на язык: $language. Без комментариев " +
                "и пояснений. Верни только перевод.",
            user = note.text,
            instanceId = translation.instanceId,
            modelIdOverride = translation.modelId,
        )
        val translated = model.complete(request)?.trim()?.takeIf { it.isNotEmpty() }
            ?: return note
        val updated = note.copy(translatedText = translated, updatedAtMs = clock())
        files.atomicWrite(updated.markdownPath, renderMarkdown(updated).encodeToByteArray())
        notes[id] = updated
        return updated
    }

    /**
     * Синхронизирует пару Markdown+WAV в настроенный Obsidian vault.
     * Без vault — no-op: заметка остаётся локальным черновиком.
     * При сбое записи черновик на диске не тронут.
     */
    suspend fun syncToVault(id: String): VoiceNote {
        val note = notes[id] ?: throw NoSuchElementException("Заметка не найдена: $id")
        val sink = vault ?: return note
        val vaultMdPath = "$VOICE_NOTE_VAULT_FOLDER/${note.fileName}.md"
        val audioBytes = note.audioFileName?.let { files.read("$VOICE_NOTE_DIR/$it") }
        if (audioBytes != null && note.audioFileName != null) {
            sink.putAudio(note.audioFileName, audioBytes)
        }
        sink.putMarkdown(vaultMdPath, renderMarkdown(note))
        val updated = note.copy(isDraft = false, vaultPath = vaultMdPath, updatedAtMs = clock())
        files.atomicWrite(updated.markdownPath, renderMarkdown(updated).encodeToByteArray())
        notes[id] = updated
        return updated
    }

    /**
     * Безопасное парное удаление: сначала Markdown (точка входа), затем аудио.
     * Если аудио уже удалено кем-то извне, это не ошибка.
     */
    suspend fun delete(id: String): Boolean {
        val note = notes.remove(id) ?: return false
        vault?.delete(note.vaultPath ?: "$VOICE_NOTE_VAULT_FOLDER/${note.fileName}.md")
        note.audioFileName?.let { vault?.delete("$VOICE_NOTE_VAULT_FOLDER/$it") }
        files.delete(note.markdownPath)
        note.audioFileName?.let { files.delete("$VOICE_NOTE_DIR/$it") }
        return true
    }

    /** Байты WAV для воспроизведения или null, когда аудио на диске нет. */
    fun playbackBytes(id: String): ByteArray? {
        val note = notes[id] ?: return null
        val name = note.audioFileName ?: return null
        return files.read("$VOICE_NOTE_DIR/$name")
    }

    private fun renderMarkdown(note: VoiceNote): String {
        val sb = StringBuilder()
        sb.append("---\n")
        sb.append("potsVoiceNote: ${note.id}\n")
        sb.append("created: ${note.createdAtMs}\n")
        note.audioFileName?.let { sb.append("audio: $it\n") }
        note.vaultPath?.let { sb.append("vaultPath: $it\n") }
        sb.append("draft: ${note.isDraft}\n")
        sb.append("---\n\n")
        note.audioFileName?.let { sb.append("![[$it]]\n\n") }
        sb.append(note.text.trim())
        if (!note.translatedText.isNullOrBlank()) {
            sb.append("\n\n---\n\n").append(note.translatedText.trim())
        }
        sb.append('\n')
        return sb.toString()
    }

    private fun parseMarkdownSidecar(path: String, content: String): VoiceNote? {
        var id: String? = null
        var created: Long? = null
        var audio: String? = null
        var vaultPath: String? = null
        var draft = true
        for (line in content.lineSequence()) {
            when {
                line.startsWith("potsVoiceNote:") -> id = line.substringAfter(':').trim()
                line.startsWith("created:") -> created = line.substringAfter(':').trim().toLongOrNull()
                line.startsWith("audio:") -> audio = line.substringAfter(':').trim().takeIf { it.isNotEmpty() }
                line.startsWith("vaultPath:") -> vaultPath = line.substringAfter(':').trim().takeIf { it.isNotEmpty() }
                line.startsWith("draft:") -> draft = line.substringAfter(':').trim() != "false"
            }
        }
        val noteId = id ?: return null
        val fileName = path.substringAfterLast('/').removeSuffix(".md")
        val body = content.substringAfter("---\n\n", content)
        // Тело: embed, оригинал, ---, перевод. Перевод отделяем последним ---.
        val translated = body.substringAfterLast("\n\n---\n\n", "").trim().takeIf { it.isNotEmpty() }
        val original = (if (translated != null) body.substringBeforeLast("\n\n---\n\n") else body)
            .replace(Regex("!\\[\\[[^\\]]+]]"), "")
            .trim()
        return VoiceNote(
            id = noteId,
            fileName = fileName,
            text = original,
            translatedText = translated,
            audioFileName = audio,
            markdownPath = path,
            vaultPath = vaultPath,
            isDraft = draft && vaultPath == null,
            createdAtMs = created ?: 0L,
            updatedAtMs = created ?: 0L,
        )
    }
}
