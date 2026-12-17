package com.jonnyzzz.mcpSteroid.server

import com.jonnyzzz.mcpSteroid.mcp.ContentItem
import com.jonnyzzz.mcpSteroid.mcp.InputSchemaElement
import com.jonnyzzz.mcpSteroid.mcp.McpToolBase
import com.jonnyzzz.mcpSteroid.mcp.ToolCallContext
import com.jonnyzzz.mcpSteroid.mcp.ToolCallResult
import com.jonnyzzz.mcpSteroid.mcp.cliMissingHint
import com.jonnyzzz.mcpSteroid.mcp.cliPositional
import com.jonnyzzz.mcpSteroid.mcp.cliSynopsis
import com.jonnyzzz.mcpSteroid.mcp.description
import com.jonnyzzz.mcpSteroid.mcp.get
import com.jonnyzzz.mcpSteroid.mcp.param
import com.jonnyzzz.mcpSteroid.mcp.required
import com.jonnyzzz.mcpSteroid.mcp.string
import com.jonnyzzz.mcpSteroid.prompts.generated.ResourcesIndex.Companion.CATALOG_URI
import com.jonnyzzz.mcpSteroid.prompts.generated.ide.TypeHierarchyPromptArticle

/** Fetches an available catalog page or the full Markdown guide for an existing URI. */
class FetchResourceToolHandler(
    private val handler: () -> PromptsContextHandler,
) : McpToolBase() {
    override val name = "steroid_fetch_resource"
    override val description = "Browse $CATALOG_URI or fetch a guide. Filter a group with ?q=term&page=1. " +
        "In IDEA and Android Studio, Find every direct + transitive subtype / implementor via ${TypeHierarchyPromptArticle().uri}. " +
        "Review recipes before running them."
    override val cliSynopsis = "fetch a mcp-steroid:// guide by URI"
    override val cliAliases = listOf("prompt")

    val uri = InputSchemaElement.param("uri")
        .description("Group, search or guide URI from $CATALOG_URI")
        .cliSynopsis("mcp-steroid:// resource URI to fetch")
        .cliMissingHint("missing uri. Example:\n  devrig prompt $CATALOG_URI")
        .cliPositional()
        .string()
        .required()
        .registerToSchema()

    val projectName = CommonToolParams.projectName().registerToSchema()

    override suspend fun call(context: ToolCallContext): ToolCallResult {
        val requested = context[uri]
        val promptsContext = handler().buildPromptsContext(context[projectName])
        if (isCatalogUri(requested)) {
            val page = readResourceCatalog(requested, promptsContext)
                ?: return ToolCallResult(listOf(ContentItem.Text(text = "ERROR: Invalid or unsupported catalog URI")), isError = true)
            return ToolCallResult(listOf(ContentItem.Text(text = page)))
        }
        val article = resolveResourceArticle(requested, promptsContext)
            ?: return ToolCallResult(listOf(ContentItem.Text(text = "ERROR: Resource not found")), isError = true)
        return ToolCallResult(listOf(ContentItem.Text(text = article.readPayload(promptsContext))))
    }
}
