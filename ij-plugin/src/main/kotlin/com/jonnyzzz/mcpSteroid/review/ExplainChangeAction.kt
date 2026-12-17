package com.jonnyzzz.mcpSteroid.review

import com.intellij.diff.tools.simple.SimpleDiffViewer
import com.intellij.diff.tools.util.DiffDataKeys
import com.intellij.diff.tools.util.base.DiffViewerListener
import com.intellij.execution.configurations.PathEnvironmentVariableUtil
import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.CommonDataKeys
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.editor.Editor
import com.intellij.openapi.fileChooser.FileChooser
import com.intellij.openapi.fileChooser.FileChooserDescriptorFactory
import com.intellij.openapi.fileEditor.FileEditorManager
import com.intellij.openapi.fileEditor.FileEditorOpenRequest
import com.intellij.openapi.fileEditor.OpenFileDescriptor
import com.intellij.openapi.fileTypes.PlainTextFileType
import com.intellij.openapi.progress.ProcessCanceledException
import com.intellij.openapi.project.DumbAwareAction
import com.intellij.openapi.ui.popup.JBPopup
import com.intellij.openapi.ui.popup.JBPopupFactory
import com.intellij.openapi.util.Key
import com.intellij.openapi.util.SystemInfo
import com.intellij.testFramework.LightVirtualFile
import java.awt.BorderLayout
import java.nio.file.Path
import java.util.concurrent.CancellationException
import java.util.concurrent.Future
import javax.swing.JButton
import javax.swing.JPanel
import javax.swing.JScrollPane
import javax.swing.JTextArea

/** The action is shared across projects. Each viewer owns its own selection and local index choice. */
internal class ExplainChangeAction : DumbAwareAction() {
    override fun getActionUpdateThread() = ActionUpdateThread.EDT

    override fun update(e: AnActionEvent) {
        e.presentation.isEnabledAndVisible = selection(e) != null
    }

    override fun actionPerformed(e: AnActionEvent) {
        val viewer = e.getData(DiffDataKeys.DIFF_VIEWER) as? SimpleDiffViewer ?: return
        val selection = selection(e) ?: return
        val session = ReviewSession.forViewer(viewer)
        val index = session.index ?: FileChooser.chooseFile(
            FileChooserDescriptorFactory.createSingleFileDescriptor("md").withTitle("Choose Local Review Index"),
            viewer.project, null
        )?.takeIf { it.isInLocalFileSystem }?.toNioPath() ?: return
        if (selection.isCurrent()) {
            session.explain(selection, index)
        }
    }

    private fun selection(e: AnActionEvent): ReviewSelection? {
        val viewer = e.getData(DiffDataKeys.DIFF_VIEWER) as? SimpleDiffViewer ?: return null
        // The diff snapshot can lag behind focus when the menu opens on the opposite pane.
        return ReviewSelection.capture(viewer, e.getData(CommonDataKeys.EDITOR) ?: viewer.currentEditor)
    }
}

/** All mutable state belongs to the EDT. Discard delayed results on rediff, a newer action or disposal. */
internal class ReviewSession private constructor(private val viewer: SimpleDiffViewer) : DiffViewerListener() {
    var index: Path? = null
        private set
    private var pending: Future<*>? = null
    internal var popup: JBPopup? = null
        private set
    private var generation = 0L

    override fun onBeforeRediff() = reset()
    // Opening the linked file hides the diff and aborts rediff before IDEA positions the caret.
    override fun onRediffAborted() = reset(cancelPending = viewer.component.isShowing)
    override fun onDispose() = reset()

    private fun reset(cancelPending: Boolean = true) {
        generation++
        if (cancelPending) {
            pending?.cancel(true)
            pending = null
        }
        popup?.cancel()
        popup = null
    }

    fun explain(selection: ReviewSelection, path: Path) {
        load(selection, {
            val git = PathEnvironmentVariableUtil.findFirst(if (SystemInfo.isWindows) "git.exe" else "git")
            val validator = ReviewIndexValidator(requireNotNull(git?.takeIf { it.isAbsolute }))
            val comparison = selection.comparison()
            val review = validator.validate(path, comparison)
            Triple(validator, comparison, review)
        }) { (validator, comparison, review) ->
            index = path
            val c = review.counts
            val summary = "Reviewed ${c.reviewed} · Omitted ${c.omitted} · Binary ${c.binary} · Unavailable ${c.unavailable}"
            val links = review.selected.relatedIds.map { review.explanations.getValue(it) }
            val origin = generation
            show(selection.editor, review.selected.text + "\n\n" + summary, links) { target ->
                if (origin != generation || !selection.isCurrent()) {
                    return@show
                }
                load(selection, {
                    validator.blobText(comparison.root, target.blobId).also { require(it.length <= MAX_REVIEW_LENGTH) }
                }) { text ->
                    val commit = if (target.side == ReviewSide.OLD) comparison.base else comparison.head
                    pending = open(target, commit, text)
                }
            }
        }
    }

    private fun <T : Any> load(selection: ReviewSelection, read: () -> T, display: (T) -> Unit) {
        reset()
        val attempt = generation
        val app = ApplicationManager.getApplication()
        pending = app.executeOnPooledThread(Runnable {
            val result = try {
                read()
            } catch (e: ProcessCanceledException) {
                throw e
            } catch (_: CancellationException) {
                return@Runnable
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
                return@Runnable
            } catch (_: Exception) {
                null
            }
            app.invokeLater {
                if (generation == attempt && selection.isCurrent()) {
                    if (result == null) {
                        index = null
                        show(selection.editor, "No verified explanation. Check the local index, revisions and changed line.")
                    } else {
                        display(result)
                    }
                }
            }
        })
    }

    private fun show(editor: Editor, message: String, links: List<ReviewExplanation> = emptyList(),
                     navigate: (ReviewLocation) -> Unit = {}) {
        val text = JTextArea(message, 12, 64).apply {
            isEditable = false
            lineWrap = true
            wrapStyleWord = true
            caretPosition = 0
        }
        val panel = JPanel(BorderLayout()).apply {
            add(JScrollPane(text), BorderLayout.CENTER)
            if (links.isNotEmpty()) {
                val buttons = JPanel()
                for (link in links) {
                    buttons.add(JButton("Open " + link.id).apply { addActionListener { navigate(link.location) } })
                }
                add(JScrollPane(buttons), BorderLayout.SOUTH)
            }
        }
        popup = JBPopupFactory.getInstance().createComponentPopupBuilder(panel, text)
            .setTitle("Local Review").setResizable(true).setMovable(true).createPopup()
        popup?.showInBestPositionFor(editor)
    }

    private fun open(location: ReviewLocation, commit: String, text: String): Future<*> {
        val project = requireNotNull(viewer.project)
        val name = "Review ${location.side} $commit ${location.path.replace('/', '∕')}"
        val file = LightVirtualFile(name, PlainTextFileType.INSTANCE, text).apply { isWritable = false }
        val descriptor = OpenFileDescriptor(project, file, location.line - 1, 0)
        return FileEditorManager.getInstance(project).requestOpenTextEditor(descriptor, FileEditorOpenRequest.withFocus(true))
    }

    companion object {
        private val key = Key.create<ReviewSession>("mcp.steroid.diff.review")

        fun forViewer(viewer: SimpleDiffViewer): ReviewSession {
            return viewer.editor1.getUserData(key) ?: ReviewSession(viewer).also {
                viewer.editor1.putUserData(key, it)
                viewer.addListener(it)
            }
        }
    }
}
