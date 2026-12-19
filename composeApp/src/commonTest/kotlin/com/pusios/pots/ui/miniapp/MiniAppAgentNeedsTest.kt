package com.pusios.pots.ui.miniapp

import com.pusios.pots.data.miniapp.MiniApp
import com.pusios.pots.data.miniapp.MiniAppAutomation
import com.pusios.pots.data.miniapp.MiniAppScreen
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class MiniAppAgentNeedsTest {

    private val localOnly = MiniAppScreen(
        id = "s1",
        title = "Today",
        potsUiJson = """{"type":"button","value":"Add","action":{"type":"store_put","collection":"tasks"}}""",
    )

    private val withCallback = MiniAppScreen(
        id = "s2",
        title = "Ask",
        potsUiJson = """{"type":"button","value":"Plan","action":{"event":"plan_week"}}""",
    )

    private fun app(
        screens: List<MiniAppScreen>,
        automations: List<MiniAppAutomation> = emptyList(),
        capabilities: List<String> = emptyList(),
    ) = MiniApp(id = "app", name = "App", screens = screens, automations = automations, capabilities = capabilities)

    @Test
    fun localStoreAndNavigationActionsNeedNoAgent() {
        assertTrue(agentNeeds(app(listOf(localOnly))).isEmpty())
    }

    @Test
    fun agentCallbacksAreReportedByScreenName() {
        val needs = agentNeeds(app(listOf(localOnly, withCallback)))
        assertEquals(listOf(MiniAppAgentNeed(screen = "Ask", reason = "callback: plan_week")), needs)
    }

    @Test
    fun automationsAndTheDeclaredLlmCapabilityAreReported() {
        val needs = agentNeeds(
            app(
                screens = listOf(localOnly),
                automations = listOf(MiniAppAutomation(id = "a1", title = "Daily check", prompt = "Check")),
                capabilities = listOf("llm"),
            ),
        )
        assertEquals(
            listOf(
                MiniAppAgentNeed(screen = null, reason = "capability: llm"),
                MiniAppAgentNeed(screen = null, reason = "automation: Daily check"),
            ),
            needs,
        )
    }
}
