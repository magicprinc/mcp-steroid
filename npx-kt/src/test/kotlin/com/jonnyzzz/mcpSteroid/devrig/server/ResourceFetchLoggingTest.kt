package com.jonnyzzz.mcpSteroid.devrig.server

import ch.qos.logback.classic.Level
import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import com.jonnyzzz.mcpSteroid.mcp.McpSession
import com.jonnyzzz.mcpSteroid.mcp.McpToolRegistry
import com.jonnyzzz.mcpSteroid.mcp.ToolCallParams
import com.jonnyzzz.mcpSteroid.prompts.PromptsContext
import com.jonnyzzz.mcpSteroid.server.FetchResourceToolHandler
import com.jonnyzzz.mcpSteroid.server.PromptsContextHandler
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.slf4j.LoggerFactory
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ResourceFetchLoggingTest {
    @Test
    @DisplayName("Both fetch loggers omit query text on valid, invalid and unknown resource requests")
    fun privateQuery() = runBlocking {
        val registry = McpToolRegistry()
        val fetch = FetchResourceToolHandler {
            object : PromptsContextHandler {
                override suspend fun buildPromptsContext(projectName: String) = PromptsContext("IU", 263)
            }
        }
        registry.registerTool(fetch)
        val marker = "private-query-sentinel"
        val sink = ListAppender<ILoggingEvent>().apply { start() }
        val loggers = listOf(registry, fetch).associate { tool ->
            val logger = LoggerFactory.getLogger(tool.javaClass) as Logger
            logger to logger.level
        }
        try {
            for (logger in loggers.keys) {
                logger.level = Level.INFO
                logger.addAppender(sink)
                logger.info("capture control")
            }
            assertEquals(2, sink.list.count { it.formattedMessage == "capture control" })
            val uri = "mcp-steroid://catalog/ide?q=$marker"
            for (input in listOf(uri, "$uri&page=0", "mcp-steroid://missing/$marker")) {
                val args = buildJsonObject {
                    put("project_name", "fixture")
                    put("uri", input)
                }
                val raw = buildJsonObject {
                    put("name", fetch.name)
                    put("arguments", args)
                }
                registry.callTool(ToolCallParams(fetch.name, args, raw), McpSession())
            }
            val leaking = sink.list.filter { marker in it.formattedMessage }.map { it.loggerName }.distinct()
            assertTrue(leaking.isEmpty(), "Unexpected resource arguments in $leaking")
        } finally {
            for ((logger, level) in loggers) {
                logger.detachAppender(sink)
                logger.level = level
            }
            sink.stop()
        }
    }
}
