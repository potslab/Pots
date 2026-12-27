package com.pusios.pots.media

/** Content type the prompt enhancement is tailored for (studio toolbar modes + the audio flow). */
enum class PromptTarget { Image, Video, Music, Tts }

/** Model facts the enhancement format depends on; only the prompt character limit is used. */
data class PromptEnhancerModel(
    val id: String = "",
    val promptLimit: Int? = null,
)

/**
 * Rewrites a short user prompt into a detailed generation prompt via the
 * active chat model. Media Studio exposes this as the “✨” enhance action;
 * the template depends on the selected content type ([PromptTarget]) so a
 * music or voice-over prompt is never enhanced as an image, and each template
 * asks for the artefact that type actually needs: a production plan for video,
 * a style line plus full lyrics for music, plain spoken text for TTS.
 */
object PromptEnhancer {

    /** Default answer cap: long enough for a full song with every section. */
    const val DEFAULT_MAX_CHARS = 8000

    private const val IMAGE_TEMPLATE =
        "Ты — арт-директор. Перепиши короткий запрос пользователя в детальный профессиональный промпт для нейросетевой генерации изображения на языке исходного запроса. " +
            "Опиши сюжет и композицию (кадр, ракурс, передний и задний план), свет и цвет, стиль и технику (фотография, живопись, 3D и т. п.), " +
            "настроение и детали фактуры; не выдумывай отсутствующие объекты и не противоречь запросу. " +
            "Отвечай только переписанным промптом, без пояснений."

    private const val VIDEO_TEMPLATE =
        "Ты — режиссёр и оператор. Перепиши запрос пользователя в полноценный продакшн-промпт для нейросетевой генерации видео на языке исходного запроса. " +
            "Раскрой даже короткий запрос в детальный план ролика, сохраняя его смысл, героев и ограничения; не выдумывай то, что противоречит запросу. " +
            "Опиши: сюжет и сцену; субъект и персонажей (внешность, одежда, характер, если уместно); действие по ходу ролика; " +
            "реплики и диалоги, если они уместны; раскадровку и работу камеры — план (крупный, средний, общий), движение камеры (наезд, панорама, следование), ракурс; " +
            "свет и цвет; атмосферу и настроение; стиль и жанр; тайминг и динамику по секундам; звук и музыку. " +
            "Отвечай только готовым промптом, без пояснений и вступлений."

    private const val MUSIC_TEMPLATE =
        "Ты — продюсер и автор песен. Перепиши запрос пользователя в готовый профессиональный промпт для нейросетевой генерации музыки " +
            "(песни или трека) в формате, пригодном для Suno/PlusVibe, на языке исходного запроса. " +
            "Структура ответа: 1) блок стиля одной строкой — жанр, настроение, эпоха и атмосфера, инструменты, характер вокала (мужской/женский, тембр, манера), стиль продакшена; " +
            "без технических параметров микса, эквалайзера, частот и громкости («тихие низы», «громкие верха») и без BPM — не заменяй песню описанием темпа. " +
            "2) после пустой строки — ПОЛНЫЙ текст песни с разметкой секций: [Intro], [Verse 1], [Pre-Chorus], [Chorus], [Verse 2], [Bridge], [Outro]; " +
            "осмысленный сюжет, живые образы, рифмы и ритм; не обрывай песню — все секции целиком, от интро до аутро. " +
            "Если пользователь дал свои слова или строки — сохрани их смысл и формулировки и улучши ритм и рифмы, не заменяй своим текстом. " +
            "Если пользователь просит «без слов», «инструментал» или «минус» — верни только блок стиля, без текста песни и без тегов секций. " +
            "Не добавляй пояснений и вступлений — только стиль и текст песни."

    private const val TTS_TEMPLATE =
        "Оптимизируй текст пользователя для озвучивания синтезом речи: сделай формулировки естественными для живого чтения, " +
            "расставь пунктуацию для интонации и пауз, разбей слишком длинные предложения. " +
            "Удали сценические ремарки и инструкции чтецу (например, слово «запятая», «пауза», пометы эмоций в скобках) — " +
            "оставь только текст, который должен прозвучать. " +
            "Отвечай только готовым текстом, без пояснений, на языке исходного текста."

    private fun template(target: PromptTarget): String = when (target) {
        PromptTarget.Image -> IMAGE_TEMPLATE
        PromptTarget.Video -> VIDEO_TEMPLATE
        PromptTarget.Music -> MUSIC_TEMPLATE
        PromptTarget.Tts -> TTS_TEMPLATE
    }

    fun buildPrompt(
        raw: String,
        target: PromptTarget = PromptTarget.Image,
        model: PromptEnhancerModel? = null,
    ): String {
        val tail = if (target == PromptTarget.Tts) "Готовый текст:" else "Детальный промпт:"
        val limit = model?.promptLimit?.takeIf { it > 0 }
        val limitNote = limit?.let { "\n(уложись в $it символов)" }.orEmpty()
        return "${template(target)}\n\nЗапрос: $raw$limitNote\n\n$tail"
    }

    private val FENCE_LINE = Regex("^\\s*(```|~~~).*$")

    /** A standalone section tag like `[Verse 1]` or `[Chorus]`. */
    private val SECTION_TAG = Regex(
        "^\\[(intro|verse|pre-chorus|pre chorus|chorus|bridge|hook|outro|instrumental|break|interlude)([^]]*)]$",
        RegexOption.IGNORE_CASE,
    )

    /** A service line the model sometimes opens with: «Вот улучшенный промпт:» / «Prompt:». */
    private val SERVICE_PREFIX = Regex(
        "^(вот|ниже|улучшенный|детальный|готовый|расширенный|enhanced|improved|here(?:'s| is)|prompt|промпт|ответ|текст)(\\s[^\\n]{0,80})?:\\s*$",
        RegexOption.IGNORE_CASE,
    )

    /**
     * Cleans the model output for the prompt field: drops markdown code fences
     * and service labels, keeps line breaks and section tags intact, and caps
     * the text on a line boundary so a song is never cut in the middle of a
     * verse (a dangling section tag is dropped as well).
     */
    fun clean(raw: String, maxChars: Int = DEFAULT_MAX_CHARS): String {
        var text = raw.replace("\r\n", "\n").trim()
        text = text.lines().filterNot { FENCE_LINE.matches(it) }.joinToString("\n")
        val lines = text.lines().toMutableList()
        while (lines.isNotEmpty() && lines.first().isBlank()) lines.removeAt(0)
        while (lines.isNotEmpty() && SERVICE_PREFIX.matches(lines.first().trim())) lines.removeAt(0)
        while (lines.isNotEmpty() && lines.first().isBlank()) lines.removeAt(0)
        text = lines.joinToString("\n")
        text = text.trim().trim('"', '«', '»').trim()
        text = text.lines().joinToString("\n") { it.trimEnd() }.trim()
        val limit = maxChars.coerceAtLeast(1)
        return if (text.length > limit) truncateAtBoundary(text, limit) else text
    }

    private fun truncateAtBoundary(text: String, maxChars: Int): String {
        val head = text.substring(0, maxChars)
        val cut = head.lastIndexOf('\n')
        if (cut <= 0) return head.trimEnd()
        val kept = head.substring(0, cut).trimEnd()
        val lastLine = kept.lines().lastOrNull()?.trim().orEmpty()
        if (SECTION_TAG.matches(lastLine)) {
            return kept.lines().dropLast(1).joinToString("\n").trimEnd()
        }
        return kept
    }
}
