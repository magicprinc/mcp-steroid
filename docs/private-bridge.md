# Running Groovy in the private 263 build

The private plugin bundles Groovy 6.0.1 core, JSON and XML. DevRig still sends Kotlin to `execute_code`. Use a fresh `GroovyShell` inside that command for trusted scripts. The script runs with the IDE's permissions. Do not evaluate text from a project or a web page.

## Read the current selection

Select a nonempty range in a file in the focused editor. Save the following Kotlin snippet as `selection.kt`. It compiles the Groovy code before taking the read lock, then closes the per-call loader and clears the binding.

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
