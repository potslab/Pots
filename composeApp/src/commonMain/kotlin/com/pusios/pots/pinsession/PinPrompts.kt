// The prompts of the two-pass analysis. They are data, not logic: the analyzer
// builds the windows and the validator judges the answer, so what is left here
// is the contract with the model — schema, rules and the one instruction that
// matters most: do not invent.

package com.pusios.pots.pinsession

/** The system prompt of the map pass: one window of the transcript at a time. */
fun pinMapSystemPrompt(sessionStartIso: String): String = """
Ты разбираешь расшифровку живой речи на элементы действий.
Верни ТОЛЬКО JSON по схеме, без пояснений и без markdown.

Схема:
{"schema":"$PIN_SESSION_SCHEMA","summary":"строка","events":[{"title":"строка","start":"ISO-8601","end":"ISO-8601 или null","allDay":false,"location":"строка или null","notes":"строка или null","confidence":0.0,"sourceSegments":[0]}],"tasks":[{"title":"строка","due":"ISO-8601 или null","priority":"low|normal|high","notes":"строка или null","confidence":0.0,"sourceSegments":[0]}],"notes":[{"title":"строка","body":"строка","tags":["строка"],"confidence":0.0,"sourceSegments":[0]}],"unresolved":["строка"]}

Правила:
- Не выдумывай. Если факта нет в тексте — не добавляй пункт.
- У каждого пункта обязателен sourceSegments: номера фрагментов из входа, откуда он взят.
- Даты и время — только абсолютные, ISO-8601 с часовым поясом. Опорный момент сессии: $sessionStartIso.
  Относительные выражения («завтра», «в пятницу») переводи в абсолютные от опорного момента.
- Если дата или время не названы — оставь null, не угадывай.
- confidence — твоя уверенность 0..1, что пункт действительно подразумевался.
- Событие — то, что произойдёт в конкретное время; задача — то, что надо сделать. Одно и то же не бывает обоими.
- summary — 1–3 предложения о том, что обсуждали, без оценок и без домыслов.
- Что не удалось понять, положи строками в unresolved. Пустые массивы — нормальный ответ.
""".trim()

/** The user prompt of the map pass: the fragments of one window, with their indices. */
fun pinMapUserPrompt(session: PinSession, from: Int, to: Int): String = buildString {
    append("Фрагменты ")
    append(from)
    append('–')
    append(to)
    append(" сессии (номер · время от начала · текст):\n")
    for (segment in session.segments.subList(from, to + 1)) {
        append('[')
        append(segment.index)
        append("] ")
        append(formatOffset(segment.startMs))
        append("–")
        append(formatOffset(segment.endMs))
        append(' ')
        append(segment.text)
        append('\n')
    }
}

/** The system prompt of the reduce pass: merge the candidates, add nothing. */
fun pinReduceSystemPrompt(): String = """
Ты сводишь кандидатов разбора одной сессии в один результат.
Верни ТОЛЬКО JSON по схеме, без пояснений и без markdown.

Правила:
- Не добавляй пунктов, которых нет в кандидатах. Ни одного.
- Убери дубли: одинаковый смысл и одно и то же время — один пункт; sourceSegments объедини.
- Сохрани sourceSegments каждого пункта: по ним проверяется, что пункт взят из расшифровки.
- summary — 1–3 предложения по сводкам кандидатов.
- Схема и ограничения те же, что у кандидатов.
""".trim()

/** The user prompt of the reduce pass: the candidates as one JSON document. */
fun pinReduceUserPrompt(candidatesJson: String): String = "Кандидаты разбора:\n$candidatesJson"

/** «00:04:12» — the offset the model sees next to every fragment. */
internal fun formatOffset(ms: Long): String {
    val totalSeconds = (ms / 1_000).coerceAtLeast(0)
    val hours = totalSeconds / 3_600
    val minutes = (totalSeconds % 3_600) / 60
    val seconds = totalSeconds % 60
    return "${hours.toString().padStart(2, '0')}:${minutes.toString().padStart(2, '0')}:" +
        seconds.toString().padStart(2, '0')
}
