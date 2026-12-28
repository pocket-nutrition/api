package org.pocketnutrition.api.service

import org.junit.jupiter.api.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.eq
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever
import org.pocketnutrition.api.repository.ContributionRepository
import java.time.Clock
import kotlin.test.assertEquals

class ContributorVoteServiceTest {

    private val repository: ContributionRepository = mock()
    private val quotas: ContributionQuotaService = mock()
    private val service = ContributorVoteService(repository, quotas, Clock.systemUTC())
    private val alice = Contributor("aaa", "contributor", isNew = false)

    private fun previously(direction: String?) =
        whenever(repository.findVote("aaa", "mapping:ciqual:9102:raw")).thenReturn(direction)

    private fun vote(direction: String) = service.record(alice, "mapping:ciqual:9102:raw", direction)

    @Test
    fun `a first vote adds one`() {
        previously(null)
        assertEquals(VoteDelta(1, 0), vote("up"))
        assertEquals(VoteDelta(0, 1), vote("down"))
    }

    @Test
    fun `the opposite vote replaces the first one`() {
        previously("up")
        assertEquals(VoteDelta(-1, 1), vote("down"))
        previously("down")
        assertEquals(VoteDelta(1, -1), vote("up"))
    }

    @Test
    fun `the same vote again changes nothing but uses the quota`() {
        previously("up")
        assertEquals(VoteDelta(0, 0), vote("up"))
        verify(repository, never()).saveVote(any(), any(), any(), any())
        verify(quotas).consume(eq(alice), eq(ContributionKind.VOTE))
    }
}
