package org.pocketnutrition.api.controller

import org.pocketnutrition.api.dto.ContributionError
import org.pocketnutrition.api.dto.FeedbackReportsResponse
import org.pocketnutrition.api.dto.FeedbackRequest
import org.pocketnutrition.api.service.ContributorService
import org.pocketnutrition.api.service.FeedbackService
import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.Parameter
import io.swagger.v3.oas.annotations.media.Content
import io.swagger.v3.oas.annotations.media.Schema
import io.swagger.v3.oas.annotations.responses.ApiResponse
import io.swagger.v3.oas.annotations.responses.ApiResponses
import io.swagger.v3.oas.annotations.tags.Tag
import jakarta.servlet.http.HttpServletRequest
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestHeader
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController

@Tag(name = "Feedback", description = "Reports on ingredient data quality: sent with a Vault account, read by moderators only")
@RestController
@RequestMapping("/feedback")
class FeedbackController(
    private val feedbackService: FeedbackService,
    private val contributorService: ContributorService,
) {

    @Operation(summary = "Submit structured corrections and/or a comment about an ingredient")
    @ApiResponses(
        ApiResponse(responseCode = "201", description = "Feedback received"),
        ApiResponse(responseCode = "400", description = "No corrections and no comment, unknown category/code, or oversized input"),
        ApiResponse(
            responseCode = "401", description = "No account (account_required) or a token that is no longer valid (invalid_token)",
            content = [Content(schema = Schema(implementation = ContributionError::class))],
        ),
        ApiResponse(
            responseCode = "403", description = "Blocked account (account_blocked) or a Vault this server does not trust (vault_not_trusted)",
            content = [Content(schema = Schema(implementation = ContributionError::class))],
        ),
        ApiResponse(
            responseCode = "429", description = "Above the quota of the account; Retry-After gives the wait in seconds",
            content = [Content(schema = Schema(implementation = ContributionError::class))],
        ),
        ApiResponse(
            responseCode = "503", description = "The Vault cannot be reached (vault_unavailable)",
            content = [Content(schema = Schema(implementation = ContributionError::class))],
        ),
    )
    @PostMapping
    fun submit(
        @RequestBody request: FeedbackRequest,
        @Parameter(description = VAULT_TOKEN_DOC)
        @RequestHeader(HttpHeaders.AUTHORIZATION, required = false) authorization: String?,
        @Parameter(description = VAULT_URL_DOC, example = "https://vault.pocketnutrition.org")
        @RequestHeader(VAULT_URL_HEADER, required = false) vaultUrl: String?,
        httpRequest: HttpServletRequest,
    ): ResponseEntity<Map<String, String>> {
        val name = request.name.trim()
        if (name.isBlank() || name.length > MAX_NAME_LENGTH) return ResponseEntity.badRequest().build()

        if ((request.ingredientId?.trim()?.length ?: 0) > MAX_INGREDIENT_ID_LENGTH) return ResponseEntity.badRequest().build()

        val comment = request.comment?.trim().orEmpty()
        if (comment.length > MAX_COMMENT_LENGTH) return ResponseEntity.badRequest().build()

        // A report must carry at least one structured correction OR a non-blank comment.
        if (request.corrections.isEmpty() && comment.isBlank()) return ResponseEntity.badRequest().build()
        if (request.corrections.size > MAX_CORRECTIONS) return ResponseEntity.badRequest().build()
        val sourceSurface = request.sourceSurface?.trim()
        if (!sourceSurface.isNullOrBlank() && sourceSurface !in ALLOWED_SOURCE_SURFACES) return ResponseEntity.badRequest().build()
        for (c in request.corrections) {
            // The code must belong to its declared category (rejects malformed-but-plausible payloads).
            val codes = CODES_BY_CATEGORY[c.category] ?: return ResponseEntity.badRequest().build()
            if (c.code !in codes) return ResponseEntity.badRequest().build()
            if ((c.value?.length ?: 0) > MAX_VALUE_LENGTH) return ResponseEntity.badRequest().build()
            if ((c.unit?.length ?: 0) > MAX_UNIT_LENGTH) return ResponseEntity.badRequest().build()
        }

        val contributor = contributorService.forReport(authorization, vaultUrl)
        feedbackService.submit(request, contributor, clientIp(httpRequest), httpRequest.getHeader("User-Agent"))
        return ResponseEntity.status(HttpStatus.CREATED).body(mapOf("status" to "received"))
    }

    @Operation(summary = "List feedback reports, newest first, for one ingredient or for all. Moderators only")
    @ApiResponses(
        ApiResponse(responseCode = "200", description = "The reports, without the IP hash, user agent and status"),
        ApiResponse(responseCode = "400", description = "Blank ingredientId, or offset/limit out of range"),
        ApiResponse(
            responseCode = "401", description = "No account (account_required) or a token that is no longer valid (invalid_token)",
            content = [Content(schema = Schema(implementation = ContributionError::class))],
        ),
        ApiResponse(
            responseCode = "403", description = "Not a moderator (moderator_required) or a Vault this server does not trust (vault_not_trusted)",
            content = [Content(schema = Schema(implementation = ContributionError::class))],
        ),
        ApiResponse(
            responseCode = "503", description = "The Vault cannot be reached (vault_unavailable)",
            content = [Content(schema = Schema(implementation = ContributionError::class))],
        ),
    )
    @GetMapping
    fun list(
        @Parameter(description = "Only the reports on this ingredient. Omitted, every report")
        @RequestParam(required = false) ingredientId: String?,
        @RequestParam(defaultValue = "0") offset: Int,
        @RequestParam(defaultValue = "5") limit: Int,
        @Parameter(description = VAULT_TOKEN_DOC)
        @RequestHeader(HttpHeaders.AUTHORIZATION, required = false) authorization: String?,
        @Parameter(description = VAULT_URL_DOC, example = "https://vault.pocketnutrition.org")
        @RequestHeader(VAULT_URL_HEADER, required = false) vaultUrl: String?,
    ): ResponseEntity<FeedbackReportsResponse> {
        contributorService.requireModerator(authorization, vaultUrl)
        if (ingredientId != null && ingredientId.isBlank()) return ResponseEntity.badRequest().build()
        if (offset < 0 || limit < 1 || limit > MAX_LIST_LIMIT) return ResponseEntity.badRequest().build()

        return ResponseEntity.ok(feedbackService.list(ingredientId, offset, limit))
    }

    // Cloudflare forwards the real client IP; Traefik trusts it. Fall back to the proxy chain / remote addr.
    private fun clientIp(req: HttpServletRequest): String? =
        req.getHeader("CF-Connecting-IP")?.takeIf { it.isNotBlank() }
            ?: req.getHeader("X-Forwarded-For")?.split(",")?.firstOrNull()?.trim()?.takeIf { it.isNotBlank() }
            ?: req.remoteAddr

    companion object {
        private const val MAX_NAME_LENGTH = 200
        private const val MAX_INGREDIENT_ID_LENGTH = 200
        private const val MAX_COMMENT_LENGTH = 2000
        private const val MAX_VALUE_LENGTH = 200
        private const val MAX_UNIT_LENGTH = 20
        private const val MAX_CORRECTIONS = 20
        private const val MAX_LIST_LIMIT = 50

        // Known client surfaces. A report without one is stored as "unknown" by FeedbackService;
        // "unknown" itself is not accepted here, so it always means the client did not say.
        private val ALLOWED_SOURCE_SURFACES = setOf("sandbox", "calculator", "community", "ios", "android")

        // Allowed specific-error codes per category — mirrors the sandbox feedbackCatalog.ts.
        private val CODES_BY_CATEGORY: Map<String, Set<String>> = mapOf(
            "nutrition" to setOf("energy", "protein", "fat", "carbs", "fiber", "other_nutrient"),
            "identity" to setOf("name_fr", "name_en", "aliases", "food_group", "wrong_ingredient"),
            "measures" to setOf("reference_weight", "serving_unit", "display_unit", "serving_mode", "density"),
            "cooking" to setOf("yield", "cooking_method", "raw_cooked"),
            "other" to setOf("free"),
        )
    }
}
