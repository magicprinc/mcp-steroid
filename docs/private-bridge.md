# Private bridge for IntelliJ Platform 263

## Find one guide

Use the existing `steroid_fetch_resource` tool. Start with `mcp-steroid://catalog`.
Choose a group or search directly, for example `mcp-steroid://catalog/ide?q=hierarchy`.
Follow the returned next-page URI or fetch one article URI. Each page contains up to 20 results.
Search is literal. Availability follows the selected product and version. Check the actual project,
installed plugins, smart mode and permissions before executing a recipe.

In a graphical IDEA 263 project, use `mcp-steroid://ide/explain-editor-selection` for saved code,
`mcp-steroid://ide/explain-diff-change` for the focused Git change and
`mcp-steroid://ide/explain-architecture` to trace a call through the project.
The first two return locations and hashes. Verify the saved file or both committed blobs locally.
Execution output is stored, so keep source and sensitive data out of the script and its output.

## Explain a Git change

Compare two local commits in the Git log. In the native two-sided text viewer, place one caret on
a changed line without selecting text. Choose **Explain Change from Local Review** in the editor
context menu. You can assign a shortcut in Keymap. Choose a local Markdown file outside the repository.
The choice lasts for that viewer. The popup shows plain text, including any Mermaid diagram source.
Related buttons open read-only snapshots at the first changed line on the new side, or the
first changed line on the old side for a deletion. No provider, external renderer or
speech service is contacted.

The viewer must identify both revisions of the same Git repository. The command needs local Git
on PATH with `--no-lazy-fetch` and `--attr-source`, and both objects already available. It ignores unverified, updating, one-sided and unified
views. An index can still account for added and deleted files and link to their available side.
Omitted counts text hunks without an index row. Binary files and changes that cannot be read from
the patch, including metadata-only changes, count separately. Only indexed blobs are decoded in full.
An invalid byte in an unchanged line of an unindexed file can therefore leave its hunk under Omitted.
Use a small review when possible. Limits include 2 MB of index bytes, 10,000 files or rows,
32 MB per Git response and four million UTF-16 code units per displayed document.

### Create an index

Use one UTF-8 Markdown file. Its first fenced `bridge-review-v1` block uses **literal tabs**.
Write the following lines without headers, replacing the placeholders. Use the actual absolute
repository root and full lowercase commit and blob IDs. The row ID uses letters, digits, underscores
or hyphens, begins with a letter or digit and has at most 64 characters.

```text
root	ABSOLUTE_ROOT
base	BASE_COMMIT
head	HEAD_COMMIT
change1	OLD_PATH	NEW_PATH	OLD_BLOB	NEW_BLOB	2,1	2,1	OLD_SHA256	NEW_SHA256	-	reviewed
```

Use one row per reviewed hunk from `git --no-lazy-fetch --no-replace-objects --attr-source=HEAD_ID diff --no-ext-diff --no-textconv --find-renames --inter-hunk-context=0 --ignore-submodules=none --submodule=short -U0 BASE_ID HEAD_ID --`.
Get blob IDs and paths with the same options and `--raw --no-abbrev -z` in place of `-U0`.
Use repository-relative paths with forward slashes. Each range is the Git start and count,
including zero counts. A missing count means one. Hash the entire strict UTF-8 blob after
normalizing CRLF to LF. Skip files with lone CR line endings. Use lowercase SHA-256 hex. A missing side has dashes for
path, blob and digest. The penultimate field contains comma-separated related IDs or a dash.
Omit unreviewed hunks. Add one section after the closing fence per ID, for example

```text
## review:change1
The caller now rejects incomplete input before scheduling a write.
```

Use line references, verified ticket URLs and plain text to distinguish observed effects from
assumptions. Only validated local IDs are navigable. A new commit needs a new review.

## Running Groovy

The private plugin bundles Groovy 6.0.1 core, JSON and XML. DevRig still sends Kotlin to `execute_code`. Use a fresh `GroovyShell` inside that command for trusted scripts. The script runs with the IDE's permissions. Do not evaluate text from a project or a web page.

### Read the current selection

This example prints selected text to the execution log. Use it only with non-sensitive fixtures. Select a nonempty range in a file in the focused editor. Save the following Kotlin snippet as `selection.kt`. It compiles the Groovy code before taking the read lock, then closes the per-call loader and clears the binding.

```kotlin
val bindings = groovy.lang.Binding(mapOf("project" to project).toMutableMap())
val shell = groovy.lang.GroovyShell(this::class.java.classLoader, bindings)
shell.classLoader.use {
    try {
        val script = shell.parse("""
            def e = com.intellij.openapi.fileEditor.FileEditorManager.getInstance(project).selectedTextEditor
            def s = e.selectionModel
            def d = e.document
            [file: e.virtualFile.name, text: s.selectedText, start: s.selectionStart, end: s.selectionEnd,
             first: d.getLineNumber(s.selectionStart) + 1, last: d.getLineNumber(s.selectionEnd - 1) + 1]
        """)
        printJson(readAction { script.run() })
    } finally {
        bindings.variables.clear()
    }
}
```

Run `devrig list_projects --json` and replace `PROJECT` with the exact `project_name` of the selected project.

```sh
devrig execute_code --project_name="PROJECT" --task_id=read-selection --reason="Read the current selection" --modal=non_modal --code-file=selection.kt --json
```

The result contains the file name, selected text, zero-based UTF-16 offsets with an exclusive end, and one-based first and last lines. The last line uses the last selected character. The probe only reads the editor. For this simple query, direct Kotlin is shorter.

## Local access

A local process can run code through `/mcp` without a credential when both socket addresses are loopback and the Host is `localhost` or `127.0.0.1`. An Origin header must use HTTP or HTTPS and one of those two hosts. Its port can differ. Keep the listener local and use this build only on a trusted machine. A Docker bridge is a separate connection requiring an explicitly allowed host and authentication. DevRig RPC always requires authentication.

Analytics, automatic creation of `.idea/mcp-steroid.md` and suppression of VCS confirmations default to off. Explicit preferences still apply.
