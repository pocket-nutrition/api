package org.pocketnutrition.api.service

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.mockito.kotlin.any
import org.mockito.kotlin.doAnswer
import org.mockito.kotlin.mock
import org.pocketnutrition.api.config.ContributionProperties
import org.pocketnutrition.api.repository.ContributionRepository
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneOffset
import kotlin.test.assertEquals

class ContributionQuotaServiceTest {

    private var now: Instant = Instant.parse("2026-12-27T10:00:00Z")
    private val clock = object : Clock() {
        override fun getZone() = ZoneOffset.UTC
        override fun withZone(zone: java.time.ZoneId?) = this
        override fun instant() = now
    }
    private val events = mutableListOf<Triple<String, String, Instant>>()
    private val repository: ContributionRepository = mock {
        on { eventsSince(any(), any(), any()) } doAnswer { call ->
            events.filter { it.first == call.arguments[0] && it.second == call.arguments[1] && it.third > call.arguments[2] as Instant }
                .map { it.third }.sortedDescending()
        }
        on { addEvent(any(), any(), any()) } doAnswer { call ->
            events.add(Triple(call.getArgument(0), call.getArgument(1), call.getArgument(2)))
            Unit
        }
    }
    private val service = ContributionQuotaService(repository, ContributionProperties(), clock)
    private val regular = Contributor("aaa", "contributor", isNew = false)
    private val newcomer = Contributor("bbb", "contributor", isNew = true)

    private fun send(who: Contributor, kind: ContributionKind, times: Int, every: Duration = Duration.ofSeconds(1)) =
        repeat(times) { service.consume(who, kind); now += every }

    private fun waitOf(who: Contributor, kind: ContributionKind): Long? =
        assertThrows<ContributionRefusedException> { service.consume(who, kind) }.retryAfterSeconds

    @Test
    fun `a new account sends five reports a day, the sixth is refused`() {
        send(newcomer, ContributionKind.REPORT, 5)
        assertEquals(24 * 3600L - 5 + 1, waitOf(newcomer, ContributionKind.REPORT))
        now += Duration.ofHours(24)
        service.consume(newcomer, ContributionKind.REPORT)
    }

    @Test
    fun `an older account sends twenty reports an hour and fifty a day`() {
        send(regular, ContributionKind.REPORT, 20)
        assertEquals(3600L - 20 + 1, waitOf(regular, ContributionKind.REPORT))
        now += Duration.ofHours(1)
        send(regular, ContributionKind.REPORT, 20)
        now += Duration.ofHours(1)
        send(regular, ContributionKind.REPORT, 10)
        now += Duration.ofHours(1)
        assertThrows<ContributionRefusedException> { service.consume(regular, ContributionKind.REPORT) }
    }

    @Test
    fun `votes have their own quota, the same for a new account`() {
        send(newcomer, ContributionKind.REPORT, 5)
        send(newcomer, ContributionKind.VOTE, 120)
        assertThrows<ContributionRefusedException> { service.consume(newcomer, ContributionKind.VOTE) }
    }

    @Test
    fun `accounts do not share a quota, and a refusal does not count`() {
        send(newcomer, ContributionKind.REPORT, 5)
        repeat(10) { waitOf(newcomer, ContributionKind.REPORT) }
        assertEquals(5, events.size)
        service.consume(regular, ContributionKind.REPORT)
    }
}
