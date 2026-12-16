/* Copyright 2025-2026 Eugene Petrenko (mcp@jonnyzzz.com); Copyright 2025-2026 JetBrains. Use of this source code is governed by the Apache 2.0 license. */
package com.jonnyzzz.mcpSteroid.storage

import com.intellij.openapi.util.registry.Registry
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import com.jonnyzzz.mcpSteroid.server.IdeaDescriptionWriter
import java.nio.file.Files
import java.nio.file.Path

class MarkerFilePreferenceTest : BasePlatformTestCase() {
    fun testDefaultPreservesExistingMarkerAndOptInWritesIt() {
        val ideaDir = Path.of(requireNotNull(project.basePath), ".idea")
        Files.createDirectories(ideaDir)
        val marker = ideaDir.resolve("mcp-steroid.md")
        assertFalse("Test marker must not already exist", Files.exists(marker))
        try {
            Files.writeString(marker, "existing content")
            val writer = IdeaDescriptionWriter()
            assertFalse(Registry.`is`("mcp.steroid.idea.description.enabled", false))
            writer.writeDescriptionFile(project, "http://127.0.0.1:1234")
            assertEquals("existing content", Files.readString(marker))
            Registry.get("mcp.steroid.idea.description.enabled").setValue(true, testRootDisposable)
            writer.writeDescriptionFile(project, "http://127.0.0.1:1234")
            assertTrue(Files.readString(marker).contains("http://127.0.0.1:1234"))
            Registry.get("mcp.steroid.idea.description.enabled").setValue(false, testRootDisposable)
            Files.writeString(marker, "explicit opt-out")
            writer.writeDescriptionFile(project, "http://127.0.0.1:1234")
            assertEquals("explicit opt-out", Files.readString(marker))
        } finally {
            Files.deleteIfExists(marker)
        }
    }
}
