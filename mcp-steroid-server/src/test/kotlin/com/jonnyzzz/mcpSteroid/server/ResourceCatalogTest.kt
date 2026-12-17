package com.jonnyzzz.mcpSteroid.server

import com.jonnyzzz.mcpSteroid.prompts.PromptsContext
import com.jonnyzzz.mcpSteroid.prompts.generated.ResourcesIndex
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test

class ResourceCatalogTest {
    private val idea = PromptsContext("IU", 263)
    private val catalog = "mcp-steroid://catalog"

    @Test
    @DisplayName("Catalog lists only groups with guides available to the host")
    fun groups() {
        for (context in listOf(idea, PromptsContext("RD", 263), PromptsContext("CL", 262))) {
            val expected = ResourcesIndex().roots.filterValues { index ->
                index.articles.values.any { it.filter.matches(context) }
            }.keys.map { "$catalog/${it.ifEmpty { "root" }}" }.sorted()
            val actual = entries(readResourceCatalog(catalog, context)!!)
            assertEquals(expected, actual)
        }
    }

    @Test
    @DisplayName("Pages contain sorted eligible guide URIs and preserve continuation")
    fun pages() {
        val expected = ResourcesIndex().roots.getValue("ide").articles.values
            .filter { it.filter.matches(idea) }.map { it.uri }.sorted()
        assertTrue(expected.size > 20)
        val first = readResourceCatalog("$catalog/ide", idea)!!
        val second = readResourceCatalog("$catalog/ide?page=2", idea)!!
        assertEquals(20, entries(first).size)
        assertTrue(first.contains("Next: $catalog/ide?page=2"))
        val found = (entries(first) + entries(second)).map { it.substringBefore(" — ") }
        assertEquals(expected, found)
        assertTrue(found.all { resolveResourceArticle(it, idea) != null })
        assertTrue(second.contains("Next: none"))
        assertFalse(first.contains("```"))
    }

    @Test
    @DisplayName("Search treats special characters literally and reports empty results")
    fun literalSearch() {
        val hierarchy = readResourceCatalog("$catalog/ide?q=hierarchy&page=1", idea)!!
        assertTrue(entries(hierarchy).any { it.contains("hierarchy", ignoreCase = true) })
        val empty = readResourceCatalog("$catalog/ide?q=%2E%2A", idea)!!
        assertTrue(entries(empty).isEmpty())
        assertTrue(empty.contains("returned: 0; total: 0"))
        assertTrue(empty.contains("Next: none"))
        assertNotNull(readResourceCatalog("$catalog?q=hierarchy", idea))
    }

    @Test
    @DisplayName("Hierarchy guides available to IDEA stay out of an unsupported host's search")
    fun hostFiltering() {
        val uri = "mcp-steroid://ide/type-hierarchy"
        val query = "$catalog?q=TYPE-HIERARCHY"
        assertTrue(readResourceCatalog(query, idea)!!.contains(uri))
        assertFalse(readResourceCatalog(query, PromptsContext("RD", 263))!!.contains(uri))
        assertNull(resolveResourceArticle(uri, PromptsContext("RD", 263)))
    }

    @Test
    @DisplayName("Visual explanation recipes are specific to IDEA 263 in both discovery and direct fetch")
    fun explanationAvailability() {
        for (host in listOf(idea, PromptsContext("IU", 262), PromptsContext("RD", 263), PromptsContext("IU", 264))) {
            val result = readResourceCatalog("$catalog?q=explain-", host)!!
            for (id in listOf("explain-editor-selection", "explain-diff-change")) {
                val uri = "mcp-steroid://ide/$id"
                assertEquals(host == idea, result.contains(uri))
                assertEquals(host == idea, resolveResourceArticle(uri, host) != null)
            }
        }
    }

    @Test
    @DisplayName("Search encodes the continuation and bounds each summary even for a common query")
    fun filteredPages() {
        val first = readResourceCatalog("$catalog?q=mcp%2Dsteroid", idea)!!
        val next = first.lines().last().removePrefix("Next: ")
        assertEquals("$catalog?q=mcp-steroid&page=2", next)
        val rows = entries(first)
        assertEquals(20, rows.size)
        assertTrue(rows.all { it.substringAfter(" — ").length <= 160 })
        val second = entries(readResourceCatalog(next, idea)!!)
        assertTrue(second.isNotEmpty())
        assertTrue(rows.last() < second.first())
    }

    @Test
    @DisplayName("Invalid and unsupported catalog requests are rejected")
    fun malformed() {
        for (suffix in listOf("/missing", "/ide/extra", "/ide#x", "/ide?x=1", "/ide?q=", "/ide?page=0",
            "/ide?page=-1", "/ide?page=2147483648", "/ide?page=1&page=2", "/ide?q=%", "/ide?q=%FF",
            "?q=%0D", "?q=a&q=b", "?page=01", "?q=" + "a".repeat(201), "?q=" + "b".repeat(2048))) {
            assertNull(readResourceCatalog(catalog + suffix, idea), suffix)
        }
        assertEquals(emptyList<String>(), entries(readResourceCatalog("$catalog/ide?page=999", idea)!!))
    }

    private fun entries(text: String): List<String> = text.lines().filter { it.startsWith("- ") }.map { it.removePrefix("- ") }
}
