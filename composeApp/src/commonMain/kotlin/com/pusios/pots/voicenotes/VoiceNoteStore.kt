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
    /** Конкретный инстанс провайдера из настроек; null — выбор чата. */
    val instanceId: String? = null,
    /**
     * Модель внутри удалённого инстанса; null — выбранная в настройках.
     * Для локального on-device инстанса, как и в чате, модель берётся из
     * настроек инстанса и этот override не применяется.
     */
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
 * Если vault передан, [create] сразу автоматически пишет пару в vault, а
 * правка ([updateText]) и перевод ([translate]) уже синхронизированной
 * заметки обновляют копию в vault. При сбое vault локальный текст/черновик
 * остаётся на диске (`isDraft = true`), ошибка доходит до вызывающего, а
 * [syncToVault] повторяет синхронизацию вручную. Без vault заметка живёт
 * локальным черновиком до ручного [syncToVault].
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
 * val synced = store.syncToVault(note.id)      // ручной повтор; no-op без vault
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
     * Создаёт заметку: пишет локальный Markdown-черновик атомарно и, если
     * аудио уже на диске, запоминает пару. При настроенном vault сразу
     * пытается положить пару в vault; сбой sink пробрасывается, но
     * локальный черновик остаётся целым (`isDraft = true`). Бросает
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
        if (vault == null) return note
        return pushToVault(note, includeAudio = true)
    }

    /**
     * Переписывает текст заметки (редактирование черновика). Если заметка
     * уже синхронизирована с vault, обновляет и копию в vault; при сбое
     * локальный текст сохранён, заметка помечается черновиком, ошибка
     * доходит до вызывающего.
     */
    suspend fun updateText(id: String, text: String): VoiceNote {
        val note = notes[id] ?: throw NoSuchElementException("Заметка не найдена: $id")
        val updated = note.copy(text = text, updatedAtMs = clock())
        return saveWithOptionalVault(updated, note)
    }

    /**
     * Переводит текст на выбранный пользователем язык выбранной
     * моделью/провайдером и дописывает перевод в Markdown. При отказе
     * модели возвращает заметку без изменений — оригинал не теряется.
     * Уже синхронизированная заметка обновляется и в vault. Вызывается
     * только по явному действию.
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
        return saveWithOptionalVault(updated, note)
    }

    /**
     * Синхронизирует пару Markdown+WAV в настроенный Obsidian vault.
     * Без vault — no-op: заметка остаётся локальным черновиком.
     * При сбое записи черновик на диске не тронут.
     */
    suspend fun syncToVault(id: String): VoiceNote {
        val note = notes[id] ?: throw NoSuchElementException("Заметка не найдена: $id")
        if (vault == null) return note
        return pushToVault(note, includeAudio = true)
    }

    /**
     * Локальная запись изменённой заметки + автообновление vault, если
     * заметка уже была туда синхронизирована ([VoiceNote.vaultPath] не null).
     * Ошибка vault не откатывает локальный текст: он записывается как
     * черновик до попытки синка и остаётся в [isDraft] = true.
     */
    private suspend fun saveWithOptionalVault(updated: VoiceNote, previous: VoiceNote): VoiceNote {
        if (vault != null && previous.vaultPath != null) {
            val pending = updated.copy(isDraft = true)
            files.atomicWrite(pending.markdownPath, renderMarkdown(pending).encodeToByteArray())
            notes[pending.id] = pending
            return pushToVault(pending, includeAudio = false)
        }
        files.atomicWrite(updated.markdownPath, renderMarkdown(updated).encodeToByteArray())
        notes[updated.id] = updated
        return updated
    }

    /**
     * Пишет пару в vault и только после успеха отмечает заметку
     * синхронизированной локально. При исключении sink локальный Markdown
     * остаётся черновиком, а исключение уходит вызывающему.
     */
    private suspend fun pushToVault(note: VoiceNote, includeAudio: Boolean): VoiceNote {
        val sink = vault ?: return note
        val vaultMdPath = "$VOICE_NOTE_VAULT_FOLDER/${note.fileName}.md"
        val audioFileName = note.audioFileName
        if (includeAudio && audioFileName != null) {
            val audioPath = "$VOICE_NOTE_DIR/$audioFileName"
            val audioBytes = files.read(audioPath)
                ?: throw IllegalStateException("Аудио заметки не найдено: $audioFileName")
            sink.putAudio(audioFileName, audioBytes)
        }
        val synced = note.copy(isDraft = false, vaultPath = vaultMdPath, updatedAtMs = clock())
        sink.putMarkdown(vaultMdPath, renderMarkdown(synced))
        files.atomicWrite(synced.markdownPath, renderMarkdown(synced).encodeToByteArray())
        notes[synced.id] = synced
        return synced
    }

    /**
     * Безопасное парное удаление: сначала копии в vault (если заметка была
     * синхронизирована), затем локальные Markdown и аудио. Если удаление в
     * vault сорвалось, локальная пара и запись в индексе сохраняются.
     * Отсутствие файла у sink или на диске ошибкой не считается; если файл
     * существует, но файловый слой его не удалил — исключение, запись в
     * индексе остаётся для повтора.
     */
    suspend fun delete(id: String): Boolean {
        val note = notes[id] ?: return false
        val sink = vault
        if (sink != null && note.vaultPath != null) {
            sink.delete(note.vaultPath)
            note.audioFileName?.let { sink.delete("$VOICE_NOTE_VAULT_FOLDER/$it") }
        }
        files.delete(note.markdownPath)
        check(!files.exists(note.markdownPath)) { "Не удалось удалить ${note.markdownPath}" }
        note.audioFileName?.let { name ->
            val audioPath = "$VOICE_NOTE_DIR/$name"
            files.delete(audioPath)
            check(!files.exists(audioPath)) { "Не удалось удалить $audioPath" }
        }
        notes.remove(id)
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

    /** Убирает только embed своего аудио в начале тела (renderMarkdown ставит его первым). */
    private fun stripLeadingAudioEmbed(body: String, audioFileName: String?): String {
        if (audioFileName == null) return body
        val embedLine = "![[$audioFileName]]"
        val trimmed = body.removePrefix("\n")
        if (!trimmed.startsWith(embedLine)) return body
        var rest = trimmed.substring(embedLine.length)
        if (rest.isNotEmpty() && rest[0] != '\n' && rest[0] != '\r') return body
        repeat(2) {
            if (rest.startsWith("\r\n")) {
                rest = rest.substring(2)
            } else if (rest.startsWith("\n")) {
                rest = rest.substring(1)
            }
        }
        return rest
    }

    private fun parseMarkdownSidecar(path: String, content: String): VoiceNote? {
        // Frontmatter — только блок между первой парой `---` в начале файла;
        // тело заметки может само содержать строки вида `audio:`/`created:`,
        // и они не должны перекрывать метаданные.
        if (!content.startsWith("---\n")) return null
        val close = content.indexOf("\n---", startIndex = 4)
        if (close < 0) return null
        val frontmatter = content.substring(4, close).lineSequence()
        var id: String? = null
        var created: Long? = null
        var audio: String? = null
        var vaultPath: String? = null
        var draft: Boolean? = null
        for (line in frontmatter) {
            when {
                line.startsWith("potsVoiceNote:") -> id = line.substringAfter(':').trim()
                line.startsWith("created:") -> created = line.substringAfter(':').trim().toLongOrNull()
                line.startsWith("audio:") -> audio = line.substringAfter(':').trim().takeIf { it.isNotEmpty() }
                line.startsWith("vaultPath:") -> vaultPath = line.substringAfter(':').trim().takeIf { it.isNotEmpty() }
                line.startsWith("draft:") -> draft = line.substringAfter(':').trim() != "false"
            }
        }
        val noteId = id?.takeIf { it.isNotEmpty() } ?: return null
        val fileName = path.substringAfterLast('/').removeSuffix(".md")
        var bodyStart = close + 4 // после строки-закрывающего `---`
        if (bodyStart < content.length && content[bodyStart] == '\r') bodyStart++
        if (bodyStart < content.length && content[bodyStart] == '\n') bodyStart++
        val body = content.substring(bodyStart.coerceAtMost(content.length))
        // Тело: [embed аудио], оригинал, [---, перевод]. Разделитель перевода —
        // последний `\n\n---\n\n`, который дописал renderMarkdown. Убираем
        // только embed своего аудио в начале: embeds внутри текста пользователя
        // (например `![[картинка.png]]`) — часть заметки.
        val separator = "\n\n---\n\n"
        val separatorIndex = body.lastIndexOf(separator)
        val candidateTranslation = if (separatorIndex >= 0) {
            body.substring(separatorIndex + separator.length).trim()
        } else {
            ""
        }
        val translated = candidateTranslation.takeIf { it.isNotEmpty() }
        val originalBody = if (translated != null) body.substring(0, separatorIndex) else body
        val original = stripLeadingAudioEmbed(originalBody, audio).trim()
        return VoiceNote(
            id = noteId,
            fileName = fileName,
            text = original,
            translatedText = translated,
            audioFileName = audio,
            markdownPath = path,
            vaultPath = vaultPath,
            isDraft = draft ?: (vaultPath == null),
            createdAtMs = created ?: 0L,
            updatedAtMs = created ?: 0L,
        )
    }
}
