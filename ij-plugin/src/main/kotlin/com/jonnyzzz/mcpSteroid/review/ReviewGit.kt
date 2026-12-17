package com.jonnyzzz.mcpSteroid.review

import java.io.ByteArrayInputStream
import java.nio.charset.CharacterCodingException
import java.nio.file.Path
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit

internal data class GitChange(val oldPath: String?, val newPath: String?, val oldBlob: String?, val newBlob: String?, val supported: Boolean)
internal data class GitHunk(val change: GitChange, val oldRange: ReviewRange, val newRange: ReviewRange)
internal data class GitDiff(val hunks: List<GitHunk>, val binary: Int, val unavailable: Int)

internal class ReviewGit(private val executable: Path, private val root: Path) {
    private val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(30)

    // Never ask a partial clone for missing objects or pass Git output through a shell.
    private fun run(vararg args: String, input: ByteArray = byteArrayOf()): ByteArray {
        check(deadline > System.nanoTime()) { "Git validation timed out" }
        val command = listOf(executable.toString(), "--no-optional-locks", "--no-replace-objects",
            "--no-lazy-fetch", "-C", root.toString(),
            "-c", "core.fsmonitor=false") + args
        val builder = ProcessBuilder(command).redirectError(ProcessBuilder.Redirect.DISCARD)
        builder.environment().apply {
            keys.removeIf { it.startsWith("GIT_", ignoreCase = true) }
            put("GIT_TERMINAL_PROMPT", "0")
            put("LC_ALL", "C")
        }
        val process = builder.start()
        val limit = 32_000_000
        // Drain stdout while sending the batch. Waiting for either pipe first can deadlock.
        val output = FutureTask { process.inputStream.use { it.readNBytes(limit + 1) } }
        val writer = FutureTask { process.outputStream.use { it.write(input) } }
        try {
            Thread.startVirtualThread(output)
            Thread.startVirtualThread(writer)
            val bytes = output.get(deadline - System.nanoTime(), TimeUnit.NANOSECONDS)
            require(bytes.size <= limit) { "Comparison exceeds the local review size limit" }
            writer.get(deadline - System.nanoTime(), TimeUnit.NANOSECONDS)
            check(process.waitFor(deadline - System.nanoTime(), TimeUnit.NANOSECONDS) && process.exitValue() == 0) {
                "Git could not read the local comparison"
            }
            return bytes
        } finally {
            if (process.isAlive) {
                process.destroyForcibly()
            }
        }
    }

    fun root(): Path = Path.of(ReviewIndexParser.decode(run("rev-parse", "--show-toplevel")).trimEnd('\r', '\n')).toRealPath()
    fun requireCommit(id: String) {
        ReviewIndexParser.objectId(id)
        require(ReviewIndexParser.decode(run("cat-file", "-t", id)).trim() == "commit") { "Object is not a commit" }
    }
    fun blobs(ids: Set<String>): Map<String, String> {
        if (ids.isEmpty()) {
            return emptyMap()
        }
        val request = ids.joinToString("\n", postfix = "\n") { ReviewIndexParser.objectId(it) }
        val stream = ByteArrayInputStream(run("cat-file", "--batch", input = request.toByteArray()))
        return ids.associateWith { id ->
            val header = buildString {
                while (true) {
                    val byte = stream.read()
                    if (byte == 10) {
                        break
                    }
                    require(byte >= 0 && length < 100) { "Invalid Git batch header" }
                    append(byte.toChar())
                }
            }
            val prefix = "$id blob "
            require(header.startsWith(prefix)) { "Missing Git blob" }
            val size = header.removePrefix(prefix).toInt()
            require(size in 0 until stream.available()) { "Truncated Git blob" }
            val bytes = stream.readNBytes(size)
            require(stream.read() == 10) { "Truncated Git response" }
            normalizeReviewText(ReviewIndexParser.decode(bytes))
        }
    }

    fun diff(base: String, head: String): GitDiff {
        val options = arrayOf("--no-ext-diff", "--no-textconv", "--no-color", "--find-renames", "--no-relative",
            "--submodule=short", "--ignore-submodules=none", "--inter-hunk-context=0", base, head, "--")
        val attributes = "--attr-source=$head"
        val raw = run(attributes, "diff", "--raw", "-z", "--no-abbrev", *options)
        val (changes, unsupported) = parseRaw(raw)
        // A type transition has one raw record but two patch sections. Keep it out of both paired streams.
        val patch = run(attributes, "diff", "--patch", "--diff-filter=AMDR", "--unified=0", *options)
        return parsePatch(changes, patch, unsupported)
    }

    private fun parseRaw(bytes: ByteArray): Pair<List<GitChange>, Int> {
        if (bytes.isEmpty()) {
            return emptyList<GitChange>() to 0
        }
        val tokens = ReviewIndexParser.decode(bytes).split('\u0000')
        require(tokens.last().isEmpty()) { "Malformed Git output" }
        val changes = mutableListOf<GitChange>()
        var unsupported = 0
        var i = 0
        while (i < tokens.lastIndex) {
            val fields = tokens[i++].removePrefix(":").split(' ')
            require(fields.size == 5 && i < tokens.lastIndex) { "Malformed Git change" }
            val status = fields[4].firstOrNull() ?: throw IllegalArgumentException("Missing Git status")
            val first = ReviewIndexParser.validPath(tokens[i++])
            val second = if (status == 'R' || status == 'C') ReviewIndexParser.validPath(tokens[i++]) else first
            require(changes.size + unsupported < 10_000) { "Too many changed files" }
            if (status !in "AMDR") {
                unsupported++
                continue
            }
            fun blob(value: String): String? = if (value.all { it == '0' }) null else ReviewIndexParser.objectId(value)
            val old = blob(fields[2])
            val new = blob(fields[3])
            val supported = fields[0] in setOf("000000", "100644", "100755") &&
                fields[1] in setOf("000000", "100644", "100755")
            changes.add(GitChange(if (old == null) null else first, if (new == null) null else second, old, new, supported))
        }
        return changes to unsupported
    }

    private fun parsePatch(changes: List<GitChange>, patch: ByteArray, unsupported: Int): GitDiff {
        val hunks = mutableListOf<GitHunk>()
        var binary = 0
        var unavailable = unsupported
        // Frame by LF before decoding. A non-UTF-8 file must not discard the other files' reviews.
        val sections = patch.toString(Charsets.ISO_8859_1).splitToSequence("\ndiff --git ").iterator()
        for (change in changes) {
            require(sections.hasNext()) { "Incomplete Git patch" }
            val section = sections.next()
            if (!change.supported) {
                unavailable++
                continue
            }
            val text = try {
                ReviewIndexParser.decode(section.toByteArray(Charsets.ISO_8859_1)).replace("\r\n", "\n")
            } catch (_: CharacterCodingException) {
                unavailable++
                continue
            }
            if ('\r' in text) {
                unavailable++
            } else if (text.contains("\nBinary files ") || text.contains("\nGIT binary patch")) {
                binary++
            } else {
                val previous = hunks.size
                for (line in text.splitToSequence('\n')) {
                    val match = hunkHeader.matchEntire(line) ?: continue
                    val v = match.groupValues
                    fun range(i: Int) = ReviewRange(v[i].toInt(), v[i + 1].ifEmpty { "1" }.toInt())
                    hunks.add(GitHunk(change, range(1), range(3)))
                }
                if (previous == hunks.size) {
                    unavailable++
                }
            }
        }
        require(patch.isEmpty() || !sections.hasNext()) { "Unexpected Git patch" }
        return GitDiff(hunks, binary, unavailable)
    }

    private val hunkHeader = Regex("^@@ -(\\d+)(?:,(\\d+))? \\+(\\d+)(?:,(\\d+))? @@.*")
}
