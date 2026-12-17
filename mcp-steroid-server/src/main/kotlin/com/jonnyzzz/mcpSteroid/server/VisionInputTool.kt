package com.jonnyzzz.mcpSteroid.server

import com.jonnyzzz.mcpSteroid.mcp.InputSchemaElement
import com.jonnyzzz.mcpSteroid.mcp.McpToolBase
import com.jonnyzzz.mcpSteroid.mcp.ToolCallContext
import com.jonnyzzz.mcpSteroid.mcp.ToolCallResult
import com.jonnyzzz.mcpSteroid.mcp.cliMissingHint
import com.jonnyzzz.mcpSteroid.mcp.cliSynopsis
import com.jonnyzzz.mcpSteroid.mcp.description
import com.jonnyzzz.mcpSteroid.mcp.get
import com.jonnyzzz.mcpSteroid.mcp.param
import com.jonnyzzz.mcpSteroid.mcp.required
import com.jonnyzzz.mcpSteroid.mcp.string
import com.jonnyzzz.mcpSteroid.vision.InputSequenceParser
import com.jonnyzzz.mcpSteroid.vision.InputStep
import com.jonnyzzz.mcpSteroid.vision.InputTarget
import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient

/**
 * Handler for the steroid_input MCP tool.
 */
class VisionInputToolSpec(val handler: () -> VisionInputToolHandler) : McpToolBase() {
    override val name = "steroid_input"

    override val description = "Send keyboard or mouse input and force focus to window_id. Prefer IDE APIs. Separate steps by newlines or commas. Use " +
        "stick:ALT, press:CTRL+P, delay:400, type:text or click:Left@120,200 in logical screenshot pixels. Keys release at the " +
        "end. Avoid secrets."
    override val cliSynopsis = "send keyboard/mouse input to the IDE"

    val projectName = CommonToolParams.projectName().registerToSchema()

    val taskId = CommonToolParams.taskId().registerToSchema()

    val reason = CommonToolParams.reason().registerToSchema()

    val windowId = CommonToolParams.windowId()
        .required()
        .cliMissingHint("missing required --window_id (get it from `devrig list_windows`)")
        .registerToSchema()

    val sequence = InputSchemaElement.param("sequence")
        .description("Comma-separated input sequence (stick/press/type/click/delay)")
        .cliSynopsis("comma-separated input steps (stick/press/type/click/delay)")
        .cliMissingHint(
            "missing --sequence. Example:\n" +
                "  devrig input --project_name=\"<key>\" --window_id=\"<win>\" --task_id=t1 --reason=\"...\" \\\n" +
                "    --sequence=\"press:CTRL+P, type:Main, delay:200, press:ENTER\""
        )
        .string()
        .required()
        .registerToSchema()

    override suspend fun call(context: ToolCallContext): ToolCallResult {
        val projectName = context[projectName]
        val taskId = context[taskId]
        val reason = context[reason]
        val windowId = context[windowId]
        val sequence = context[sequence]

        val parsed = InputSequenceParser().parse(sequence)
        if (parsed.filterIsInstance<InputStep.Click>().any { it.target is InputTarget.Unsupported }) {
            throw IllegalArgumentException("Unsupported target in sequence. Only screenshot/screen targets are supported.")
        }

        return handler().handleInputSequence(projectName, InputParams(
            taskId = taskId,
            reason = reason,
            windowId = windowId,
            sequence = parsed,
            rawSequence = sequence,
            executionBackend = context.executionBackendProvenance(),
        ))
    }
}

@Serializable
data class InputParams(
    val taskId: String,
    val reason: String,
    val windowId: String,
    val sequence: List<InputStep>,
    val rawSequence: String? = null,
    @Transient val executionBackend: ExecutionBackendProvenance? = null,
)

interface VisionInputToolHandler {
    suspend fun handleInputSequence(projectName: String, inputParams: InputParams): ToolCallResult
}
