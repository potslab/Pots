package com.pusios.pots.tools

import com.pusios.pots.data.ToolAllowlistElement
import com.pusios.pots.data.ToolExecutor
import com.pusios.pots.network.tools.ParameterSchema
import com.pusios.pots.network.tools.Tool
import com.pusios.pots.network.tools.ToolSchema
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A sub-agent run pins its tool allowlist in the coroutine context. A hallucinated call to
 * anything outside it (spawn_subagent, a UI-interactive tool) is refused before execution,
 * even though the global tool list contains it.
 */
class SubagentToolAllowlistTest {

    private fun fakeTool(name: String): Tool = object : Tool {
        override val schema = ToolSchema(
            name = name,
            description = "Fake $name",
            parameters = mapOf("input" to ParameterSchema(type = "string", description = "Input", required = false)),
        )

        override suspend fun execute(args: Map<String, Any>): Any = "done-$name"
    }

    @Test
    fun `tool outside the allowlist is refused and never executed`() = runBlocking {
        val executed = mutableListOf<String>()
        val tools = listOf("spawn_subagent", "web_search").map { name ->
            object : Tool {
                override val schema = ToolSchema(name = name, description = "d", parameters = emptyMap())
                override suspend fun execute(args: Map<String, Any>): Any {
                    executed += name
                    return "done-$name"
                }
            }
        }
        val executor = ToolExecutor { tools }

        val refused = withContext(ToolAllowlistElement(setOf("web_search"))) {
            executor.executeTool("spawn_subagent", "{}", "subagent-task-1")
        }
        assertTrue(refused.contains("not available to a sub-agent"), refused)
        assertTrue(executed.isEmpty(), "the blocked tool must not run")

        val allowed = withContext(ToolAllowlistElement(setOf("web_search"))) {
            executor.executeTool("web_search", "{}", "subagent-task-1")
        }
        assertEquals("done-web_search", allowed)
        assertEquals(listOf("web_search"), executed)
    }

    @Test
    fun `main chat without allowlist still reaches its tools`() = runBlocking {
        val executor = ToolExecutor { listOf(fakeTool("spawn_subagent")) }

        assertEquals("done-spawn_subagent", executor.executeTool("spawn_subagent", "{}", "chat-1"))
    }
}
