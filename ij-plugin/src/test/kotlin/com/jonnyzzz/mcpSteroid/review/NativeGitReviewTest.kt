package com.jonnyzzz.mcpSteroid.review

import com.intellij.diff.DiffContext
import com.intellij.diff.DiffExtension
import com.intellij.diff.DiffManager
import com.intellij.diff.DiffVcsDataKeys
import com.intellij.diff.FrameDiffTool
import com.intellij.diff.contents.DocumentContent
import com.intellij.diff.requests.ContentDiffRequest
import com.intellij.diff.requests.DiffRequest
import com.intellij.diff.tools.simple.SimpleDiffViewer
import com.intellij.diff.tools.util.DiffDataKeys
import com.intellij.ide.DataManager
import com.intellij.ide.impl.HeadlessDataManager
import com.intellij.openapi.actionSystem.ActionUiKind
import com.intellij.openapi.Disposable
import com.intellij.openapi.actionSystem.ActionManager
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.CommonDataKeys
import com.intellij.openapi.actionSystem.impl.SimpleDataContext
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.editor.Editor
import com.intellij.openapi.editor.EditorFactory
import com.intellij.openapi.editor.LogicalPosition
import com.intellij.openapi.editor.event.EditorFactoryEvent
import com.intellij.openapi.editor.event.EditorFactoryListener
import com.intellij.openapi.fileEditor.FileEditorManager
import com.intellij.testFramework.PlatformTestUtil
import java.security.MessageDigest
import java.util.HexFormat
import com.intellij.openapi.progress.EmptyProgressIndicator
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.util.UserDataHolderBase
import com.intellij.openapi.vcs.ProjectLevelVcsManager
import com.intellij.openapi.vcs.VcsDirectoryMapping
import com.intellij.openapi.vcs.changes.actions.diff.ChangeDiffRequestProducer
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.testFramework.HeavyPlatformTestCase
import com.intellij.util.ui.UIUtil
import git4idea.changes.GitChangeUtils
import java.nio.file.Files
import java.nio.file.Path
import javax.swing.JButton
import javax.swing.JTextArea

class NativeGitReviewTest : HeavyPlatformTestCase() {
    override fun runInDispatchThread(): Boolean = false

    fun testGitHistoryPreservesBothRevisionIdentitiesInTheNativeViewer() {
        val dir = createTempDir("review-fixture").toPath().toRealPath()
        val manager = ProjectLevelVcsManager.getInstance(project)
        val saved = manager.getDirectoryMappings()
        val owner = Disposer.newCheckedDisposable()
        HeadlessDataManager.fallbackToProductionDataManager(owner)
        try {
            fixtureGit(dir, "init", "-q")
            val file = dir.resolve("before and after.txt")
            Files.writeString(file, "first\nold\nlast\n")
            val related = dir.resolve("related.txt")
            val oldText = "repeat\nrepeat\nold\nrepeat\n"
            val newText = oldText.replace("old", "new")
            Files.writeString(related, oldText.replace("\n", "\r\n"))
            val base = commit(dir)
            Files.writeString(file, "first\nnew\nlast\n")
            Files.writeString(related, newText.replace("\n", "\r\n"))
            val head = commit(dir)
            Files.writeString(related, "third disk version\n")
            Files.writeString(file, "third working copy\n")
            val root = requireNotNull(LocalFileSystem.getInstance().refreshAndFindFileByNioFile(dir))
            ApplicationManager.getApplication().invokeAndWait {
                manager.setDirectoryMappings(listOf(VcsDirectoryMapping(root.path, "Git")))
            }
            val changes = GitChangeUtils.getDiff(project, root, base, head, null)
            fun request(path: Path): ContentDiffRequest {
                val change = changes.single { it.afterRevision?.file?.ioFile?.toPath() == path }
                val producer = requireNotNull(ChangeDiffRequestProducer.create(project, change))
                return producer.process(UserDataHolderBase(), EmptyProgressIndicator()) as ContentDiffRequest
            }
            val request = request(file)
            val second = request(related)
            val revisions = request.contents.map { requireNotNull(it.getUserData(DiffVcsDataKeys.REVISION_INFO)) }
            assertEquals(listOf(base, head), revisions.map { it.second.asString() })
            assertEquals(listOf(file, file), revisions.map { it.first.ioFile.toPath() })
            assertEquals(listOf("first\nold\nlast\n", "first\nnew\nlast\n"),
                request.contents.map { (it as DocumentContent).document.text })
            val index = reviewIndex(dir, file, related, base, head, oldText, newText)
            val before = fixtureGit(dir, "status", "--porcelain")
            val selections = onEdt {
                val viewer = viewer(request, owner, 2)
                val another = viewer(second, owner, 3)
                assertNotSame(ReviewSession.forViewer(viewer), ReviewSession.forViewer(another))
                checkEditorContext(viewer)
                Triple(viewer, capture(viewer, true), capture(viewer, false))
            }
            checkNavigation(index, selections, newText, owner)
            assertEquals(before, fixtureGit(dir, "status", "--porcelain"))
            assertEquals("third disk version\n", Files.readString(related))
            assertEquals("third working copy\n", Files.readString(file))
        } finally {
            ApplicationManager.getApplication().invokeAndWait {
                if (!owner.isDisposed) {
                    Disposer.dispose(owner)
                }
                manager.setDirectoryMappings(saved)
            }
        }
    }

    private fun viewer(request: ContentDiffRequest, owner: Disposable, line: Int): SimpleDiffViewer {
        var actual: SimpleDiffViewer? = null
        val listener = object : DiffExtension() {
            override fun onViewerCreated(viewer: FrameDiffTool.DiffViewer, context: DiffContext, req: DiffRequest) {
                if (req === request) {
                    actual = viewer as? SimpleDiffViewer
                }
            }
        }
        DiffExtension.EP_NAME.point.registerExtension(listener, owner)
        DiffManager.getInstance().createRequestPanel(project, owner, null).setRequest(request)
        UIUtil.dispatchAllInvocationEvents()
        val viewer = requireNotNull(actual)
        PlatformTestUtil.waitWithEventsDispatching("Waiting for native hunks",
            { !viewer.hasPendingRediff() && viewer.diffChanges.isNotEmpty() }, 10)
        for (editor in viewer.editors) {
            editor.caretModel.moveToLogicalPosition(LogicalPosition(line - 1, 0))
        }
        return viewer
    }

    private fun checkEditorContext(viewer: SimpleDiffViewer) {
        val action = requireNotNull(ActionManager.getInstance().getAction("McpSteroid.ExplainChange"))
        for (editor in viewer.editors) {
            val other = viewer.editors.single { it !== editor }
            val previous = other.caretModel.offset
            other.caretModel.moveToOffset(0)
            // The diff snapshot can still point at the opposite pane after focus changes.
            fun enabledFor(source: Editor, snapshot: Editor): Boolean {
                val context = SimpleDataContext.builder()
                    .add(DiffDataKeys.DIFF_VIEWER, viewer)
                    .add(CommonDataKeys.EDITOR, source)
                    .add(DiffDataKeys.CURRENT_EDITOR, snapshot)
                    .build()
                val event = AnActionEvent.createEvent(action, context, null, "Diff.EditorPopupMenu", ActionUiKind.POPUP, null)
                action.update(event)
                return event.presentation.isEnabledAndVisible
            }
            assertTrue("The menu belongs to the changed line", enabledFor(editor, other))
            assertFalse("The opposite pane cannot enable an unchanged line", enabledFor(other, editor))
            other.caretModel.moveToOffset(previous)
        }
    }

    private fun capture(viewer: SimpleDiffViewer, left: Boolean): ReviewSelection {
        val editor = if (left) viewer.editor1 else viewer.editor2
        val context = DataManager.getInstance().getDataContext(editor.contentComponent)
        assertSame(viewer, DiffDataKeys.DIFF_VIEWER.getData(context))
        val action = requireNotNull(ActionManager.getInstance().getAction("McpSteroid.ExplainChange"))
        val event = AnActionEvent.createEvent(action, context, null, "Diff.EditorPopupMenu", ActionUiKind.POPUP, null)
        action.update(event)
        assertTrue("Action on changed line", event.presentation.isEnabledAndVisible)
        return requireNotNull(ReviewSelection.capture(viewer, editor))
    }

    private fun checkNavigation(index: Path, selections: Triple<SimpleDiffViewer, ReviewSelection, ReviewSelection>,
                                newText: String, owner: Disposable) {
        val (viewer, left, right) = selections
        val validator = ReviewIndexValidator(Path.of("git"))
        val comparison = right.comparison()
        assertEquals(ReviewSide.OLD, left.comparison().selectedSide)
        assertEquals(ReviewSide.NEW, comparison.selectedSide)
        val review = validator.validate(index, comparison)
        assertEquals(review, validator.validate(index, left.comparison()))
        assertEquals(ReviewCounts(2, 0, 0, 0), review.counts)
        assertEquals("<html>plain & inert</html>", review.selected.text)
        val target = review.explanations.getValue(review.selected.relatedIds.single()).location
        assertEquals(ReviewSide.NEW, target.side)
        val blob = validator.blobText(comparison.root, target.blobId)
        onEdt {
            val session = ReviewSession.forViewer(viewer)
            session.explain(right, index)
            PlatformTestUtil.waitWithEventsDispatching("Show the selected review", { session.popup != null }, 15)
            assertEquals(index, session.index)
            val pane = requireNotNull(session.popup).content
            val area = requireNotNull(UIUtil.findComponentOfType(pane, JTextArea::class.java))
            assertTrue(area.text.startsWith(review.selected.text))
            assertFalse(area.isEditable)
            val button = UIUtil.findComponentsOfType(pane, JButton::class.java).single { it.text == "Open other" }
            // A real diff tab aborts rediff when the related editor replaces it. The headless panel never hides.
            var hidden = false
            EditorFactory.getInstance().addEditorFactoryListener(object : EditorFactoryListener {
                override fun editorCreated(event: EditorFactoryEvent) {
                    if (event.editor.project == project && event.editor.document.text == newText) {
                        hidden = true
                        viewer.abortRediff()
                    }
                }
            }, owner)
            button.doClick(0)
            val files = FileEditorManager.getInstance(project)
            PlatformTestUtil.waitWithEventsDispatching("Open the related revision", {
                files.selectedTextEditor?.virtualFile?.name?.startsWith("Review NEW ") == true
            }, 10)
            val opened = requireNotNull(files.selectedTextEditor)
            val openedFile = requireNotNull(opened.virtualFile)
            try {
                assertTrue("The diff was hidden during navigation", hidden)
                assertEquals(newText, blob)
                assertEquals(newText, opened.document.text)
                assertEquals(2, opened.caretModel.logicalPosition.line)
                assertTrue(openedFile.name.contains(comparison.head))
                assertFalse(openedFile.isWritable)
            } finally {
                FileEditorManager.getInstance(project).closeFile(openedFile)
            }
            viewer.editor1.caretModel.moveToOffset(0)
            assertFalse(left.isCurrent())
            assertNull(ReviewSelection.capture(viewer, viewer.editor1))
            session.explain(right, index)
            PlatformTestUtil.waitWithEventsDispatching("Reopen the review", { session.popup != null }, 15)
            val current = requireNotNull(session.popup)
            button.doClick(0)
            assertSame("A delayed click must not replace the current review", current, session.popup)
            viewer.rediff()
            assertNull(session.popup)
            session.explain(right, index)
            Disposer.dispose(owner)
            assertFalse(right.isCurrent())
        }
    }

    private fun reviewIndex(root: Path, file: Path, related: Path, base: String, head: String,
                            oldText: String, newText: String): Path {
        fun sha(s: String) = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(s.toByteArray()))
        fun row(id: String, path: Path, n: Int, before: String, after: String, link: String): String {
            val name = path.fileName.toString()
            val old = fixtureGit(root, "rev-parse", "$base:$name")
            val new = fixtureGit(root, "rev-parse", "$head:$name")
            return listOf(id, name, name, old, new, "$n,1", "$n,1", sha(before), sha(after), link, "reviewed").joinToString("\t")
        }
        val first = row("primary", file, 2, "first\nold\nlast\n", "first\nnew\nlast\n", "other")
        val second = row("other", related, 3, oldText, newText, "-")
        val index = createTempDir("index").toPath().resolve("review.md")
        return Files.writeString(index, "```bridge-review-v1\nroot\t$root\nbase\t$base\nhead\t$head\n$first\n$second\n```\n" +
            "## review:primary\n<html>plain & inert</html>\n## review:other\nRelated change.\n")
    }

    private fun <T> onEdt(block: () -> T): T {
        val task = java.util.concurrent.FutureTask { block() }
        ApplicationManager.getApplication().invokeAndWait(task)
        return task.get()
    }

    private fun commit(dir: Path): String {
        fixtureGit(dir, "add", "--", ".")
        fixtureGit(dir, "commit", "-qm", "test revision")
        return fixtureGit(dir, "rev-parse", "HEAD")
    }
}
