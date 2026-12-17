package com.jonnyzzz.mcpSteroid.server

import com.jonnyzzz.mcpSteroid.mcp.InputSchemaElement
import com.jonnyzzz.mcpSteroid.mcp.McpToolBase
import com.jonnyzzz.mcpSteroid.mcp.ToolCallContext
import com.jonnyzzz.mcpSteroid.mcp.ToolCallResult
import com.jonnyzzz.mcpSteroid.mcp.cliMinimum
import com.jonnyzzz.mcpSteroid.mcp.cliMissingHint
import com.jonnyzzz.mcpSteroid.mcp.cliOptional
import com.jonnyzzz.mcpSteroid.mcp.cliSynopsis
import com.jonnyzzz.mcpSteroid.mcp.description
import com.jonnyzzz.mcpSteroid.mcp.enumString
import com.jonnyzzz.mcpSteroid.mcp.get
import com.jonnyzzz.mcpSteroid.mcp.int
import com.jonnyzzz.mcpSteroid.mcp.param
import com.jonnyzzz.mcpSteroid.mcp.required
import com.jonnyzzz.mcpSteroid.mcp.string
import com.jonnyzzz.mcpSteroid.mcp.withDefaultValue
import com.jonnyzzz.mcpSteroid.prompts.generated.skill.CodingWithIntelliJContextApiPromptArticle
import com.jonnyzzz.mcpSteroid.prompts.generated.skill.ExecuteCodeToolDescriptionPromptArticle
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient

/**
 * How `steroid_execute_code` prepares the IDE and handles modal dialogs around the script.
 * One stance; everything finer is done from the script via [McpScriptContext] methods.
 */
@Serializable
enum class ModalMode(val wire: String) {
    /**
     * Default, for PSI / code-management flows: close leftover modal dialogs (deepest-first), wait out a
     * dialog-less modal progress if the IDE is mid freeze-protection/indexing (bounded,
     * `mcp.steroid.execution.dialogless.modal.wait.ms`, default 120s — progress notifications are emitted
     * while waiting), require a non-modal IDE (fail with a screenshot if a dialog survives or the wait
     * expires), commit+save documents + refresh VFS, wait for indexing (smart mode — point-in-time;
     * index-dependent reads still need smartReadAction { }), then run with the modal-dialog monitor
     * active — a modal appearing mid-run is closed and the run fails (with a thread dump + screenshot).
     * Call `allowModalDialog()` from the script first if you open a dialog on purpose.
     */
    @SerialName("smart_non_modal")
    SMART_NON_MODAL(wire = "smart_non_modal"),

    /**
     * Require a non-modal IDE **at the start** (fail with a screenshot if modal); do nothing else — no
     * sweep, no document sync, no smart-mode wait, and **no during-run monitor** (modals appearing later
     * are ignored unless the script starts one). Prepare what you need via [McpScriptContext]:
     * `syncDocuments`, `waitForSmartMode`, `closeModalDialogs`, `monitorAndCloseModalDialogs`,
     * `allowModalDialog`.
     */
    @SerialName("non_modal")
    NON_MODAL(wire = "non_modal"),

    /**
     * No sweep, no checks, no validation — the script runs against whatever IDE state exists, modal dialogs
     * included. For intentional modal-dialog workflows (open / inspect / screenshot / close a dialog
     * yourself) and trivial / hardcoded IDE actions; NOT safe for PSI / code-management flows.
     */
    @SerialName("unleashed")
    UNLEASHED(wire = "unleashed"),

    ;

    companion object {
        val DEFAULT = SMART_NON_MODAL

    }
}

@Serializable
data class ExecCodeParams(
    val taskId: String,
    val code: String,
    val reason: String,
    val timeout: Int,

    /** How to treat IDE modality around the script. See [ModalMode]. Default [ModalMode.SMART_NON_MODAL]. */
    val modal: ModalMode = ModalMode.DEFAULT,

    @Transient val executionBackend: ExecutionBackendProvenance? = null,
)

/** Article URIs a `devrig help execute_code` renders alongside the subcommand's synopsis. */
val executeCodeGuideUris = listOf(
    ExecuteCodeToolDescriptionPromptArticle().uri,
    CodingWithIntelliJContextApiPromptArticle().uri,
)

/**
 * Handler for the steroid_execute_code MCP tool.
 */
class ExecuteCodeToolSpec(val handler: () -> ExecuteCodeToolHandler) : McpToolBase() {
    override val name = "steroid_execute_code"
    override val description = "Run Kotlin with the live IDE's permissions. Code can change files and settings. " +
        "Fetch ${ExecuteCodeToolDescriptionPromptArticle().uri} with steroid_fetch_resource for the full guide."
    override val cliSynopsis = "run Kotlin in the target IDE; quote --code or prefer --code-file"

    /** A script can return an image (`logImage`), and a modal-dialog failure attaches one, so `--out` applies. */
    override val cliProducesImage = true

    override val cliGuideUris = executeCodeGuideUris

    val projectName = CommonToolParams.projectName().registerToSchema()

    // MCP callers must send code directly. The CLI also accepts it as a file (or stdin) via the
    // declared --code-file source, so it remains MCP-required while the CLI projection treats it as
    // optional.
    val code = InputSchemaElement.param("code")
        .description(
            "A suspend McpScriptContext body. Only printed results are returned with the execution_id. " +
                "Use println, printJson, printCsv or printToon. No runBlocking or return value. " +
                "Helpers and read/write actions in ${CodingWithIntelliJContextApiPromptArticle().uri}"
        )
        .cliSynopsis("Kotlin script body; shell-safe inline form: --code='println(\"hello\")'")
        .cliMissingHint(
            "missing code. Pass --code-file=<path> (preferred) or --code='println(\"hello\")'. Example:\n" +
                "  devrig execute_code --project_name=\"<key>\" --code-file=repro.kts --task_id=t1 --reason=\"reproduce issue\""
        )
        .string()
        .required()
        .cliOptional()
        .cliCodeFileSource()
        .registerToSchema()

    val taskId = CommonToolParams.taskId().registerToSchema()

    val reason = CommonToolParams.reason().registerToSchema()

    private val defaultTimeoutSeconds = 600
    val timeout = InputSchemaElement.param("timeout")
        .description("Script timeout in seconds (default $defaultTimeoutSeconds). IDE preparation has separate bounds.")
        .cliSynopsis("seconds to allow the script body to run (default 600)")
        .int()
        .withDefaultValue(defaultTimeoutSeconds)
        .cliMinimum(1.0)
        .registerToSchema()

    val modal = InputSchemaElement.param("modal")
        .description(
            "smart_non_modal (default) closes dialogs, commits and saves documents, refreshes VFS and waits for indexes. " +
                "A new dialog can be closed and fail the run unless allowed via allowModalDialog(). " +
                "non_modal checks only for a modal at start and skips preparation. Use smartReadAction for indexes. " +
                "unleashed skips all checks for intentional dialog handling only. Avoid it for PSI and edits."
        )
        .cliSynopsis("modal-dialog policy for running the script")
        .enumString(ModalMode.entries.associateBy { it.wire })
        .withDefaultValue(ModalMode.SMART_NON_MODAL)
        .registerToSchema()

    override suspend fun call(context: ToolCallContext): ToolCallResult {
        val projectName = context[projectName]
        val code = context[code]
        val taskId = context[taskId]
        val reason = context[reason]
        val timeout = context[timeout]
        val modal = context[modal]

        val execCodeParams = ExecCodeParams(
            taskId = taskId,
            code = code,
            reason = reason,
            timeout = timeout,
            modal = modal,
            executionBackend = context.executionBackendProvenance(),
        )

        return handler().executeCode(projectName, execCodeParams, context.mcpProgressReporter)
    }
}

interface ExecuteCodeToolHandler {
    suspend fun executeCode(
        projectName: String,
        execCodeParams: ExecCodeParams,
        callProgress: McpProgressReporter,
    ): ToolCallResult
}
