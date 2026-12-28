package com.pusios.pots.ui.tts

/** Android TTS rejects very long utterances; stay comfortably below the platform limit. */
const val MAX_SPEECH_CHUNK_CHARS = 3000

/**
 * Cloud TTS models cap the prompt well below Android's limit, so a cloud
 * utterance is split into smaller pieces.
 */
const val MAX_CLOUD_SPEECH_CHUNK_CHARS = 1000

fun chunkTextForSpeech(
    text: String,
    maxChars: Int = MAX_SPEECH_CHUNK_CHARS,
): List<String> {
    if (text.isBlank()) return emptyList()
    require(maxChars > 0) { "maxChars must be positive" }

    val chunks = mutableListOf<String>()
    val current = StringBuilder()
    for (word in text.split(' ', '\n', '\t', '\r').filter { it.isNotBlank() }) {
        if (word.length > maxChars) {
            if (current.isNotEmpty()) {
                chunks += current.toString()
                current.clear()
            }
            chunks += word.chunked(maxChars)
            continue
        }
        if (current.isEmpty()) {
            current.append(word)
        } else if (current.length + 1 + word.length <= maxChars) {
            current.append(' ').append(word)
        } else {
            chunks += current.toString()
            current.clear()
            current.append(word)
        }
    }
    if (current.isNotEmpty()) chunks += current.toString()
    return chunks
}

/**
 * Speaks in platform-sized pieces while keeping barge-in and stop working between chunks.
 *
 * The stop is checked between pieces, not only inside the one that plays: a
 * press of the stop button aborts the current utterance, and without this the
 * loop immediately started the next piece — the answer went on talking.
 */
suspend fun PotsTextToSpeech.sayChunked(
    text: String,
    flush: Boolean = true,
    interrupt: Boolean = true,
) {
    val chunks = chunkTextForSpeech(text)
    if (chunks.isEmpty()) return
    val generation = stopGeneration
    for ((index, chunk) in chunks.withIndex()) {
        if (stopGeneration != generation) return
        say(chunk, flush && index == 0, interrupt && index == 0)
        if (stopGeneration != generation) return
    }
}

/**
 * Splits [text] into pieces small enough for a cloud TTS model, preferring
 * sentence boundaries and falling back to word boundaries only for a sentence
 * longer than [maxChars]. Each piece is trimmed and non-empty.
 */
fun chunkTextForCloudSpeech(
    text: String,
    maxChars: Int = MAX_CLOUD_SPEECH_CHUNK_CHARS,
): List<String> {
    if (text.isBlank()) return emptyList()
    require(maxChars > 0) { "maxChars must be positive" }
    val chunks = mutableListOf<String>()
    val current = StringBuilder()
    fun flush() {
        if (current.isNotEmpty()) {
            chunks += current.toString()
            current.clear()
        }
    }
    for (sentence in splitSpeechSentences(text)) {
        if (sentence.length > maxChars) {
            flush()
            chunks += chunkTextForSpeech(sentence, maxChars)
            continue
        }
        when {
            current.isEmpty() -> current.append(sentence)

            current.length + 1 + sentence.length <= maxChars -> current.append(' ').append(sentence)

            else -> {
                flush()
                current.append(sentence)
            }
        }
    }
    flush()
    return chunks
}

/** Sentence-sized pieces: breaks after `.`/`!`/`?`/`…` runs and on every newline. */
private fun splitSpeechSentences(text: String): List<String> {
    val sentences = mutableListOf<String>()
    val current = StringBuilder()
    fun flush() {
        val sentence = current.toString().trim()
        if (sentence.isNotEmpty()) sentences += sentence
        current.clear()
    }
    var i = 0
    while (i < text.length) {
        val ch = text[i]
        if (ch == '\n' || ch == '\r') {
            flush()
            i += 1
            continue
        }
        current.append(ch)
        i += 1
        if (ch == '.' || ch == '!' || ch == '?' || ch == '…') {
            while (i < text.length && text[i] in SENTENCE_TAIL) {
                current.append(text[i])
                i += 1
            }
            val next = text.getOrNull(i)
            if (next == null || next.isWhitespace()) flush()
        }
    }
    flush()
    return sentences
}

private const val SENTENCE_TAIL = ".!?…\"»)"
