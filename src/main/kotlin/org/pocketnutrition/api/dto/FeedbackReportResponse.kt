package org.pocketnutrition.api.dto

import io.swagger.v3.oas.annotations.media.Schema
import java.time.Instant

@Schema(description = "One feedback report, for moderators. The IP hash, user agent and status are never exposed here")
data class FeedbackReportResponse(
    val id: Long,
    @Schema(description = "The food name the reporter saw", example = "poivre noir")
    val name: String,
    @Schema(description = "The ingredient the report is about, or null when it names no known one", nullable = true, example = "black_pepper")
    val ingredientId: String?,
    @Schema(
        description = "Code of the sender's account, always the same for one account. Only the operator of the " +
            "Vault can tell which account it is. Null for a report sent before accounts were required.",
        nullable = true,
        example = "3f2a9c0e5b7d41c8a6e0f1b2c3d4e5f6",
    )
    val contributorCode: String?,
    @Schema(description = "Structured corrections attached to this report (may be empty for a comment-only report)")
    val corrections: List<FeedbackCorrection>,
    val comment: String?,
    val cookingMethod: String?,
    val measuredState: String?,
    @Schema(
        description = "Which client surface this report came from, or unknown when the client did not say. " +
            "Tolerant readers: new values may appear.",
        example = "community",
    )
    val sourceSurface: String,
    val createdAt: Instant,
)

@Schema(description = "A page of feedback reports")
data class FeedbackReportsResponse(
    val reports: List<FeedbackReportResponse>,
    @Schema(description = "Total number of reports for this query, for deciding whether to offer 'load more'")
    val total: Long,
)
