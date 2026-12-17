package com.jonnyzzz.mcpSteroid.server

import com.jonnyzzz.mcpSteroid.mcp.McpToolBase
import com.jonnyzzz.mcpSteroid.mcp.ToolCallContext
import com.jonnyzzz.mcpSteroid.mcp.ToolCallResult
import com.jonnyzzz.mcpSteroid.mcp.get
import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient

/**
 * Handler for the steroid_take_screenshot MCP tool.
 */
class VisionScreenshotToolSpec(val handler: () -> VisionScreenshotToolHandler) : McpToolBase() {
    override val name = "steroid_take_screenshot"

    override val description = "Capture one IDE window for UI debugging. Select window_id via steroid_list_windows. The image, tree and metadata are " +
        "saved. Use logical coordinates only with steroid_input. Avoid sensitive views."
    override val cliSynopsis = "capture a screenshot of the IDE"

    /** Its result always carries the captured PNG, so `--out` can redirect it. */
    override val cliProducesImage = true

    val projectName = CommonToolParams.projectName().registerToSchema()

    val taskId = CommonToolParams.taskId().registerToSchema()

    val reason = CommonToolParams.reason().registerToSchema()

    val windowId = CommonToolParams.windowId()
        .registerToSchema()

    override suspend fun call(context: ToolCallContext): ToolCallResult {
        val projectName = context[projectName]
        val taskId = context[taskId]
        val reason = context[reason]
        val windowId = context[windowId]

        return handler().screenshotWindow(
            projectName,
            ScreenshotParams(
                taskId = taskId,
                reason = reason,
                windowId = windowId,
                executionBackend = context.executionBackendProvenance(),
            ),
            context.mcpProgressReporter,
        )
    }
}

@Serializable
data class ScreenshotParams(
    val taskId: String,
    val reason: String,
    val windowId: String? = null,
    @Transient val executionBackend: ExecutionBackendProvenance? = null,
)

interface VisionScreenshotToolHandler {
    suspend fun screenshotWindow(
        projectName: String,
        screenshotParams: ScreenshotParams,
        mcpProgressReporter: McpProgressReporter
    ): ToolCallResult
}
