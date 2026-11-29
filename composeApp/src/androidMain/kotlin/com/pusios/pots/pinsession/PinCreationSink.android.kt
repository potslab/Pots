// The Android side of «Добавить»: the three paths the app already owns.
//
// Nothing new is invented here. An event goes through the same
// [CalendarRepository] the `create_calendar_event` tool uses (permission dialog
// included), a task through the same [TaskStore] the scheduler fires from, and a
// note through the Obsidian write tool — the vault the user configured in
// Настройки → Инструменты, not a private folder of ours that nothing displays.

package com.pusios.pots.pinsession

import android.content.Context
import com.pusios.pots.data.AppSettings
import com.pusios.pots.data.TaskStore
import com.pusios.pots.network.tools.Tool
import com.pusios.pots.permissionQualifier
import com.pusios.pots.tools.AppPermission
import com.pusios.pots.tools.CalendarRepository
import com.pusios.pots.tools.CalendarResult
import com.pusios.pots.tools.ObsidianWriteNoteTool
import com.pusios.pots.tools.PermissionController
import org.koin.java.KoinJavaComponent
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

actual fun createPinCreationSink(): PinCreationSink {
    val context: Context = KoinJavaComponent.get(Context::class.java)
    val settings: AppSettings = KoinJavaComponent.get(AppSettings::class.java)
    // The same controller instance the permission launcher is subscribed to: a
    // fresh PermissionController would raise `permissionRequested` into the void
    // and the system dialog would never appear.
    val calendarPermission: PermissionController = KoinJavaComponent.get(
        PermissionController::class.java,
        permissionQualifier(AppPermission.CALENDAR),
    )
    return AndroidPinCreationSink(
        calendar = CalendarRepository(context, calendarPermission),
        tasks = KoinJavaComponent.get(TaskStore::class.java),
        notes = ObsidianWriteNoteTool.create(context, settings),
    )
}

private class AndroidPinCreationSink(
    private val calendar: CalendarRepository,
    private val tasks: TaskStore,
    private val notes: Tool,
) : PinCreationSink {

    override suspend fun createEvent(event: PinEvent): String? {
        // [CalendarRepository.createEvent] asks for the permission itself, through
        // the Koin controller the launcher listens to, so the dialog appears here
        // just as it does for the agent's `create_calendar_event` tool. A refusal
        // comes back as [CalendarResult.Error] and is translated below.
        return when (
            val result = calendar.createEvent(
                title = event.title,
                startTimeIso = event.startIso,
                endTimeIso = event.endIso,
                description = event.notes,
                location = event.location,
                allDay = event.allDay,
                reminderMinutes = 0,
            )
        ) {
            is CalendarResult.Success -> null
            is CalendarResult.Error -> calendarErrorText(result.message)
        }
    }

    @OptIn(ExperimentalTime::class)
    override suspend fun createTask(task: PinTask): String? {
        // The task list is a list of moments: a task with no due date has nowhere
        // to land, and inventing «today at noon» for the user is exactly the kind
        // of invention the card exists to avoid. «Изменить» takes the date.
        val due = task.dueIso?.let { runCatching { Instant.parse(it) }.getOrNull() }
            ?: return "у задачи нет срока — задайте его через «Изменить»"
        tasks.addTask(
            description = task.title,
            prompt = task.promptForAgent(),
            scheduledAtEpochMs = due.toEpochMilliseconds(),
        )
        return null
    }

    override suspend fun createNote(note: PinNote): String? {
        val result = notes.execute(
            mapOf(
                "path" to "Pots/${noteFileStem(note.title)}.md",
                "content" to noteMarkdown(note),
            ),
        )
        val map = result as? Map<*, *> ?: return "заметка не записана"
        if (map["success"] == true) return null
        val error = map["error"] as? String
        return if (error == null || error.contains("not configured")) {
            "нет хранилища заметок — выберите его в настройках (Инструменты → Obsidian)"
        } else {
            error
        }
    }
}

/** [CalendarRepository] speaks English to the agent; the card speaks to the user. */
private fun calendarErrorText(message: String): String = when {
    message.startsWith("Calendar permission denied") ->
        "нет доступа к календарю — разрешите его в настройках приложения"

    message.startsWith("No writable calendar found") ->
        "на устройстве нет календаря, куда можно записать событие"

    else -> "календарь не принял событие: $message"
}

/** What the agent is asked to do when the reminder fires: the item, nothing invented. */
private fun PinTask.promptForAgent(): String = notes?.takeIf { it.isNotBlank() }?.let { "$title — $it" } ?: title

/** A file name the vault accepts: no separators, no leading dots, bounded length. */
internal fun noteFileStem(title: String): String {
    val cleaned = title.trim().map { if (it.isLetterOrDigit() || it == ' ' || it == '-' || it == '_') it else '-' }
        .joinToString("")
        .trim('-', ' ')
        .replace(Regex("\\s+"), " ")
    val bounded = cleaned.take(60).trim()
    return bounded.ifEmpty { "note" }
}

/** The note as markdown: the title, the body, and the tags as a list. */
internal fun noteMarkdown(note: PinNote): String = buildString {
    appendLine("# ${note.title.trim()}")
    appendLine()
    appendLine(note.body.trim())
    if (note.tags.isNotEmpty()) {
        appendLine()
        appendLine(note.tags.joinToString(" ") { "#${it.trim().removePrefix("#")}" })
    }
}
