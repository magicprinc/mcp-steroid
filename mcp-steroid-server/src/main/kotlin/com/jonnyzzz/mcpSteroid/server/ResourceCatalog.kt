package com.jonnyzzz.mcpSteroid.server

import com.jonnyzzz.mcpSteroid.prompts.PromptsContext
import com.jonnyzzz.mcpSteroid.prompts.generated.ResourcesIndex
import java.net.URI
import java.net.URLDecoder
import java.net.URLEncoder
import java.nio.charset.StandardCharsets.UTF_8

private const val CATALOG = ResourcesIndex.CATALOG_URI
private const val PAGE_SIZE = 20
private const val SUMMARY_LIMIT = 160

internal fun isCatalogUri(uri: String): Boolean =
    uri == CATALOG || uri.startsWith("$CATALOG/") || uri.startsWith("$CATALOG?") || uri.startsWith("$CATALOG#")

/** Returns null for a malformed or unsupported catalog request. */
internal fun readResourceCatalog(input: String, context: PromptsContext): String? {
    val request = parseCatalogRequest(input) ?: return null
    val roots = ResourcesIndex().roots
    val eligible = roots.mapValues { (_, index) -> index.articles.values.filter { it.filter.matches(context) } }
        .filterValues { it.isNotEmpty() }
    val group = request.group?.let { if (it == "root") "" else it }
    if (group != null && group !in eligible) {
        return null
    }
    if (group == null && request.query == null) {
        val groups = eligible.keys.map { if (it.isEmpty()) "root" else it }.sorted()
        return formatPage(groups.map { "$CATALOG/$it" }, request, "Groups")
    }
    val articles = if (group == null) eligible.values.flatten() else eligible.getValue(group)
    val entries = articles.mapNotNull { article ->
        val description = article.description.readPrompt()
        val query = request.query
        if (query != null && !article.uri.contains(query, true) && !description.contains(query, true) &&
            !article.title.readPrompt().contains(query, true)) {
            return@mapNotNull null
        }
        val text = description.replace(WHITESPACE, " ").trim()
        val summary = if (text.length > SUMMARY_LIMIT) text.take(SUMMARY_LIMIT - 1).trimEnd { it.isHighSurrogate() } + "…" else text
        "${article.uri} — $summary"
    }.sorted()
    return formatPage(entries, request, "Guides")
}

private val WHITESPACE = Regex("\\s+")

private data class CatalogRequest(val group: String?, val query: String?, val page: Int)

private fun parseCatalogRequest(input: String): CatalogRequest? {
    if (input.length > 2048) {
        return null
    }
    val uri = try {
        URI(input)
    } catch (_: java.net.URISyntaxException) {
        return null
    }
    if (uri.scheme != "mcp-steroid" || uri.rawAuthority != "catalog" || uri.rawFragment != null) {
        return null
    }
    val group = when {
        uri.rawPath.isEmpty() -> null
        uri.rawPath.matches(Regex("/[a-zA-Z0-9-]+")) -> uri.rawPath.substring(1)
        else -> return null
    }
    val params = mutableMapOf<String, String>()
    for (pair in uri.rawQuery?.split('&').orEmpty()) {
        val key = pair.substringBefore('=')
        if ('=' !in pair || key !in setOf("q", "page") || key in params) {
            return null
        }
        val value = URLDecoder.decode(pair.substringAfter('='), UTF_8)
        if ('\uFFFD' in value || value.any { it.isISOControl() }) {
            return null
        }
        params[key] = value
    }
    val query = params["q"]
    if (query != null && (query.isBlank() || query.length > 200)) {
        return null
    }
    val page = params["page"] ?: "1"
    if (!page.matches(Regex("[1-9][0-9]*"))) {
        return null
    }
    return CatalogRequest(group, query, page.toIntOrNull() ?: return null)
}

private fun formatPage(entries: List<String>, request: CatalogRequest, heading: String): String {
    val start = (request.page.toLong() - 1) * PAGE_SIZE
    val page = if (start >= entries.size) emptyList() else entries.drop(start.toInt()).take(PAGE_SIZE)
    return buildString {
        appendLine("$heading (page ${request.page})")
        appendLine("Review recipes before running them. Some change your project.")
        appendLine("Page size: $PAGE_SIZE; returned: ${page.size}; total: ${entries.size}")
        if (heading == "Guides") {
            appendLine("Summaries up to $SUMMARY_LIMIT characters. Fetch a URI for details.")
        }
        page.forEach { appendLine("- $it") }
        if (start + PAGE_SIZE < entries.size) {
            val path = request.group?.let { "/$it" } ?: ""
            val query = request.query?.let { "q=${URLEncoder.encode(it, UTF_8)}&" } ?: ""
            appendLine("Next: $CATALOG$path?${query}page=${request.page + 1}")
        } else {
            appendLine("Next: none")
        }
    }.trimEnd()
}
