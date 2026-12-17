LSP: textDocument/definition - Go to Definition

This example demonstrates how to find the definition of a symbol

```kotlin
import com.intellij.psi.util.PsiTreeUtil

// Configuration - modify these for your use case
val filePath = "/path/to/your/File.kt"  // TODO: Set your file path
val line = 10      // TODO: 1-based line number
val column = 15    // TODO: 1-based column number


val result = readAction {
    if (com.intellij.openapi.project.DumbService.isDumb(project)) {
        return@readAction "Indexing. Try again when smart mode is available."
    }
    // Find the virtual file
    val virtualFile = findFile(filePath)
        ?: return@readAction "File not found: $filePath"

    // Get PSI file
    val psiFile = PsiManager.getInstance(project).findFile(virtualFile)
        ?: return@readAction "Cannot parse file: $filePath"

    // Get document to convert line/column to offset
    val document = FileDocumentManager.getInstance().getDocument(virtualFile)
        ?: return@readAction "Cannot get document for: $filePath"

    if (FileDocumentManager.getInstance().isDocumentUnsaved(document) ||
        !PsiDocumentManager.getInstance(project).isCommitted(document)) {
        return@readAction "Document changed. Wait for PSI or ask the user to save."
    }
    if (line !in 1..document.lineCount || column < 1 ||
        column > document.getLineEndOffset(line - 1) - document.getLineStartOffset(line - 1)) {
        return@readAction "Invalid position ($line:$column)"
    }
    val offset = document.getLineStartOffset(line - 1) + (column - 1)

    // Find element at position
    val element = psiFile.findElementAt(offset)
        ?: return@readAction "No element at position ($line:$column)"

    // A qualified call can also contain punctuation and comments outside the symbol.
    val reference = psiFile.findReferenceAt(offset)
    val resolved = reference?.resolve()

    if (resolved != null) {
        // Found via reference resolution
        val defFile = resolved.containingFile?.virtualFile?.path ?: "unknown"
        val defDocument = resolved.containingFile?.let {
            PsiDocumentManager.getInstance(project).getDocument(it)
        }
        if (defDocument != null && (FileDocumentManager.getInstance().isDocumentUnsaved(defDocument) ||
                !PsiDocumentManager.getInstance(project).isCommitted(defDocument))) {
            return@readAction "Definition document changed. Request a saved snapshot."
        }
        val defOffset = resolved.textOffset
        val defLine = defDocument?.getLineNumber(defOffset)?.plus(1) ?: -1
        val defCol = defDocument?.let { defOffset - it.getLineStartOffset(defLine - 1) + 1 } ?: -1

        val name = (resolved as? PsiNamedElement)?.name ?: "<unnamed>"
        """
        |Definition found:
        |  Symbol: $name
        |  File: $defFile
        |  Position: $defLine:$defCol
        |  Element type: ${resolved.javaClass.simpleName}
        """.trimMargin()
    } else {
        // No reference, check if element itself is a declaration
        if (reference != null) {
            return@readAction "Unresolved reference at ($line:$column)"
        }
        val parent = PsiTreeUtil.getParentOfType(element, PsiNameIdentifierOwner::class.java, false)
        if (parent?.nameIdentifier?.textRange?.contains(offset) == true) {
            val name = parent.name
            """
            |Element is itself a declaration:
            |  Symbol: $name
            |  File: $filePath
            |  Position: $line:$column
            |  Element type: ${parent.javaClass.simpleName}
            """.trimMargin()
        } else {
            "No definition found at ($line:$column)"
        }
    }
}

println(result)
```

# See also

IDE power operations:
- [Call Hierarchy](mcp-steroid://ide/call-hierarchy) - Find method callers
- [Hierarchy Search](mcp-steroid://ide/hierarchy-search) - Find class inheritors

Overview resources:
- [IntelliJ API Power User Guide](mcp-steroid://prompt/skill) - Core API patterns
