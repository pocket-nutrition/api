package org.pocketnutrition.api.service

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.mockito.kotlin.mock
import org.mockito.kotlin.verify
import org.pocketnutrition.api.config.ContributionProperties
import org.pocketnutrition.api.repository.ContributionRepository
import org.pocketnutrition.api.repository.FeedbackRepository
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset

class ContributionRetentionServiceTest {

    @Test
    fun `reports go after twelve months, quota events after a day`() {
        val feedback: FeedbackRepository = mock()
        val contributions: ContributionRepository = mock()
        val clock = Clock.fixed(Instant.parse("2026-12-27T03:40:00Z"), ZoneOffset.UTC)

        ContributionRetentionService(feedback, contributions, ContributionProperties(), clock).deleteExpired()

        verify(feedback).deleteCreatedBefore(Instant.parse("2025-12-27T03:40:00Z"))
        verify(contributions).deleteEventsBefore(Instant.parse("2026-12-26T03:40:00Z"))
    }

    @Test
    fun `a retention that would delete every report is refused at startup`() {
        assertThrows<IllegalArgumentException> { ContributionProperties(reportRetentionMonths = 0) }
        assertThrows<IllegalArgumentException> { ContributionProperties(newAccountReportsPerDay = 0) }
    }
}
