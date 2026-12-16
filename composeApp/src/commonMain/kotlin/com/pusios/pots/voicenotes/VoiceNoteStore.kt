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
    /**
     * Настроен ли сейчас vault. Sink создаётся платформой один раз, а
     * пользователь может указать или очистить путь в настройках по ходу
     * сессии; без настроенного vault заметка молча остаётся черновиком,
     * а не падает на записи в vault.
     */
    private val vaultConfigured: () -> Boolean = { true },
) {
    private val notes = linkedMapOf<String, VoiceNote>()

    /** Vault, если он и настроен, и передан; иначе null — локальный черновик. */
    private fun activeVault(): VoiceNoteSink? = vault?.takeIf { vaultConfigured() }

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
        if (activeVault() == null) return note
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
        if (activeVault() == null) return note
        return pushToVault(note, includeAudio = true)
    }

    /**
     * Локальная запись изменённой заметки + автообновление vault, если
     * заметка уже была туда синхронизирована ([VoiceNote.vaultPath] не null).
     * Ошибка vault не откатывает локальный текст: он записывается как
     * черновик до попытки синка и остаётся в [isDraft] = true. Если заметка
     * синхронизирована, а vault не настроен (`vault == null`), локальная
     * правка делает vault-копию устаревшей — заметка тоже помечается
     * черновиком (`isDraft = true`), [VoiceNote.vaultPath] сохраняется для
     * удаления/повторного синка.
     */
    private suspend fun saveWithOptionalVault(updated: VoiceNote, previous: VoiceNote): VoiceNote {
        val sink = activeVault()
        if (sink != null && previous.vaultPath != null) {
            val pending = updated.copy(isDraft = true)
            files.atomicWrite(pending.markdownPath, renderMarkdown(pending).encodeToByteArray())
            notes[pending.id] = pending
            return pushToVault(pending, includeAudio = false)
        }
        val pending = if (previous.vaultPath != null) updated.copy(isDraft = true) else updated
        files.atomicWrite(pending.markdownPath, renderMarkdown(pending).encodeToByteArray())
        notes[pending.id] = pending
        return pending
    }

    /**
     * Пишет пару в vault и только после успеха отмечает заметку
     * синхронизированной локально. При исключении sink локальный Markdown
     * остаётся черновиком, а исключение уходит вызывающему.
     */
    private suspend fun pushToVault(note: VoiceNote, includeAudio: Boolean): VoiceNote {
        val sink = activeVault() ?: return note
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
        val sink = activeVault()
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
        val original = note.text.trim()
        val translation = note.translatedText?.trim()?.takeIf { it.isNotEmpty() }
        val body = buildString {
            note.audioFileName?.let { append("![[$it]]\n\n") }
            append(original)
        }
        // Позиция разделителя в теле: единственный способ отличить
        // пользовательский `\n\n---\n\n` и `---` внутри самого перевода от
        // служебной границы. Хранится вместе с явным флагом translated.
        val translationStart = if (translation != null) body.length else null
        val sb = StringBuilder()
        sb.append("---\n")
        sb.append("potsVoiceNote: ${note.id}\n")
        sb.append("created: ${note.createdAtMs}\n")
        note.audioFileName?.let { sb.append("audio: $it\n") }
        note.vaultPath?.let { sb.append("vaultPath: $it\n") }
        sb.append("draft: ${note.isDraft}\n")
        sb.append("translated: ${translation != null}\n")
        translationStart?.let { sb.append("translationStart: $it\n") }
        sb.append("---\n\n")
        sb.append(body)
        if (translation != null) {
            sb.append(TRANSLATION_SEPARATOR).append(translation)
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

    /** Пропускает один перевод строки (`\r\n`, `\n` или `\r`), если он есть. */
    private fun skipLineTerminator(content: String, index: Int): Int {
        if (index >= content.length) return index
        return when (content[index]) {
            '\r' -> if (index + 1 < content.length && content[index + 1] == '\n') index + 2 else index + 1
            '\n' -> index + 1
            else -> index
        }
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
        var translatedFlag: Boolean? = null
        var translationStart: Int? = null
        for (line in frontmatter) {
            when {
                line.startsWith("potsVoiceNote:") -> id = line.substringAfter(':').trim()
                line.startsWith("created:") -> created = line.substringAfter(':').trim().toLongOrNull()
                line.startsWith("audio:") -> audio = line.substringAfter(':').trim().takeIf { it.isNotEmpty() }
                line.startsWith("vaultPath:") -> vaultPath = line.substringAfter(':').trim().takeIf { it.isNotEmpty() }
                line.startsWith("draft:") -> draft = line.substringAfter(':').trim() != "false"
                line.startsWith("translated:") -> translatedFlag = line.substringAfter(':').trim() == "true"
                line.startsWith("translationStart:") -> translationStart = line.substringAfter(':').trim().toIntOrNull()
            }
        }
        val noteId = id?.takeIf { it.isNotEmpty() } ?: return null
        val fileName = path.substringAfterLast('/').removeSuffix(".md")
        // После закрывающего `---`: конец его строки и пустая строка перед телом.
        // Оба перевода строки пропускаем, иначе тело получает лишний `\n`, и
        // позиция `translationStart` (считается от начала тела) съезжает.
        var bodyStart = close + 4
        bodyStart = skipLineTerminator(content, bodyStart)
        bodyStart = skipLineTerminator(content, bodyStart)
        val body = content.substring(bodyStart.coerceAtMost(content.length))
        // Тело: [embed аудио], оригинал, [---, перевод]. Разделитель — только
        // служебная граница перевода и только при явном `translated: true`;
        // без признака `\n\n---\n\n` в теле — пользовательский markdown.
        // Позиция разделителя берётся из `translationStart`, поэтому
        // `---`/`\n\n---\n\n` в оригинале и в переводе не ломают round-trip.
        // Убираем только embed своего аудио в начале: embeds внутри текста
        // пользователя (например `![[картинка.png]]`) — часть заметки.
        var translation: String? = null
        var originalBody = body
        if (translatedFlag == true) {
            val start = translationStart
            val atStart = start != null && start in 0..body.length && body.startsWith(TRANSLATION_SEPARATOR, start)
            val separatorIndex = if (atStart) {
                start!!
            } else {
                // Файл поправлен вручную и позиция устарела — лучшая догадка
                // последняя служебная граница; без неё перевод не выделяем.
                body.lastIndexOf(TRANSLATION_SEPARATOR).takeIf { it >= 0 } ?: -1
            }
            if (separatorIndex >= 0) {
                val candidate = body.substring(separatorIndex + TRANSLATION_SEPARATOR.length).trim()
                if (candidate.isNotEmpty()) {
                    translation = candidate
                    originalBody = body.substring(0, separatorIndex)
                }
            }
        }
        val original = stripLeadingAudioEmbed(originalBody, audio).trim()
        return VoiceNote(
            id = noteId,
            fileName = fileName,
            text = original,
            translatedText = translation,
            audioFileName = audio,
            markdownPath = path,
            vaultPath = vaultPath,
            isDraft = draft ?: (vaultPath == null),
            createdAtMs = created ?: 0L,
            updatedAtMs = created ?: 0L,
        )
    }

    private companion object {
        /** Служебная граница перевода в Markdown; значима только при `translated: true`. */
        const val TRANSLATION_SEPARATOR = "\n\n---\n\n"
    }
}
