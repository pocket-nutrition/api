package org.pocketnutrition.api.service

import org.pocketnutrition.api.repository.ContributionRepository
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock

/** What a vote changes in the tally of its link: +1, -1 or 0 on each side. */
data class VoteDelta(val up: Int, val down: Int) {
    val isNone: Boolean get() = up == 0 && down == 0
}

/** One vote per account and per link: voting again replaces the previous vote. */
@Service
class ContributorVoteService(
    private val repository: ContributionRepository,
    private val quotaService: ContributionQuotaService,
    private val clock: Clock,
) {

    /** Must run in the transaction that updates the tally, so the vote and its count never disagree. */
    @Transactional
    fun record(contributor: Contributor?, linkKey: String, direction: String): VoteDelta {
        val cast = VoteDelta(up = countIf(direction == UP), down = countIf(direction != UP))
        if (contributor == null) return cast

        quotaService.consume(contributor, ContributionKind.VOTE)
        val previous = repository.findVote(contributor.code, linkKey)
        if (previous == direction) return VoteDelta(0, 0)
        repository.saveVote(contributor.code, linkKey, direction, clock.instant())
        if (previous == null) return cast
        return VoteDelta(up = cast.up - cast.down, down = cast.down - cast.up)
    }

    private fun countIf(condition: Boolean) = if (condition) 1 else 0

    private companion object {
        const val UP = "up"
    }
}
