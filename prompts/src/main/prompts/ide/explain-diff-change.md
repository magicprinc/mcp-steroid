IDE: Explain an open diff change
[IU;>=263,<=263]
Locate one change in both panes of a graphical, two-revision Git diff in IDEA.

Use `non_modal` when no dialog is open. Focus one changed line in a native side-by-side Git comparison.
This returns coordinates only. Read each authorized blob with `git --no-lazy-fetch --no-replace-objects cat-file blob` at the
exact commit and path under the identified root. Stop on a missing object or a lone CR.
Normalize CRLF to LF and verify the full SHA-256 digest of its UTF-8 bytes.
Only then extract each 1-based, end-exclusive interval. Stop on any mismatch or missing side.
Never substitute the working copy. A zero-length range is an insertion point.

```kotlin
import com.intellij.diff.tools.simple.SimpleDiffViewer
import com.intellij.diff.tools.util.DiffDataKeys
import com.intellij.diff.util.Side
import com.intellij.ide.DataManager
import com.intellij.openapi.actionSystem.CommonDataKeys
import com.intellij.openapi.application.EDT
import com.intellij.diff.DiffVcsDataKeys
import com.intellij.openapi.vcs.ProjectLevelVcsManager
import java.security.MessageDigest
import java.util.HexFormat
import java.awt.KeyboardFocusManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

val snapshots = withContext(Dispatchers.EDT) {
    val focus = KeyboardFocusManager.getCurrentKeyboardFocusManager().focusOwner ?: error("Focus the diff editor")
    val context = DataManager.getInstance().getDataContext(focus)
    check(CommonDataKeys.PROJECT.getData(context) === project) { "Wrong or unavailable project" }
    val viewer = DiffDataKeys.DIFF_VIEWER.getData(context) as? SimpleDiffViewer
        ?: error("Focused side-by-side text diff is unavailable")
    check(!viewer.isDisposed && !viewer.hasPendingRediff()) { "Diff is updating" }
    val editor = DiffDataKeys.CURRENT_EDITOR.getData(context) ?: error("Focus a diff pane")
    check(editor === viewer.editor1 || editor === viewer.editor2)
    check(!editor.isDisposed && editor.contentComponent.isShowing && editor.caretModel.caretCount == 1)
    check(!editor.selectionModel.hasSelection()) { "Place one caret in the change without a selection" }
    val side = if (editor === viewer.editor1) Side.LEFT else Side.RIGHT
    val line = editor.document.getLineNumber(editor.caretModel.offset)
    val matches = viewer.diffChanges.filter { change ->
        val start = change.getStartLine(side)
        val end = change.getEndLine(side)
        change.isValid && !change.isDestroyed && if (start == end) line == start else line in start until end
    }
    check(matches.size == 1) { "Caret must identify exactly one change" }
    val change = matches.single()
    val vcs = ProjectLevelVcsManager.getInstance(project)
    listOf(Side.LEFT, Side.RIGHT).map { s ->
        val doc = viewer.getEditor(s).document
        val start = change.getStartLine(s)
        val end = change.getEndLine(s)
        check(start in 0..doc.lineCount && end in start..doc.lineCount)
        val from = if (start == doc.lineCount) doc.textLength else doc.getLineStartOffset(start)
        val to = if (end == doc.lineCount) doc.textLength else doc.getLineStartOffset(end)
        check(to - from <= 4000) { "Change is too large. Request a smaller change" }
        check(doc.textLength <= 4_000_000) { "Document is too large" }
        val info = viewer.getContent(s).getUserData(DiffVcsDataKeys.REVISION_INFO)
            ?: error("Missing revision")
        val path = info.first
        val root = vcs.getVcsRootFor(path) ?: error("Unknown Git root")
        check(vcs.getVcsFor(path)?.name == "Git" && root.isInLocalFileSystem)
        val hash = info.second.asString()
        check(hash.matches(Regex("[a-f0-9]{40}|[a-f0-9]{64}")) && path.path.length <= 2048)
        Triple(root.path, "$s $hash path=${path.path} lines=${start + 1}..${end + 1}", doc.immutableCharSequence)
    }
}
check(snapshots.first().first == snapshots.last().first) { "Different repositories" }
val report = snapshots.map { (root, details, text) ->
    val bytes = text.toString().toByteArray(Charsets.UTF_8)
    val digest = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes))
    "root=$root $details sha256=$digest"
}
println(report.joinToString("\n"))
```

# See also

- [Go to Definition](mcp-steroid://lsp/go-to-definition) - Navigate in the project
- [Inspection Summary](mcp-steroid://ide/inspection-summary) - Find enabled inspections
