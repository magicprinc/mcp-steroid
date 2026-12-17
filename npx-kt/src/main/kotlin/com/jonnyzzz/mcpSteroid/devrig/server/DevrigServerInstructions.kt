/* Copyright 2025-2026 Eugene Petrenko (mcp@jonnyzzz.com); Copyright 2025-2026 JetBrains. Use of this source code is governed by the Apache 2.0 license. */
package com.jonnyzzz.mcpSteroid.devrig.server

import com.jonnyzzz.mcpSteroid.prompts.generated.ResourcesIndex.Companion.CATALOG_URI
import com.jonnyzzz.mcpSteroid.prompts.generated.skill.ExecuteCodeGradlePromptArticle
import com.jonnyzzz.mcpSteroid.prompts.generated.skill.ExecuteCodeMavenPromptArticle

/**
 * The `instructions` devrig returns from `initialize` (jonnyzzz/mcp-steroid#417).
 *
 * Why this text exists at all: agent harnesses increasingly *defer* MCP tools. Claude Code
 * indexes tool NAMES only and loads a schema on demand, so everything we say in a tool
 * description — including how to provision an IDE, which lives in `steroid_open_project`'s
 * `BACKEND_NAME_DESCRIPTION` — is unreachable until the agent has already guessed our tools
 * exist. A task-only prompt therefore never touches the IDE: it falls back to `find` + `cat`.
 * The `initialize` result is the one channel a deferring harness still puts in context
 * verbatim, so the capability statement belongs here.
 *
 * Keep it SHORT and navigational: it costs context on every session. State what the backend is,
 * name the tool prefix so the agent can search for it, and carry the clean-machine bootstrap facts
 * that are otherwise hidden behind deferred schemas and project-scoped articles. Depth stays in the
 * tool descriptions and the `mcp-steroid://` article corpus.
 */
val DEVRIG_MCP_SERVER_INSTRUCTIONS = """Use steroid_* tools for live IDE symbols, references, inspections, refactoring and debugging.
Load deferred schemas as needed. Call steroid_list_projects and use the matching path's opaque project_name.
Browse with steroid_fetch_resource at $CATALOG_URI or search $CATALOG_URI/ide?q=hierarchy.
Fetch one returned guide for examples. steroid_execute_code runs with IDE permissions. Review actions before execution.
The default smart_non_modal saves documents and closes dialogs. Use non_modal to avoid those side effects.

No IDE available? ~/.mcp-steroid/bin/devrig backend download --json lists the latest stable versions.
Only with approval, use devrig backend download idea-ultimate --version <version> for a compatible 2026.3 build.
Downloads are cached and resumable. steroid_open_project starts the sole installed backend automatically.
Only trust approved paths. Remote Development needs no frontend. Poll steroid_list_projects for the route.
For a first import fetch ${ExecuteCodeMavenPromptArticle().uri} or ${ExecuteCodeGradlePromptArticle().uri},
trigger and await project configuration before querying indexes in smartReadAction."""
