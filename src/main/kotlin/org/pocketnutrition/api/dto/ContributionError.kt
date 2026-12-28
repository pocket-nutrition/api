package org.pocketnutrition.api.dto

import io.swagger.v3.oas.annotations.media.Schema

@Schema(description = "Why a report, a vote or the list of reports was refused")
data class ContributionError(
    @Schema(
        description = "Stable code: account_required, invalid_token, vault_not_trusted, account_blocked, " +
            "moderator_required, quota_exceeded or vault_unavailable. Tolerant readers: new values may appear.",
        example = "quota_exceeded",
    )
    val error: String,
    @Schema(description = "The same reason as a plain sentence, in English")
    val message: String,
)
