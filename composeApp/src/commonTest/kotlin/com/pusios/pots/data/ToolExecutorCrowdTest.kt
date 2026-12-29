package com.pusios.pots.data

import com.pusios.pots.network.tools.Tool
import com.pusios.pots.network.tools.ToolSchema
import com.pusios.pots.tools.ToolActivation
import com.pusios.pots.tools.callableTools
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * «Толпа»: the main agent in the crowd mode is an orchestrator. The executor refuses every
 * non-crowd tool it may hallucinate, including the meta-tools and a tool activated before the
 * mode was switched on, with a message that points at `spawn_subagent`. Sub-agent runs keep
 * their own allowlisted tools under the same mode.
 */
class ToolExecutorCrowdTest {

    private fun tool(name: String, executed: MutableList<String>): Tool = object : Tool {
        override val schema = ToolSchema(name = name, description = "fake $name", parameters = emptyMap())

        override suspend fun execute(args: Map<String, Any>): Any {
            executed += name
            return "done-$name"
        }
    }

    @Test
    fun `main agent in crowd mode is refused an ordinary tool with a pointer to spawn_subagent`() = runBlocking {
        val executed = mutableListOf<String>()
        val tools = listOf("spawn_subagent", "web_search", "generate_image").map { tool(it, executed) }
        val executor = ToolExecutor(toolsProvider = { tools }, crowdMainMode = { true })

        val refused = executor.executeTool("web_search", "{}", "chat-crowd-1")

        assertTrue(refused.contains("spawn_subagent"), refused)
        assertTrue(executed.isEmpty(), "the refused tool must not run")
        assertEquals("done-spawn_subagent", executor.executeTool("spawn_subagent", "{}", "chat-crowd-1"))
    }

    @Test
    fun `meta tools cannot be used by the main agent in crowd mode to reach hidden tools`() = runBlocking {
        val executed = mutableListOf<String>()
        val available = listOf(tool("spawn_subagent", executed), tool("web_search", executed))
        val executor = ToolExecutor(toolsProvider = { callableTools(available) }, crowdMainMode = { true })

        for (meta in listOf("list_tools", "find_tools", "describe_tool")) {
            val result = executor.executeTool(meta, """{"query":"web search","name":"web_search"}""", "chat-crowd-2")
            assertTrue(result.contains("spawn_subagent"), "$meta must be refused with a pointer: $result")
        }
        assertTrue(executed.isEmpty(), "no tool may run behind the meta-tools: $executed")
    }

    @Test
    fun `a tool activated before the switch is still refused to the main agent in crowd mode`() = runBlocking {
        val executed = mutableListOf<String>()
        val tools = listOf(tool("spawn_subagent", executed), tool("web_search", executed))
        val executor = ToolExecutor(toolsProvider = { tools }, crowdMainMode = { true })
        // The chat pulled web_search in with describe_tool before «Толпа» was switched on.
        ToolActivation.activate("chat-crowd-3", "web_search")

        val refused = executor.executeTool("web_search", "{}", "chat-crowd-3")

        assertTrue(refused.contains("spawn_subagent"), refused)
        assertTrue(executed.isEmpty(), "a previously activated tool must not execute in crowd mode")
    }

    @Test
    fun `a crowd sub-agent run keeps its allowlisted ordinary tool under the crowd mode`() = runBlocking {
        val executed = mutableListOf<String>()
        val tools = listOf(tool("web_search", executed), tool("spawn_subagent", executed))
        val executor = ToolExecutor(toolsProvider = { tools }, crowdMainMode = { true })

        val allowed = withContext(ToolAllowlistElement(setOf("web_search"))) {
            executor.executeTool("web_search", "{}", "subagent-task-1")
        }
        assertEquals("done-web_search", allowed)

        val refused = withContext(ToolAllowlistElement(setOf("web_search"))) {
            executor.executeTool("spawn_subagent", "{}", "subagent-task-1")
        }
        assertTrue(refused.contains("not available to a sub-agent"), refused)
        assertEquals(listOf("web_search"), executed)
    }

    @Test
    fun `a background run and a sub-agent resolve the ordinary tools while the main agent gets the queue tools`() = runBlocking {
        val executed = mutableListOf<String>()
        val ordinary = listOf(tool("web_search", executed))
        val crowd = listOf(tool("spawn_subagent", executed))
        // Same audience rule as the platform: ordinary tools for a sub-agent / background run,
        // only the queue tools for the main chat agent.
        val executor = ToolExecutor(
            crowdMainMode = { true },
            platformTools = { isOrdinary -> if (isOrdinary) ordinary else crowd },
        )

        // Heartbeat / scheduled task: headless, no allowlist.
        val background = withContext(HeadlessRunElement()) {
            executor.executeTool("web_search", "{}", "heartbeat-chat")
        }
        assertEquals("done-web_search", background)

        // Sub-agent: allowlist, and the lookup must see the ordinary set at crowd on.
        val subagent = withContext(ToolAllowlistElement(setOf("web_search"))) {
            executor.executeTool("web_search", "{}", "subagent-task-2")
        }
        assertEquals("done-web_search", subagent)

        // Main chat at crowd on: refused before resolution, its own queue tool resolves.
        val refused = executor.executeTool("web_search", "{}", "chat-crowd-4")
        assertTrue(refused.contains("spawn_subagent"), refused)
        assertEquals("done-spawn_subagent", executor.executeTool("spawn_subagent", "{}", "chat-crowd-4"))
        assertEquals(listOf("web_search", "web_search", "spawn_subagent"), executed)
    }

    @Test
    fun `with the crowd mode off the main agent executes its tools as before`() = runBlocking {
        val executed = mutableListOf<String>()
        val executor = ToolExecutor(toolsProvider = { listOf(tool("web_search", executed)) }, crowdMainMode = { false })

        assertEquals("done-web_search", executor.executeTool("web_search", "{}", "chat-plain-1"))
        assertEquals(listOf("web_search"), executed)
    }
}
