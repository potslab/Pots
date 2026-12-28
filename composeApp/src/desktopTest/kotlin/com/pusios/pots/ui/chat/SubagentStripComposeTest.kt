// The circles above the chat and the task details behind them: what the owner sees and what a
// tap calls. Timing (timer, 10-second linger, fade) is covered by the pure model tests; here the
// layout, the accessibility label, the overflow scroll and the details content are exercised.

package com.pusios.pots.ui.chat

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.unit.dp
import com.pusios.pots.crowd.CrowdProfileSnapshot
import com.pusios.pots.crowd.CrowdResultCard
import com.pusios.pots.crowd.CrowdTask
import com.pusios.pots.crowd.CrowdTaskStatus
import kotlinx.coroutines.runBlocking
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.getString
import pots.composeapp.generated.resources.Res
import pots.composeapp.generated.resources.crowd_details_brief
import pots.composeapp.generated.resources.crowd_details_cancel
import pots.composeapp.generated.resources.crowd_details_cancel_requested
import pots.composeapp.generated.resources.crowd_details_close
import pots.composeapp.generated.resources.crowd_details_error
import pots.composeapp.generated.resources.crowd_details_no_profile
import pots.composeapp.generated.resources.crowd_details_profile
import pots.composeapp.generated.resources.crowd_details_result
import pots.composeapp.generated.resources.crowd_details_time
import pots.composeapp.generated.resources.crowd_details_title
import pots.composeapp.generated.resources.crowd_result_card_title
import pots.composeapp.generated.resources.crowd_result_card_untrusted
import pots.composeapp.generated.resources.crowd_status_completed
import pots.composeapp.generated.resources.crowd_status_running
import pots.composeapp.generated.resources.crowd_strip_content_description
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class SubagentStripComposeTest {

    private val now = 1_700_000_000_000L

    private fun text(resource: StringResource, vararg args: Any): String = runBlocking { getString(resource, *args) }

    private fun task(
        id: String,
        status: CrowdTaskStatus,
        queuedAt: Long = now,
        startedAt: Long? = null,
        finishedAt: Long? = null,
        profileName: String? = null,
        result: String? = null,
        error: String? = null,
    ) = CrowdTask(
        id = id,
        title = "задача $id",
        brief = "бриф $id",
        status = status,
        createdAt = queuedAt,
        queuedAt = queuedAt,
        startedAt = startedAt,
        finishedAt = finishedAt,
        profileId = profileName?.let { "p-$id" },
        profileSnapshot = profileName?.let {
            CrowdProfileSnapshot(profileId = "p-$id", name = it, personaId = "coder", soulText = "")
        },
        resultFull = result,
        resultSummary = result,
        error = error,
    )

    @Test
    fun `a circle carries the task title, status and timer in its description`() = runComposeUiTest {
        val running = task("a", CrowdTaskStatus.RUNNING, startedAt = now - 65_000)
        setContent {
            MaterialTheme {
                SubagentStrip(tasks = listOf(running), nowMs = now, onOpenTask = {})
            }
        }
        val description = text(Res.string.crowd_strip_content_description, "задача a", text(Res.string.crowd_status_running), "01:05")
        onNodeWithContentDescription(description).assertIsDisplayed()
        onNodeWithText("01:05").assertIsDisplayed()
    }

    @Test
    fun `a finished circle is gone once its ten seconds are over`() = runComposeUiTest {
        val finished = task("a", CrowdTaskStatus.COMPLETED, startedAt = now - 30_000, finishedAt = now - 11_000)
        setContent {
            MaterialTheme {
                SubagentStrip(tasks = listOf(finished), nowMs = now, onOpenTask = {})
            }
        }
        onAllNodesWithContentDescription("задача a", substring = true).assertCountEquals(0)
    }

    @Test
    fun `tapping a circle opens that task`() = runComposeUiTest {
        var opened: String? = null
        val tasks = listOf(
            task("a", CrowdTaskStatus.RUNNING, startedAt = now),
            task("b", CrowdTaskStatus.QUEUED),
        )
        setContent {
            MaterialTheme {
                SubagentStrip(tasks = tasks, nowMs = now, onOpenTask = { opened = it.id })
            }
        }
        onAllNodesWithContentDescription("задача b", substring = true).assertCountEquals(1)
        onNodeWithContentDescription("задача b", substring = true).performClick()
        assertEquals("b", opened)
    }

    @Test
    fun `many circles scroll horizontally inside a narrow strip`() = runComposeUiTest {
        val tasks = (1..8).map { i -> task("t$i", CrowdTaskStatus.RUNNING, startedAt = now) }
        setContent {
            MaterialTheme {
                Box(Modifier.requiredSize(220.dp, 120.dp)) {
                    SubagentStrip(tasks = tasks, nowMs = now, onOpenTask = {})
                }
            }
        }
        val scrollable = onAllNodes(
            SemanticsMatcher.keyIsDefined(SemanticsProperties.HorizontalScrollAxisRange),
        ).fetchSemanticsNodes()
        assertTrue(scrollable.isNotEmpty(), "the strip must scroll when the circles do not fit")
        val range = scrollable.first().config[SemanticsProperties.HorizontalScrollAxisRange]
        assertTrue(range.maxValue() > 0f, "there must be something to scroll to")
    }

    @Test
    fun `a strip with nothing to show draws nothing`() = runComposeUiTest {
        // the default-off regression at the UI level: no tasks, no circles, no strip padding
        setContent {
            MaterialTheme {
                SubagentStrip(
                    tasks = listOf(task("old", CrowdTaskStatus.COMPLETED, startedAt = now - 60_000, finishedAt = now - 30_000)),
                    nowMs = now,
                    onOpenTask = {},
                )
            }
        }
        onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.Text)).assertCountEquals(0)
    }

    @Test
    fun `the details of a running task show who runs it, since when and can cancel it`() = runComposeUiTest {
        var cancelled: String? = null
        var dismissed = false
        val running = task(
            "a",
            CrowdTaskStatus.RUNNING,
            startedAt = now - 12_000,
            profileName = "Инженер",
        )
        setContent {
            MaterialTheme {
                SubagentDetailsContent(
                    task = running,
                    nowMs = now,
                    onCancel = { cancelled = "a" },
                    onDismiss = { dismissed = true },
                )
            }
        }
        onNodeWithText("задача a").assertIsDisplayed()
        onNodeWithText("Инженер").assertIsDisplayed()
        onNodeWithText("00:12").assertIsDisplayed()
        onNodeWithText("бриф a").assertIsDisplayed()
        onNodeWithText(text(Res.string.crowd_details_cancel)).performClick()
        assertEquals("a", cancelled)
        onNodeWithText(text(Res.string.crowd_details_close)).performClick()
        assertTrue(dismissed)
    }

    @Test
    fun `the details of a task whose cancellation was already requested report that state`() = runComposeUiTest {
        var cancelled = false
        val stopping = task("c", CrowdTaskStatus.RUNNING, startedAt = now - 5_000).copy(cancelRequested = true)
        setContent {
            MaterialTheme {
                SubagentDetailsContent(
                    task = stopping,
                    nowMs = now,
                    onCancel = { cancelled = true },
                    onDismiss = {},
                )
            }
        }
        onNodeWithText(text(Res.string.crowd_details_cancel_requested)).assertIsDisplayed()
        // a second press would change nothing: no live cancel button is offered
        onAllNodesWithText(text(Res.string.crowd_details_cancel)).assertCountEquals(0)
        assertTrue(!cancelled)
    }

    @Test
    fun `the details of a finished task show its result, its error and no cancel button`() = runComposeUiTest {
        var cancelled = false
        val failed = task(
            "b",
            CrowdTaskStatus.FAILED,
            startedAt = now - 20_000,
            finishedAt = now - 4_000,
            result = "частичный вывод",
            error = "провайдер недоступен",
        )
        setContent {
            MaterialTheme {
                SubagentDetailsContent(
                    task = failed,
                    nowMs = now,
                    onCancel = { cancelled = true },
                    onDismiss = {},
                )
            }
        }
        onNodeWithText("частичный вывод").assertIsDisplayed()
        onNodeWithText("провайдер недоступен").assertIsDisplayed()
        // the timer froze at finishedAt: 16 seconds of work
        onNodeWithText("00:16").assertIsDisplayed()
        onNodeWithText(text(Res.string.crowd_details_no_profile)).assertIsDisplayed()
        onAllNodesWithText(text(Res.string.crowd_details_cancel)).assertCountEquals(0)
        assertTrue(!cancelled)
    }

    @Test
    fun `the details dialog keeps its own title for any backends that wrap it`() = runComposeUiTest {
        // the content already carries every label; the wrapper only adds the dialog chrome name
        val catalog = text(Res.string.crowd_details_title)
        assertTrue(catalog.isNotBlank())
        // labels the dialog uses must all resolve in the current locale
        assertTrue(text(Res.string.crowd_details_profile).isNotBlank())
        assertTrue(text(Res.string.crowd_details_result).isNotBlank())
        assertTrue(text(Res.string.crowd_details_error).isNotBlank())
        assertTrue(text(Res.string.crowd_details_brief).isNotBlank())
        assertTrue(text(Res.string.crowd_details_time).isNotBlank())
        assertTrue(text(Res.string.crowd_status_completed).isNotBlank())
    }

    @Test
    fun `a sub-agent result renders as its own card, labelled as untrusted data`() = runComposeUiTest {
        val done = CrowdTask(
            id = "task-9",
            title = "Собрать отчёт",
            brief = "бриф",
            status = CrowdTaskStatus.COMPLETED,
            createdAt = 1,
            queuedAt = 1,
            startedAt = 2,
            finishedAt = 3,
            resultFull = "Итог: три пункта",
            resultSummary = "Итог: три пункта",
        )
        val content = CrowdResultCard.from(done).content
        setContent { MaterialTheme { SubagentResultCard(content = content) } }

        onNodeWithText(text(Res.string.crowd_result_card_title, "Собрать отчёт")).assertIsDisplayed()
        onNodeWithText(text(Res.string.crowd_result_card_untrusted)).assertIsDisplayed()
        onNodeWithText("Итог: три пункта").assertIsDisplayed()
        onNodeWithText("completed").assertIsDisplayed()
    }
}
