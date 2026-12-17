IDE: Call Hierarchy (Find Callers)

Find references and enclosing callers at a source position. Stop after the first page and identify truncated results.

Finding callers is platform-level: resolve the PSI element at a position, then walk
`ReferencesSearch.search(element)` — it is language-agnostic and returns the references for
Java, Kotlin, Python, Go, JavaScript, and any other language whose PSI the IDE frontend owns.
The enclosing-declaration lookup uses `PsiNameIdentifierOwner`, which every language's named
declarations implement.

```kotlin
import com.intellij.psi.search.searches.ReferencesSearch
import com.intellij.psi.util.PsiTreeUtil

// Configuration - modify these for your use case
val filePath = "/path/to/your/File.kt" // TODO: Set your file path
val line = 10     // TODO: 1-based line number
val column = 15   // TODO: 1-based column number
val maxResults = 20


val result = readAction {
    require(maxResults in 1..100)
    if (com.intellij.openapi.project.DumbService.isDumb(project)) {
        return@readAction "Indexing. Try again when smart mode is available."
    }
    val virtualFile = findFile(filePath)
        ?: return@readAction "File not found: $filePath"
    val psiFile = PsiManager.getInstance(project).findFile(virtualFile)
        ?: return@readAction "Cannot parse file: $filePath"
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
    val element = psiFile.findElementAt(offset)
        ?: return@readAction "No element at position ($line:$column)"

    // Position on a *usage*: resolve the reference to its declaration.
    // Position on the *declaration* itself: take the enclosing named declaration.
    val reference = psiFile.findReferenceAt(offset)
    val target = if (reference != null) {
        reference.resolve() ?: return@readAction "Unresolved reference at ($line:$column)"
    } else {
        PsiTreeUtil.getParentOfType(element, PsiNameIdentifierOwner::class.java, false)
            ?.takeIf { it.nameIdentifier?.textRange?.contains(offset) == true }
            ?: return@readAction "No declaration or reference at position ($line:$column)"
    }

    val targetDocument = target.containingFile?.let { PsiDocumentManager.getInstance(project).getDocument(it) }
    if (targetDocument != null && (FileDocumentManager.getInstance().isDocumentUnsaved(targetDocument) ||
            !PsiDocumentManager.getInstance(project).isCommitted(targetDocument))) {
        return@readAction "Definition document changed. Request a saved snapshot."
    }

    val targetName = (target as? PsiNamedElement)?.name ?: "<unnamed>"
    val refs = mutableListOf<com.intellij.psi.PsiReference>()
    val complete = ReferencesSearch.search(target, projectScope()).forEach(com.intellij.util.Processor { ref ->
        if (refs.size == maxResults) {
            false
        } else {
            refs.add(ref)
            true
        }
    })
    if (refs.isEmpty()) {
        "No callers found for $targetName"
    } else {
        buildString {
            appendLine("Callers of $targetName (${refs.size}):")
            appendLine()
            refs.forEachIndexed { index, ref ->
                val refElement = ref.element
                val refFile = refElement.containingFile?.virtualFile?.path ?: "unknown"
                val refDocument = refElement.containingFile?.let {
                    FileDocumentManager.getInstance().getDocument(it.virtualFile)
                }
                if (refDocument != null && (FileDocumentManager.getInstance().isDocumentUnsaved(refDocument) ||
                        !PsiDocumentManager.getInstance(project).isCommitted(refDocument))) {
                    return@readAction "Caller document changed. Request a saved snapshot."
                }
                val refLine = refDocument?.getLineNumber(refElement.textOffset)?.plus(1) ?: -1
                val caller = PsiTreeUtil.getParentOfType(refElement, PsiNameIdentifierOwner::class.java, true)
                val callerName = caller?.name ?: "<top level>"

                appendLine("${index + 1}. $callerName - $refFile:$refLine")
            }
            if (!complete) {
                appendLine("Truncated after $maxResults references")
            }
        }
    }
}

println(result)
```

Caveats:

- `ReferencesSearch` returns **all** references, not only calls — imports, method references,
  and doc links are included. Filter by inspecting `ref.element.parent` if the task needs
  strict call sites only.
- It searches references to the *exact* element. For Java/Kotlin methods, IDEA's
  method-semantics-aware variant below additionally understands the override hierarchy
  and signatures.
- Rider caveat: C# PSI lives in the out-of-process ReSharper backend and is not reachable from
  `steroid_execute_code`; this recipe covers IDE-frontend languages only.

###_IF_IDE[AI,IC,IU]_###
# IDEA: method-aware variant for Java methods

`MethodReferencesSearch` (Java plugin) is what IDEA's own Find Usages uses for methods: it
understands Java method semantics — overriding hierarchy, constructors, property accessors.
The third argument is `strictSignatureSearch` (`true` = this exact signature only):

```kotlin[AI,IC,IU]
import com.intellij.psi.search.searches.MethodReferencesSearch
import com.intellij.psi.util.PsiTreeUtil

// Configuration - modify these for your use case
val filePath = "/path/to/your/File.java" // TODO: Set your file path
val line = 10     // TODO: 1-based line number
val column = 15   // TODO: 1-based column number
val maxResults = 20


val result = readAction {
    require(maxResults in 1..100)
    if (com.intellij.openapi.project.DumbService.isDumb(project)) {
        return@readAction "Indexing. Try again when smart mode is available."
    }
    val virtualFile = findFile(filePath)
        ?: return@readAction "File not found: $filePath"
    val psiFile = PsiManager.getInstance(project).findFile(virtualFile)
        ?: return@readAction "Cannot parse file: $filePath"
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
    val element = psiFile.findElementAt(offset)
        ?: return@readAction "No element at position ($line:$column)"

    val reference = psiFile.findReferenceAt(offset)
    val method = if (reference != null) {
        val target = reference.resolve() ?: return@readAction "Unresolved reference at ($line:$column)"
        target as? PsiMethod ?: return@readAction "Not a method at ($line:$column)"
    } else {
        PsiTreeUtil.getParentOfType(element, PsiMethod::class.java, false)
            ?.takeIf { it.nameIdentifier?.textRange?.contains(offset) == true }
            ?: return@readAction "No method found at position ($line:$column)"
    }

    val targetDocument = method.containingFile?.let { PsiDocumentManager.getInstance(project).getDocument(it) }
    if (targetDocument != null && (FileDocumentManager.getInstance().isDocumentUnsaved(targetDocument) ||
            !PsiDocumentManager.getInstance(project).isCommitted(targetDocument))) {
        return@readAction "Definition document changed. Request a saved snapshot."
    }

    val refs = mutableListOf<com.intellij.psi.PsiReference>()
    val complete = MethodReferencesSearch.search(method, projectScope(), true).forEach(com.intellij.util.Processor { ref ->
        if (refs.size == maxResults) {
            false
        } else {
            refs.add(ref)
            true
        }
    })
    if (refs.isEmpty()) {
        "No callers found for ${method.name}"
    } else {
        buildString {
            appendLine("Callers of ${method.name} (${refs.size}):")
            appendLine()
            refs.forEachIndexed { index, ref ->
                val refElement = ref.element
                val refFile = refElement.containingFile?.virtualFile?.path ?: "unknown"
                val refDocument = refElement.containingFile?.let {
                    FileDocumentManager.getInstance().getDocument(it.virtualFile)
                }
                if (refDocument != null && (FileDocumentManager.getInstance().isDocumentUnsaved(refDocument) ||
                        !PsiDocumentManager.getInstance(project).isCommitted(refDocument))) {
                    return@readAction "Caller document changed. Request a saved snapshot."
                }
                val refLine = refDocument?.getLineNumber(refElement.textOffset)?.plus(1) ?: -1
                val caller = PsiTreeUtil.getParentOfType(refElement, PsiMethod::class.java, false)
                val callerName = caller?.name ?: "<init>"

                appendLine("${index + 1}. $callerName - $refFile:$refLine")
            }
            if (!complete) {
                appendLine("Truncated after $maxResults references")
            }
        }
    }
}

println(result)
```
###_END_IF_###

# See also

- [Find References](mcp-steroid://lsp/find-references) - Find all usages of a symbol
- [Go to Definition](mcp-steroid://lsp/go-to-definition) - Navigate to symbol definition
- [Document Symbols](mcp-steroid://lsp/document-symbols) - List symbols in a document
- [Code Action](mcp-steroid://lsp/code-action) - Quick fixes and refactorings
- [Workspace Symbol](mcp-steroid://lsp/workspace-symbol) - Search symbols across workspace
- [IntelliJ API Power User Guide](mcp-steroid://prompt/skill) - Core API patterns
