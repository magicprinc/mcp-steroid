package com.jonnyzzz.mcpSteroid.review

import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path

internal object ReviewIndexParser {
    private val idPattern = Regex("[A-Za-z0-9][A-Za-z0-9_-]{0,63}")
    private val objectPattern = Regex("(?:[0-9a-f]{40}|[0-9a-f]{64})")
    private val hashPattern = Regex("[0-9a-f]{64}")

    fun parse(path: Path): ParsedIndex {
        val bytes = Files.newInputStream(path).use { it.readNBytes(2_000_001) }
        require(bytes.size <= 2_000_000) { "Index is too large" }
        val text = decode(bytes).replace("\r\n", "\n")
        require(!text.contains('\r')) { "Unsupported line ending" }
        val lines = text.split('\n')
        val start = lines.indexOf("```bridge-review-v1")
        require(start >= 0 && lines.lastIndexOf("```bridge-review-v1") == start) { "Missing or repeated index block" }
        val end = (start + 1 until lines.size).firstOrNull { lines[it] == "```" }
            ?: throw IllegalArgumentException("Unclosed index block")
        val metadata = lines.subList(start + 1, end)
        require(metadata.size >= 3) { "Incomplete index metadata" }
        fun field(i: Int, name: String): String {
            val prefix = "$name\t"
            require(metadata[i].startsWith(prefix)) { "Missing $name" }
            return metadata[i].substring(prefix.length).also { require(it.isNotBlank()) }
        }
        val root = field(0, "root")
        val base = objectId(field(1, "base"))
        val head = objectId(field(2, "head"))
        val rows = metadata.drop(3).map(::row)
        require(rows.size <= 10_000 && rows.map { it.id }.toSet().size == rows.size) { "Duplicate or excessive records" }
        val texts = linkedMapOf<String, String>()
        var current: String? = null
        var content = StringBuilder()
        fun finish() {
            val key = current ?: return
            val value = content.toString().trim()
            require(value.isNotEmpty() && texts.put(key, value) == null) { "Missing or duplicate explanation" }
        }
        for (line in lines.drop(end + 1)) {
            if (line.startsWith("## review:")) {
                finish()
                current = line.removePrefix("## review:").also { require(idPattern.matches(it)) }
                content = StringBuilder()
            } else if (current != null) {
                content.append(line).append('\n')
            }
        }
        finish()
        require(texts.keys == rows.map { it.id }.toSet()) { "Explanation IDs do not match records" }
        require(rows.all { r -> r.related.distinct().size == r.related.size && r.related.all { it in texts && it != r.id } }) {
            "Invalid related IDs"
        }
        return ParsedIndex(root, base, head, rows, texts)
    }

    private fun row(line: String): ReviewRow {
        val f = line.split('\t')
        require(f.size == 11 && idPattern.matches(f[0])) { "Invalid review record" }
        fun sidePath(s: String) = if (s == "-") null else validPath(s)
        fun sideObject(s: String) = if (s == "-") null else objectId(s)
        fun sideHash(s: String) = if (s == "-") null else s.also { require(hashPattern.matches(it)) }
        fun range(s: String): ReviewRange {
            val parts = s.split(',')
            require(parts.size == 2 && parts.all { it.matches(Regex("0|[1-9][0-9]{0,9}")) })
            val start = parts[0].toIntOrNull() ?: throw IllegalArgumentException("Invalid range")
            val count = parts[1].toIntOrNull() ?: throw IllegalArgumentException("Invalid range")
            require(count == 0 || start > 0)
            return ReviewRange(start, count)
        }
        require(f[10] == "reviewed") { "Unsupported record state" }
        val related = if (f[9] == "-") emptyList() else f[9].split(',').onEach { require(idPattern.matches(it)) }
        return ReviewRow(f[0], sidePath(f[1]), sidePath(f[2]), sideObject(f[3]), sideObject(f[4]),
            range(f[5]), range(f[6]), sideHash(f[7]), sideHash(f[8]), related)
    }

    fun validPath(value: String): String {
        require(value.isNotEmpty() && !value.startsWith('/') && !value.contains('\\') && !value.contains(':'))
        require(value.none { it.code < 32 || it.code == 127 })
        require(value.split('/').none { it.isEmpty() || it == "." || it == ".." })
        return value
    }

    fun objectId(value: String): String = value.also { require(objectPattern.matches(it)) { "Invalid object ID" } }

    fun decode(bytes: ByteArray): String = StandardCharsets.UTF_8.newDecoder()
        .onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT)
        .decode(ByteBuffer.wrap(bytes)).toString()
}
