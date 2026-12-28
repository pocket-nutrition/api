package org.pocketnutrition.api.service

import org.pocketnutrition.api.config.ContributionProperties
import org.pocketnutrition.api.repository.ContributionRepository
import org.pocketnutrition.api.repository.FeedbackRepository
import org.slf4j.LoggerFactory
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Service
import java.time.Clock
import java.time.ZoneOffset

/** Deletes reports once their retention has passed, corrections included, and quota events after a day. */
@Service
class ContributionRetentionService(
    private val feedbackRepository: FeedbackRepository,
    private val contributionRepository: ContributionRepository,
    private val properties: ContributionProperties,
    private val clock: Clock,
) {

    private val log = LoggerFactory.getLogger(ContributionRetentionService::class.java)

    @Scheduled(cron = "\${pn.contributions.retention-cron}", zone = "UTC")
    fun deleteExpired() {
        val now = clock.instant()
        val reportCutoff = now.atZone(ZoneOffset.UTC).minusMonths(properties.reportRetentionMonths).toInstant()
        val reports = feedbackRepository.deleteCreatedBefore(reportCutoff)
        contributionRepository.deleteEventsBefore(now.minus(ContributionQuotaService.DAY))
        log.info("Deleted {} feedback reports older than {} months", reports, properties.reportRetentionMonths)
    }
}
