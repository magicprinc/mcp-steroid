package com.jonnyzzz.mcpSteroid.review

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.security.MessageDigest

class ReviewIndexValidatorTest {
    @get:Rule val folder = TemporaryFolder()
    private val temp: Path get() = folder.root.toPath().toRealPath()

    @Test
    fun `Matches the displayed Git hunk and counts a forgotten hunk and a binary file`() {
        val fixture = fixture()
        val result = fixture.validator.validate(fixture.index, fixture.viewer)
        assertEquals("first", result.selected.id)
        assertEquals("Explain the first change.", result.selected.text)
        assertEquals(ReviewCounts(1, 1, 1, 0), result.counts)
        assertEquals(fixture.newText, fixture.validator.blobText(fixture.root, result.selected.location.blobId))
        assertEquals(1, result.selected.location.line)
    }

    @Test
    fun `Rejects a viewer document that differs from its committed blob`() {
        val fixture = fixture()
        assertThrows(IllegalArgumentException::class.java) {
            fixture.validator.validate(fixture.index, fixture.viewer.copy(newText = "working copy"))
        }
    }

    @Test
    fun `Rejects a stale digest and an unrelated comparison revision`() {
        val fixture = fixture()
        val source = Files.readString(fixture.index)
        Files.writeString(fixture.index, source.replace(sha(fixture.newText), "0".repeat(64)))
        assertThrows(IllegalArgumentException::class.java) { fixture.validator.validate(fixture.index, fixture.viewer) }
        Files.writeString(fixture.index, source)
        assertThrows(IllegalArgumentException::class.java) {
            fixture.validator.validate(fixture.index, fixture.viewer.copy(head = fixture.viewer.base))
        }
    }

    @Test
    fun `Rejects duplicate reviewed hunk records`() {
        val fixture = fixture()
        val content = Files.readString(fixture.index)
        val row = content.lineSequence().first { it.startsWith("first\t") }
        Files.writeString(fixture.index, content.replace(row, row + "\n" + row.replaceFirst("first\t", "second\t")) +
            "\n## review:second\nAnother explanation.\n")
        assertThrows(IllegalArgumentException::class.java) { fixture.validator.validate(fixture.index, fixture.viewer) }
    }

    @Test
    fun `Rejects a traversal path and an index inside the reviewed repository`() {
        val fixture = fixture()
        val source = Files.readString(fixture.index)
        Files.writeString(fixture.index, source.replace("file.txt", "../file.txt"))
        assertThrows(IllegalArgumentException::class.java) { fixture.validator.validate(fixture.index, fixture.viewer) }
        val inside = fixture.root.resolve("index.md")
        Files.writeString(inside, source)
        assertThrows(IllegalArgumentException::class.java) { fixture.validator.validate(inside, fixture.viewer) }
    }

    @Test
    fun `Accepts CRLF viewer text and follows a related hunk at the committed line`() {
        val fixture = fixture()
        val source = Files.readString(fixture.index)
        val first = source.lineSequence().first { it.startsWith("first\t") }
        val second = first.replaceFirst("first\t", "second\t").replace("\t1,1\t1,1\t", "\t12,1\t12,1\t")
        val linked = first.replace("\t-\treviewed", "\tsecond\treviewed")
        Files.writeString(fixture.index, source.replace(first, "$linked\n$second") + "\n## review:second\nOther change.\n")
        val result = fixture.validator.validate(fixture.index, fixture.viewer.copy(
            oldText = fixture.viewer.oldText!!.replace("\n", "\r\n"),
            newText = fixture.viewer.newText!!.replace("\n", "\r\n")))
        assertEquals(listOf("second"), result.selected.relatedIds)
        assertEquals(12, result.explanations.getValue("second").location.line)
        assertEquals(ReviewCounts(2, 0, 1, 0), result.counts)
    }

    @Test
    fun `Accepts an added file only when the old viewer side is absent`() {
        val root = Files.createDirectory(temp.resolve("repo"))
        git(root, "init", "-q")
        git(root, "commit", "--allow-empty", "-qm", "base")
        val base = git(root, "rev-parse", "HEAD").trim()
        val text = "new file\n"
        Files.writeString(root.resolve("added.txt"), text)
        git(root, "add", "--", ".")
        git(root, "commit", "-qm", "head")
        val head = git(root, "rev-parse", "HEAD").trim()
        val blob = git(root, "rev-parse", "$head:added.txt").trim()
        val index = temp.resolve("review.md")
        val row = listOf("added", "-", "added.txt", "-", blob, "0,0", "1,1", "-", sha(text), "-", "reviewed")
        Files.writeString(index, "```bridge-review-v1\nroot\t$root\nbase\t$base\nhead\t$head\n" +
            row.joinToString("\t") + "\n```\n## review:added\nAdded text.\n")
        val validator = ReviewIndexValidator(Path.of("git"))
        val viewer = ViewerComparison(root, base, head, null, "added.txt", null, text, ReviewSide.NEW, 1)
        assertEquals(ReviewCounts(1, 0, 0, 0), validator.validate(index, viewer).counts)
        assertThrows(IllegalArgumentException::class.java) { validator.validate(index, viewer.copy(oldText = "")) }
    }

    @Test
    fun `Matches both paths and revision blobs for a renamed file`() {
        val root = Files.createDirectory(temp.resolve("repo"))
        git(root, "init", "-q")
        val oldText = (1..20).joinToString("\n", postfix = "\n") { "unchanged line $it" }
        val newText = oldText.replace("unchanged line 1\n", "changed line 1\n")
        Files.writeString(root.resolve("old.txt"), oldText)
        git(root, "add", "--", ".")
        git(root, "commit", "-qm", "base")
        val base = git(root, "rev-parse", "HEAD").trim()
        val oldBlob = git(root, "rev-parse", "$base:old.txt").trim()
        Files.move(root.resolve("old.txt"), root.resolve("new.txt"))
        Files.writeString(root.resolve("new.txt"), newText)
        git(root, "add", "-A")
        git(root, "commit", "-qm", "head")
        val head = git(root, "rev-parse", "HEAD").trim()
        val newBlob = git(root, "rev-parse", "$head:new.txt").trim()
        val index = temp.resolve("review.md")
        val row = listOf("rename", "old.txt", "new.txt", oldBlob, newBlob, "1,1", "1,1", sha(oldText), sha(newText), "-", "reviewed")
        Files.writeString(index, "```bridge-review-v1\nroot\t$root\nbase\t$base\nhead\t$head\n" +
            row.joinToString("\t") + "\n```\n## review:rename\nRenamed text.\n")
        val viewer = ViewerComparison(root, base, head, "old.txt", "new.txt", oldText, newText, ReviewSide.NEW, 1)
        assertEquals("new.txt", ReviewIndexValidator(Path.of("git")).validate(index, viewer).selected.location.path)
        assertThrows(IllegalArgumentException::class.java) {
            ReviewIndexValidator(Path.of("git")).validate(index, viewer.copy(oldPath = "new.txt"))
        }
    }

    @Test
    fun `Matches deleted text and requires the new viewer side to be absent`() {
        val root = Files.createDirectory(temp.resolve("repo"))
        git(root, "init", "-q")
        val text = "deleted\n"
        Files.writeString(root.resolve("deleted.txt"), text)
        git(root, "add", "--", ".")
        git(root, "commit", "-qm", "base")
        val base = git(root, "rev-parse", "HEAD").trim()
        val blob = git(root, "rev-parse", "$base:deleted.txt").trim()
        Files.delete(root.resolve("deleted.txt"))
        git(root, "add", "-A")
        git(root, "commit", "-qm", "head")
        val head = git(root, "rev-parse", "HEAD").trim()
        val index = temp.resolve("review.md")
        val row = listOf("deleted", "deleted.txt", "-", blob, "-", "1,1", "0,0", sha(text), "-", "-", "reviewed")
        Files.writeString(index, "```bridge-review-v1\nroot\t$root\nbase\t$base\nhead\t$head\n" +
            row.joinToString("\t") + "\n```\n## review:deleted\nDeleted text.\n")
        val validator = ReviewIndexValidator(Path.of("git"))
        val viewer = ViewerComparison(root, base, head, "deleted.txt", null, text, null, ReviewSide.OLD, 1)
        assertEquals(ReviewSide.OLD, validator.validate(index, viewer).selected.location.side)
        assertThrows(IllegalArgumentException::class.java) { validator.validate(index, viewer.copy(newText = "")) }
    }

    @Test
    fun `Worktree attributes cannot reclassify committed changes`() {
        val fixture = fixture()
        Files.writeString(fixture.root.resolve(".gitattributes"), "*.txt -diff\n")
        assertEquals(ReviewCounts(1, 1, 1, 0), fixture.validator.validate(fixture.index, fixture.viewer).counts)
    }

    @Test
    fun `Missing objects and unresolved related IDs fail without an attachment`() {
        val f = fixture()
        val original = Files.readString(f.index)
        Files.writeString(f.index, original.replace("\t-\treviewed", "\tmissing\treviewed"))
        assertThrows(IllegalArgumentException::class.java) { f.validator.validate(f.index, f.viewer) }
        val absent = "a".repeat(40)
        Files.writeString(f.index, original.replace(f.viewer.head, absent))
        assertThrows(IllegalStateException::class.java) { f.validator.validate(f.index, f.viewer.copy(head = absent)) }
    }

    @Test
    fun `Lone carriage returns cannot forge headers or redirect a line into a different hunk`() {
        val root = Files.createDirectory(temp.resolve("repo"))
        git(root, "init", "-q")
        val base = commitFile(root, "a.txt", "a\n".toByteArray())
        val head = commitFile(root, "a.txt", "b\r@@ -9 +9 @@\n".toByteArray())
        val changes = ReviewGit(Path.of("git"), root).diff(base, head)
        assertEquals(0, changes.hunks.size)
        assertEquals(1, changes.unavailable)
        val blob = git(root, "rev-parse", "$head:a.txt")
        assertThrows(IllegalArgumentException::class.java) { ReviewIndexValidator(Path.of("git")).blobText(root, blob) }
    }

    @Test
    fun `Unsupported encodings and type changes do not hide another reviewed file`() {
        val root = Files.createDirectory(temp.resolve("repo"))
        git(root, "init", "-q")
        Files.writeString(root.resolve("type.txt"), "file\n")
        Files.writeString(root.resolve("ok.txt"), "first\n")
        val base = commitFile(root, "latin.txt", "old\n".toByteArray())
        val id = git(root, "rev-parse", "$base:type.txt")
        Files.writeString(root.resolve("ok.txt"), "second\n")
        Files.write(root.resolve("latin.txt"), byteArrayOf(99, 97, 102, 0xe9.toByte(), 10))
        git(root, "add", "--", ".")
        // A staged mode change requires no symlink privileges on Windows.
        git(root, "update-index", "--cacheinfo", "120000,$id,type.txt")
        git(root, "commit", "-qm", "type change")
        val head = git(root, "rev-parse", "HEAD")
        val changes = ReviewGit(Path.of("git"), root).diff(base, head)
        assertEquals("ok.txt", changes.hunks.single().change.newPath)
        assertEquals(2, changes.unavailable)
    }

    private fun commitFile(root: Path, name: String, bytes: ByteArray): String {
        Files.write(root.resolve(name), bytes)
        git(root, "add", "--", ".")
        git(root, "commit", "-qm", "fixture")
        return git(root, "rev-parse", "HEAD")
    }

    private data class Fixture(val root: Path, val index: Path, val validator: ReviewIndexValidator,
        val viewer: ViewerComparison, val newText: String)

    private fun fixture(): Fixture {
        val root = Files.createDirectory(temp.resolve("repo"))
        git(root, "init", "-q")
        val oldText = (1..12).joinToString("\n", postfix = "\n") { "line $it" }
        val newText = oldText.replace("line 1\n", "first change\n").replace("line 12\n", "last change\n")
        Files.writeString(root.resolve("file.txt"), oldText)
        Files.write(root.resolve("binary.bin"), byteArrayOf(0, 1, 2))
        git(root, "add", "--", ".")
        git(root, "commit", "-qm", "base")
        val base = git(root, "rev-parse", "HEAD").trim()
        val oldBlob = git(root, "rev-parse", "$base:file.txt").trim()
        Files.writeString(root.resolve("file.txt"), newText)
        Files.write(root.resolve("binary.bin"), byteArrayOf(0, 3, 4))
        git(root, "add", "--", ".")
        git(root, "commit", "-qm", "head")
        val head = git(root, "rev-parse", "HEAD").trim()
        val newBlob = git(root, "rev-parse", "$head:file.txt").trim()
        Files.writeString(root.resolve("file.txt"), "conflicting working copy\n")
        val index = temp.resolve("review.md")
        val row = listOf("first", "file.txt", "file.txt", oldBlob, newBlob, "1,1", "1,1", sha(oldText), sha(newText), "-", "reviewed")
        Files.writeString(index, "```bridge-review-v1\nroot\t$root\nbase\t$base\nhead\t$head\n" +
            row.joinToString("\t") + "\n```\n\n## review:first\nExplain the first change.\n")
        return Fixture(root, index, ReviewIndexValidator(Path.of("git")),
            ViewerComparison(root, base, head, "file.txt", "file.txt", oldText, newText, ReviewSide.NEW, 1), newText)
    }

    private fun git(root: Path, vararg args: String) = fixtureGit(root, *args)

    private fun sha(text: String): String = MessageDigest.getInstance("SHA-256").digest(text.toByteArray(StandardCharsets.UTF_8))
        .joinToString("") { "%02x".format(it.toInt() and 0xff) }
}
