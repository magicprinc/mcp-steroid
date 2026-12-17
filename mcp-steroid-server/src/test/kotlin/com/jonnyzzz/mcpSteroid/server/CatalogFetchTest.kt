package com.jonnyzzz.mcpSteroid.server

import com.jonnyzzz.mcpSteroid.mcp.ContentItem
import com.jonnyzzz.mcpSteroid.mcp.McpSession
import com.jonnyzzz.mcpSteroid.mcp.McpToolRegistry
import com.jonnyzzz.mcpSteroid.mcp.ToolCallParams
import com.jonnyzzz.mcpSteroid.prompts.PromptsContext
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test

class CatalogFetchTest {
    @Test
    @DisplayName("Fetch routes the selected project and returns catalog and existing guide")
    fun fetchThroughRegistry() = runBlocking {
        val projects = mutableListOf<String>()
        val registry = McpToolRegistry()
        registry.registerTool(FetchResourceToolHandler {
            object : PromptsContextHandler {
                override suspend fun buildPromptsContext(projectName: String): PromptsContext {
                    projects.add(projectName)
                    return PromptsContext("IU", 263)
                }
            }
        })
        suspend fun fetch(uri: String) = registry.callTool(
            ToolCallParams("steroid_fetch_resource", buildJsonObject {
                put("project_name", "selected-project")
                put("uri", uri)
            }), McpSession()
        )
        val page = fetch("mcp-steroid://catalog/ide?q=hierarchy")
        assertFalse(page.isError)
        assertTrue(page.content.filterIsInstance<ContentItem.Text>().single().text.contains("mcp-steroid://ide/type-hierarchy"))
        val guide = fetch("mcp-steroid://ide/type-hierarchy")
        assertFalse(guide.isError)
        assertTrue(guide.content.filterIsInstance<ContentItem.Text>().single().text.contains("```"))
        val sentinel = "synthetic-private-sentinel"
        val invalid = fetch("mcp-steroid://catalog/ide?q=$sentinel&page=0")
        assertTrue(invalid.isError)
        assertFalse(invalid.content.toString().contains(sentinel))
        assertEquals(listOf("selected-project", "selected-project", "selected-project"), projects)
    }
}
