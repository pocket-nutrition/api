package org.pocketnutrition.api.service

import org.pocketnutrition.api.dto.FeedbackCorrection
import org.pocketnutrition.api.dto.FeedbackReportResponse
import org.pocketnutrition.api.dto.FeedbackReportsResponse
import org.pocketnutrition.api.dto.FeedbackRequest
import org.pocketnutrition.api.model.FeedbackReport
import org.pocketnutrition.api.repository.FeedbackRepository
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.annotation.Value
import org.springframework.data.domain.PageRequest
import org.springframework.stereotype.Service
import tools.jackson.databind.ObjectMapper
import tools.jackson.module.kotlin.readValue
import java.security.MessageDigest

@Service
class FeedbackService(
    private val feedbackRepository: FeedbackRepository,
    private val ingredientResolutionService: IngredientResolutionService,
    private val quotaService: ContributionQuotaService,
    private val objectMapper: ObjectMapper,
    @param:Value("\${feedback.ip-hash-salt:}") private val ipHashSalt: String,
) {

    private val log = LoggerFactory.getLogger(FeedbackService::class.java)

    /**
     * Attach the report to the ingredient the client names by id, or else to the one its name
     * equals (the rule of POST /nutrition), or else to none; serialise the structured corrections
     * to JSON, and persist the report with the code of its sender, whose quota it uses up.
     */
    fun submit(request: FeedbackRequest, contributor: Contributor?, clientIp: String?, userAgent: String?): FeedbackReport {
        contributor?.let { quotaService.consume(it, ContributionKind.REPORT) }
        val name = request.name.trim()
        val ingredientId = request.ingredientId?.trim()?.ifEmpty { null }
            ?: resolveName(name)

        val report = FeedbackReport(
            reportedName = name,
            corrections = if (request.corrections.isEmpty()) null else objectMapper.writeValueAsString(request.corrections),
            comment = request.comment?.trim()?.ifBlank { null },
            ingredientId = ingredientId,
            resolved = ingredientId != null,
            cookingMethod = request.cookingMethod?.trim()?.ifBlank { null },
            measuredState = request.measuredState?.trim()?.ifBlank { null },
            source = request.source?.trim()?.ifBlank { null },
            // FeedbackController already rejects any non-blank value outside its allowlist. A client that
            // does not say where it is gets UNKNOWN_SOURCE_SURFACE, never a guess.
            sourceSurface = request.sourceSurface?.trim()?.ifBlank { null } ?: UNKNOWN_SOURCE_SURFACE,
            contributorCode = contributor?.code,
            // Never an address, even hashed, next to the code of an account.
            ipHash = if (contributor == null) hashIp(clientIp) else null,
            userAgent = userAgent?.take(MAX_USER_AGENT_LENGTH),
            status = "new",
        )
        return feedbackRepository.save(report).also {
            log.info(
                "Stored feedback id={} ingredient_id={} resolved={} corrections={} hasComment={}",
                it.id, it.ingredientId, it.resolved, request.corrections.size, !it.comment.isNullOrBlank(),
            )
        }
    }

    /** A report is worth keeping even when the index cannot say which ingredient it names. */
    private fun resolveName(name: String): String? = try {
        ingredientResolutionService.resolve(name)
    } catch (e: IngredientLookupException) {
        log.warn("{}: {}", e.message, e.cause?.message)
        null
    }

    /**
     * Read path of the moderators: reports for one ingredient, or all of them, newest first, without the
     * IP hash, user agent and status. `offset` is expected to be a
     * multiple of `limit` — callers only ever page forward by fixed-size increments — since it
     * is translated into a Spring Data page index (offset / limit).
     */
    fun list(ingredientId: String?, offset: Int, limit: Int): FeedbackReportsResponse {
        val pageRequest = PageRequest.of(offset / limit, limit)
        val page = if (ingredientId == null) {
            feedbackRepository.findAllByOrderByCreatedAtDesc(pageRequest)
        } else {
            feedbackRepository.findByIngredientIdOrderByCreatedAtDesc(ingredientId, pageRequest)
        }
        val reports = page.content.map { report ->
            FeedbackReportResponse(
                id = requireNotNull(report.id),
                name = report.reportedName,
                ingredientId = report.ingredientId,
                contributorCode = report.contributorCode,
                corrections = report.corrections?.let { objectMapper.readValue<List<FeedbackCorrection>>(it) } ?: emptyList(),
                comment = report.comment,
                cookingMethod = report.cookingMethod,
                measuredState = report.measuredState,
                sourceSurface = report.sourceSurface,
                createdAt = report.createdAt,
            )
        }
        return FeedbackReportsResponse(reports, page.totalElements)
    }

    // Privacy: store only a salted SHA-256 of the IP, never the raw value.
    // Returns null when no salt is configured. The quotas never use it: they count per account.
    private fun hashIp(clientIp: String?): String? {
        if (clientIp.isNullOrBlank() || ipHashSalt.isBlank()) return null
        val digest = MessageDigest.getInstance("SHA-256")
        val bytes = digest.digest((ipHashSalt + clientIp).toByteArray(Charsets.UTF_8))
        return bytes.joinToString("") { "%02x".format(it) }
    }

    companion object {
        /** Stored when a report does not say which client sent it. Never accepted from a client. */
        const val UNKNOWN_SOURCE_SURFACE = "unknown"
        private const val MAX_USER_AGENT_LENGTH = 250
    }
}
