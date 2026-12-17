package com.jonnyzzz.mcpSteroid.review

import java.nio.file.Path

internal enum class ReviewSide { OLD, NEW }

internal data class ViewerComparison(
    val root: Path,
    val base: String,
    val head: String,
    val oldPath: String?,
    val newPath: String?,
    val oldText: String?,
    val newText: String?,
    val selectedSide: ReviewSide,
    val selectedLine: Int,
)

internal data class ReviewLocation(val side: ReviewSide, val path: String, val blobId: String, val line: Int)
internal data class ReviewExplanation(val id: String, val text: String, val relatedIds: List<String>, val location: ReviewLocation)
internal data class ReviewCounts(val reviewed: Int, val omitted: Int, val binary: Int, val unavailable: Int)
internal data class ValidatedReview(val selected: ReviewExplanation, val explanations: Map<String, ReviewExplanation>, val counts: ReviewCounts)

internal data class ReviewRange(val start: Int, val count: Int) {
    fun contains(line: Int): Boolean = count > 0 && line >= start && line.toLong() < start.toLong() + count
}

internal data class ReviewRow(
    val id: String, val oldPath: String?, val newPath: String?, val oldBlob: String?, val newBlob: String?,
    val oldRange: ReviewRange, val newRange: ReviewRange, val oldHash: String?, val newHash: String?,
    val related: List<String>,
)

internal data class ParsedIndex(val root: String, val base: String, val head: String, val rows: List<ReviewRow>, val texts: Map<String, String>)
