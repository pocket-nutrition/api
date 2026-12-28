package org.pocketnutrition.api.service

import org.pocketnutrition.api.config.ContributionProperties
import org.pocketnutrition.api.repository.ContributionRepository
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.Duration

enum class ContributionKind(val code: String) { REPORT("report"), VOTE("vote") }

/** How many reports and votes one account may send, over sliding windows of an hour and a day. */
@Service
class ContributionQuotaService(
    private val repository: ContributionRepository,
    private val properties: ContributionProperties,
    private val clock: Clock,
) {

    private data class Limit(val count: Int, val window: Duration)

    /**
     * Counts one contribution, or refuses it with the time to wait. A refused one is not counted. Called
     * inside a caller's transaction, it holds that contributor's lock until the caller commits.
     */
    @Transactional
    fun consume(contributor: Contributor, kind: ContributionKind) {
        val now = clock.instant()
        repository.lock(contributor.code)
        val events = repository.eventsSince(contributor.code, kind.code, now.minus(DAY))
        val waitSeconds = limits(contributor, kind).mapNotNull { limit ->
            // The window is full while its count-th newest event is still inside: wait until that one leaves.
            events.getOrNull(limit.count - 1)
                ?.let { Duration.between(now, it.plus(limit.window)).toSeconds() + 1 }
                ?.takeIf { it > 0 }
        }.maxOrNull()
        if (waitSeconds != null) throw ContributionRefusedException.quotaExceeded(waitSeconds)
        repository.addEvent(contributor.code, kind.code, now)
    }

    private fun limits(contributor: Contributor, kind: ContributionKind): List<Limit> = when (kind) {
        ContributionKind.REPORT -> listOf(
            Limit(properties.reportsPerHour, HOUR),
            Limit(if (contributor.isNew) properties.newAccountReportsPerDay else properties.reportsPerDay, DAY),
        )
        ContributionKind.VOTE -> listOf(Limit(properties.votesPerHour, HOUR), Limit(properties.votesPerDay, DAY))
    }

    companion object {
        private val HOUR: Duration = Duration.ofHours(1)
        val DAY: Duration = Duration.ofDays(1)
    }
}
