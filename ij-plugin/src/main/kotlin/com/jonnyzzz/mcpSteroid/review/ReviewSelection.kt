package com.jonnyzzz.mcpSteroid.review

import com.intellij.diff.DiffVcsDataKeys
import com.intellij.diff.tools.simple.SimpleDiffViewer
import com.intellij.diff.util.Side
import com.intellij.ide.trustedProjects.TrustedProjects
import com.intellij.openapi.editor.Editor
import com.intellij.openapi.vcs.ProjectLevelVcsManager
import java.nio.file.Path

internal const val MAX_REVIEW_LENGTH = 4_000_000

/** Snapshot on EDT. Materialize the immutable text and validate against Git on a worker. */
internal class ReviewSelection private constructor(
    private val viewer: SimpleDiffViewer,
    val editor: Editor,
    val root: Path,
    private val old: Pane,
    private val new: Pane,
    private val side: ReviewSide,
    private val line: Int,
) {
    private data class Pane(val path: String, val revision: String, val stamp: Long, val text: CharSequence)

    fun comparison() = ViewerComparison(root, old.revision, new.revision, old.path, new.path,
        old.text.toString(), new.text.toString(), side, line)

    fun isCurrent(): Boolean = !viewer.isDisposed && !viewer.hasPendingRediff() && !editor.isDisposed &&
        viewer.project?.let { !it.isDisposed && TrustedProjects.isProjectTrusted(it) } == true &&
        viewer.editor1.document.modificationStamp == old.stamp &&
        viewer.editor2.document.modificationStamp == new.stamp && selectedLine(editor) == line

    companion object {
        private val revision = Regex("[0-9a-f]{40}|[0-9a-f]{64}")

        private fun selectedLine(editor: Editor): Int? {
            if (editor.caretModel.caretCount != 1 || editor.selectionModel.hasSelection()) {
                return null
            }
            return editor.document.getLineNumber(editor.caretModel.offset) + 1
        }

        fun capture(viewer: SimpleDiffViewer, editor: Editor): ReviewSelection? {
            val project = viewer.project ?: return null
            if (viewer.isDisposed || project.isDisposed || !TrustedProjects.isProjectTrusted(project) || viewer.hasPendingRediff() || editor.isDisposed) {
                return null
            }
            val side = when (editor) {
                viewer.editor1 -> Side.LEFT
                viewer.editor2 -> Side.RIGHT
                else -> return null
            }
            val line = selectedLine(editor) ?: return null
            if (viewer.diffChanges.singleOrNull { it.isValid && !it.isDestroyed &&
                    line - 1 in it.getStartLine(side) until it.getEndLine(side) } == null) {
                return null
            }
            val vcs = ProjectLevelVcsManager.getInstance(project)
            val left = viewer.content1.getUserData(DiffVcsDataKeys.REVISION_INFO) ?: return null
            val root = vcs.getVcsRootFor(left.first)?.takeIf { it.isInLocalFileSystem } ?: return null
            fun pane(s: Side): Pane? {
                val info = viewer.getContent(s).getUserData(DiffVcsDataKeys.REVISION_INFO) ?: return null
                val path = info.first
                val id = info.second.asString()
                val document = viewer.getEditor(s).document
                if (!revision.matches(id) || document.textLength > MAX_REVIEW_LENGTH ||
                    vcs.getVcsFor(path)?.name != "Git" || vcs.getVcsRootFor(path) != root) {
                    return null
                }
                val relative = path.path.removePrefix(root.path.trimEnd('/') + "/")
                if (relative == path.path || relative.isEmpty()) {
                    return null
                }
                return Pane(relative, id, document.modificationStamp, document.immutableCharSequence)
            }
            return ReviewSelection(viewer, editor, root.toNioPath(), pane(Side.LEFT) ?: return null,
                pane(Side.RIGHT) ?: return null, if (side == Side.LEFT) ReviewSide.OLD else ReviewSide.NEW, line)
        }
    }
}
