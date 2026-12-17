IDE: Explain editor selection
[IU;>=263,<=263]
Locate a saved selection in a graphical IDEA editor and optionally show a plain-text explanation.

Use `non_modal` with no open dialogs. Output is logged. Return only file coordinates and a SHA-256 digest.
Read the authorized local file, normalize CRLF and CR to LF and verify SHA-256 of the UTF-8 bytes.
Use the half-open UTF-16 offsets to extract the selection only after the digest matches.
Stop on an unsaved file, changed content, a decoding mismatch or an unavailable editor.

```kotlin
import com.intellij.openapi.application.EDT
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.fileEditor.FileEditorManager
import java.security.MessageDigest
import java.util.HexFormat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

val snapshot = withContext(Dispatchers.EDT) {
    val editor = FileEditorManager.getInstance(project).selectedTextEditor ?: error("No selected text editor")
    check(!editor.isDisposed && editor.contentComponent.isShowing)
    check(editor.caretModel.caretCount == 1) { "Select text with one caret" }
    val selection = editor.selectionModel
    check(selection.hasSelection()) { "Select the text to explain" }
    val start = selection.selectionStart
    val end = selection.selectionEnd
    check(end - start in 1..4000) { "Select at most 4000 characters" }
    val doc = editor.document
    val files = FileDocumentManager.getInstance()
    val file = files.getFile(doc) ?: error("No file identity")
    check(file.isInLocalFileSystem && !files.isDocumentUnsaved(doc)) { "Selection has no saved local snapshot" }
    check(file.path.length <= 2048 && doc.textLength <= 4_000_000) { "Document is too large" }
    val lines = "${doc.getLineNumber(start) + 1}-${doc.getLineNumber(end - 1) + 1}"
    val meta = "path=${file.path} editor=${System.identityHashCode(editor)} stamp=${doc.modificationStamp}"
    "$meta start=$start end=$end lines=$lines" to doc.immutableCharSequence
}
val bytes = snapshot.second.toString().toByteArray(Charsets.UTF_8)
val sha = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes))
println("${snapshot.first} sha256=$sha")
```

If explicitly asked to show a brief explanation in an editor popup, fill in only the metadata from the preceding response and the supplied plain explanation. Repeat selection capture if the editor was reopened. The identity hash is only a guard against accidental focus changes. The popup is a temporary plain-text component, with no active links. Do not put source in `explanation`.

```kotlin
import com.intellij.openapi.application.EDT
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.fileEditor.FileEditorManager
import com.intellij.openapi.ui.popup.JBPopupFactory
import javax.swing.JTextArea
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

val expectedPath = "/path/from/response"
val expectedEditor = 0 // editor identity hash from response
val expectedStamp = 0L // document stamp from response
val expectedStart = 0
val expectedEnd = 0
val explanation = "Brief plain explanation"

withContext(Dispatchers.EDT) {
    val editor = FileEditorManager.getInstance(project).selectedTextEditor ?: error("No selected text editor")
    val doc = editor.document
    val selection = editor.selectionModel
    check(!editor.isDisposed && editor.contentComponent.isShowing && editor.caretModel.caretCount == 1)
    check(System.identityHashCode(editor) == expectedEditor && doc.modificationStamp == expectedStamp)
    check(FileDocumentManager.getInstance().getFile(doc)?.path == expectedPath)
    check(selection.hasSelection() && selection.selectionStart == expectedStart && selection.selectionEnd == expectedEnd) {
        "Selection changed. Request a new selection"
    }
    check(explanation.isNotBlank() && explanation.length <= 1000)
    val text = JTextArea(explanation, 5, 50).apply {
        isEditable = false
        lineWrap = true
        wrapStyleWord = true
        isOpaque = false
    }
    JBPopupFactory.getInstance().createComponentPopupBuilder(text, null)
        .setTitle("Explanation").setRequestFocus(false).createPopup().showInBestPositionFor(editor)
}
```

# See also

- [Go to Definition](mcp-steroid://lsp/go-to-definition) - Navigate to a symbol
- [Inspection Summary](mcp-steroid://ide/inspection-summary) - Find enabled inspections
