package com.jonnyzzz.mcpSteroid.review

import java.nio.file.Files
import java.nio.file.Path
import java.security.MessageDigest
import java.util.HexFormat

internal fun normalizeReviewText(text: String): String {
    val normalized = text.replace("\r\n", "\n")
    // Git uses LF for hunk positions. IDEA maps a lone CR to a new line.
    require('\r' !in normalized) { "Unsupported Git line endings" }
    return normalized
}

/** Validates only local Git objects. Call off the event thread using a trusted executable and viewer identity. */
internal class ReviewIndexValidator(private val gitExecutable: Path) {
    fun validate(indexPath: Path, viewer: ViewerComparison): ValidatedReview {
        require(indexPath.fileName.toString().endsWith(".md", ignoreCase = true) && indexPath.isAbsolute && !indexPath.toString().startsWith("\\\\")) { "Index must be a local absolute path" }
        val root = viewer.root.toRealPath()
        val index = indexPath.toRealPath()
        require(!index.toString().startsWith("\\\\") && Files.isRegularFile(index) && !index.startsWith(root)) {
            "Index must be a local file outside the repository"
        }
        val git = ReviewGit(gitExecutable, root)
        require(git.root() == root) { "Viewer root is not the Git root" }
        val parsed = ReviewIndexParser.parse(index)
        val indexedRoot = Path.of(parsed.root)
        require(indexedRoot.isAbsolute && indexedRoot.normalize() == root && parsed.base == viewer.base && parsed.head == viewer.head) {
            "Index does not identify this comparison"
        }
        git.requireCommit(viewer.base)
        git.requireCommit(viewer.head)
        val diff = git.diff(viewer.base, viewer.head)
        validateAnchors(parsed.rows, diff, git)
        require(viewer.selectedLine > 0) { "Invalid selected line" }
        val selected = parsed.rows.filter { row ->
            row.oldPath == viewer.oldPath && row.newPath == viewer.newPath &&
                when (viewer.selectedSide) {
                    ReviewSide.OLD -> row.oldRange.contains(viewer.selectedLine)
                    ReviewSide.NEW -> row.newRange.contains(viewer.selectedLine)
                }
        }
        require(selected.size == 1) { "No unambiguous reviewed change at the selected line" }
        val chosen = selected.single()
        requireDocument(chosen.oldHash, viewer.oldText)
        requireDocument(chosen.newHash, viewer.newText)
        val explanations = parsed.rows.associate { row ->
            val location = if (row.newBlob != null && row.newRange.count > 0) {
                ReviewLocation(ReviewSide.NEW, requireNotNull(row.newPath), row.newBlob, row.newRange.start)
            } else {
                require(row.oldBlob != null && row.oldRange.count > 0) { "No navigable line" }
                ReviewLocation(ReviewSide.OLD, requireNotNull(row.oldPath), row.oldBlob, row.oldRange.start)
            }
            row.id to ReviewExplanation(row.id, requireNotNull(parsed.texts[row.id]), row.related, location)
        }
        return ValidatedReview(requireNotNull(explanations[chosen.id]), explanations,
            ReviewCounts(parsed.rows.size, diff.hunks.size - parsed.rows.size, diff.binary, diff.unavailable))
    }

    private fun validateAnchors(rows: List<ReviewRow>, diff: GitDiff, git: ReviewGit) {
        val hunks = diff.hunks.groupingBy { it }.eachCount().toMutableMap()
        for (row in rows) {
            val change = GitChange(row.oldPath, row.newPath, row.oldBlob, row.newBlob, true)
            require(hunks.remove(GitHunk(change, row.oldRange, row.newRange)) == 1) {
                "Stale or ambiguous review record"
            }
        }
        val ids = rows.flatMap { listOfNotNull(it.oldBlob, it.newBlob) }.toSet()
        val digests = git.blobs(ids).mapValues { sha(it.value) }
        for (row in rows) {
            require(row.oldHash == row.oldBlob?.let(digests::getValue) &&
                row.newHash == row.newBlob?.let(digests::getValue)) { "Stale content digest" }
        }
    }

    fun blobText(root: Path, blobId: String): String {
        val real = root.toRealPath()
        val git = ReviewGit(gitExecutable, real)
        require(git.root() == real) { "Not a Git root" }
        return git.blobs(setOf(blobId)).getValue(blobId)
    }

    private fun requireDocument(digest: String?, displayed: String?) {
        if (digest == null) {
            require(displayed == null) { "Expected absent side" }
        } else {
            require(displayed != null && sha(normalizeReviewText(displayed)) == digest) {
                "Viewer document does not match the Git blob"
            }
        }
    }

    private fun sha(text: String): String =
        HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(text.toByteArray()))
}
