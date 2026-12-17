package com.jonnyzzz.mcpSteroid.server

import com.jonnyzzz.mcpSteroid.mcp.CliExtraOption
import com.jonnyzzz.mcpSteroid.mcp.CliOptionType
import com.jonnyzzz.mcpSteroid.mcp.InputSchemaElement
import com.jonnyzzz.mcpSteroid.mcp.McpToolBase
import com.jonnyzzz.mcpSteroid.mcp.ToolCallContext
import com.jonnyzzz.mcpSteroid.mcp.ToolCallResult
import com.jonnyzzz.mcpSteroid.mcp.boolean
import com.jonnyzzz.mcpSteroid.mcp.cliMissingHint
import com.jonnyzzz.mcpSteroid.mcp.cliSynopsis
import com.jonnyzzz.mcpSteroid.mcp.description
import com.jonnyzzz.mcpSteroid.mcp.errorResult
import com.jonnyzzz.mcpSteroid.mcp.get
import com.jonnyzzz.mcpSteroid.mcp.param
import com.jonnyzzz.mcpSteroid.mcp.required
import com.jonnyzzz.mcpSteroid.mcp.string
import com.jonnyzzz.mcpSteroid.prompts.generated.openProject.ManagingBackendsPromptArticle
import com.jonnyzzz.mcpSteroid.prompts.generated.skill.ExecuteCodeGradlePromptArticle
import com.jonnyzzz.mcpSteroid.prompts.generated.skill.ExecuteCodeMavenPromptArticle
import com.jonnyzzz.mcpSteroid.thisLogger
import java.nio.file.Files
import java.nio.file.Path
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable


/**
 * Handler for the steroid_open_project MCP tool.
 *
 * This tool initiates opening a project in IntelliJ. A devrig-managed backend cold start may
 * block until MCP is reachable; after forwarding the request, it does NOT wait for the project
 * to fully open. A frontend client can interact with dialogs that appear (such as the trust
 * project dialog) using screenshot/input tools.
 *
 * The tool can optionally trust the project path before opening, which allows skipping
 * the trust dialog.
 */
class OpenProjectToolSpec(
    val includeBackendName: Boolean = false,
    val handler: () -> OpenProjectToolHandler,
) : McpToolBase() {
    private val logger = thisLogger()

    override val name = "steroid_open_project"
    override val description: String = buildString {
        append(BASE_DESCRIPTION)
        if (includeBackendName) append("\n\n").append(BACKEND_NAME_DESCRIPTION)
    }
    override val cliSynopsis = "open a project in the IDE"

    val projectPath = InputSchemaElement.param("project_path")
        .description("Absolute path to the project directory to open.")
        .cliSynopsis("absolute path to the project directory to open")
        .cliMissingHint(
            "missing --project_path. Pass an absolute directory path. Example:\n" +
                "  devrig open_project --project_path=/work/app --task_id=t1 --reason=\"open the project\""
        )
        .string()
        .required()
        .registerToSchema()

    val taskId = CommonToolParams.taskId().registerToSchema()

    val reason = CommonToolParams.reason().registerToSchema()

    val trustProject = InputSchemaElement.param("trust_project")
        .description("If true, trust the project path before opening (skips trust dialog). Default: true")
        .cliSynopsis("skip the trust-project dialog (default: true)")
        .boolean()
        .registerToSchema()

    // Devrig-only and OPTIONAL: when omitted with a single candidate the handler picks it automatically.
    // Registered/advertised only when includeBackendName is true.
    val backendName = if (includeBackendName) {
        InputSchemaElement.param("backend_name")
            .description("Omit to auto-select. If several IDEs match, retry with a returned ID for the same repository.")
            .cliSynopsis("backend id from `devrig backend --json` to target")
            .string()
            .registerToSchema()
    } else null

    // Not a tool input: the tool returns as soon as opening starts, and the CLI itself polls
    // list_projects afterwards until the project has an addressable route. Declared unconditionally — unlike
    // backend_name, this changes nothing on the MCP wire, so it needs no per-surface gate.
    override val cliExtraOptions = listOf(
        CliExtraOption(
            name = "wait",
            type = CliOptionType.BOOLEAN,
            synopsis = "wait up to 300s for list_projects to return the project route",
        ),
    )

    override suspend fun call(context: ToolCallContext): ToolCallResult {
        val projectPathStr = context[projectPath]
        val taskIdValue = context[taskId]
        val reasonValue = context[reason]
        val trustProject = context[trustProject] ?: true
        val backendNameValue = backendName?.let { context[it] }

        val requestedProjectPath = try {
            Path.of(projectPathStr).toAbsolutePath().normalize()
        } catch (e: Exception) {
            logger.warn("Invalid project path: $projectPathStr", e)
            return ToolCallResult.errorResult("Invalid project path: $projectPathStr - ${e.message}")
        }

        // Validate that the path exists
        if (!Files.isDirectory(requestedProjectPath)) {
            return ToolCallResult.errorResult("Project path is not a directory: $requestedProjectPath")
        }

        val projectPath = try {
            withContext(Dispatchers.IO) {
                requestedProjectPath.toRealPath()
            }
        } catch (e: Exception) {
            logger.warn("Failed to resolve project path: $requestedProjectPath", e)
            return ToolCallResult.errorResult("Failed to resolve project path: $requestedProjectPath - ${e.message}")
        }

        return handler().handleOpenProject(
            OpenProjectParams(
                projectPath = projectPath.toString(),
                taskId = taskIdValue,
                reason = reasonValue,
                trustProject = trustProject,
                backendName = backendNameValue,
            ),
            context.mcpProgressReporter,
        )
    }

    private companion object {
        val BASE_DESCRIPTION = """Open a project asynchronously. Only trust approved paths (trust_project defaults to true).
Poll steroid_list_projects for the path and its project_name. Check dialogs via steroid_list_windows if a UI exists.
Remote Development needs no frontend. For first Maven or Gradle imports, fetch ${ExecuteCodeMavenPromptArticle().uri}
or ${ExecuteCodeGradlePromptArticle().uri}, trigger and await configuration (Maven uses Observation.awaitConfiguration),
then query indexes in smartReadAction."""

        val BACKEND_NAME_DESCRIPTION = """With one installed backend this tool starts it automatically and waits for MCP.
Without one, devrig backend download --json lists the latest stable versions. Get approval before installing.
See ${ManagingBackendsPromptArticle().uri}."""
    }
}

@Serializable
data class OpenProjectParams(
    val projectPath: String,
    val taskId: String,
    val reason: String,
    val trustProject: Boolean,
    /**
     * Optional devrig-only routing hint: the stable backend id — the `backend_name` from
     * steroid_list_projects (each project's `backend_name`, and each `backends[]` entry's `backend_name`;
     * also shown by `devrig backend --json`) — that should receive this open request. Null/absent
     * everywhere except a devrig connection. Ignored (logged) by the in-IDE plugin.
     */
    val backendName: String? = null,
)

interface OpenProjectToolHandler {
    suspend fun handleOpenProject(
        openProjectParams: OpenProjectParams,
        callProgress: McpProgressReporter,
    ): ToolCallResult
}

val OPEN_PROJECT_VERIFICATION_WORKFLOW = """
    Project opening initiated. The process runs in the background.

    READINESS WORKFLOW:
    1. Poll steroid_list_projects every 2-3 seconds until the target path appears. Keep its opaque project_name
       and pass that routing key to project-scoped tools.
    2. A frontendless Remote Development backend has no frontend window to wait for or screenshot. The project
       listing is the routing signal; continue without steroid_list_windows.
    3. If a frontend window exists, steroid_list_windows is an additional signal.
       While polling, when modalDialogShowing is true, use steroid_take_screenshot and steroid_input to handle that dialog.
       After handling any modal, keep polling until the project appears, indexingInProgress is false, and
       projectInitialized is true.
    4. Project listing and window flags prove IDE reachability, not Maven/Gradle build-model readiness. On a first
       Maven/Gradle open, fetch ${ExecuteCodeMavenPromptArticle().uri} or
       ${ExecuteCodeGradlePromptArticle().uri}, trigger and await configuration exactly as that recipe shows
       (the Maven recipe uses Observation.awaitConfiguration(project)), then run indexed queries in smartReadAction.
""".trimIndent()
