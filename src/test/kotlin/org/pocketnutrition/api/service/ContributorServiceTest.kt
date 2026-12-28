package org.pocketnutrition.api.service

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.mockito.kotlin.any
import org.mockito.kotlin.mock
import org.mockito.kotlin.verifyNoInteractions
import org.mockito.kotlin.whenever
import org.pocketnutrition.api.config.ContributionProperties
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ContributorServiceTest {

    private val vault: VaultClient = mock()
    private val url = "https://vault.example.org"
    private val token = "pnc_" + "a".repeat(43)
    private val bearer = "Bearer $token"

    private fun service(isRequired: Boolean = true) = ContributorService(
        vault,
        ContributionProperties(
            trustedVaults = listOf("vault.example.org", "localhost:8200"),
            tokenAudiences = listOf("API.example.org", "dataset.example.org"),
            requireAccountForReports = isRequired,
            requireAccountForVotes = isRequired,
        ),
    )

    private fun answers(role: String, audience: String? = "api.example.org") =
        whenever(vault.contributor(url, token)).thenReturn(Contributor("ab12", role, isNew = false, audience))

    private fun refusal(block: () -> Unit) = assertThrows<ContributionRefusedException> { block() }.error

    @Test
    fun `the vault says who sends the report`() {
        answers("contributor")
        assertEquals("ab12", service().forReport(bearer, url)?.code)
        assertEquals("ab12", service().forVote(bearer, "$url/")?.code)
        assertEquals("ab12", service().forVote(bearer, "Https://Vault.Example.org")?.code)
    }

    @Test
    fun `without an account a report or a vote is refused once accounts are required`() {
        assertEquals("account_required", refusal { service().forReport(null, null) })
        assertEquals("account_required", refusal { service().forVote(null, null) })
        assertNull(service(isRequired = false).forReport(null, null))
    }

    @Test
    fun `a bad token is refused even while accounts are optional`() {
        whenever(vault.contributor(url, token)).thenReturn(null)
        assertEquals("invalid_token", refusal { service(isRequired = false).forReport(bearer, url) })
    }

    @Test
    fun `a token made for another server is refused, whatever its role`() {
        listOf("evil.example", "api.example.org.evil.example", "api.example.org:8443", "", null).forEach {
            answers("moderator", it)
            assertEquals("invalid_token", refusal { service(isRequired = false).forReport(bearer, url) }, "for: $it")
            assertEquals("invalid_token", refusal { service().forVote(bearer, url) }, "for: $it")
            assertEquals("invalid_token", refusal { service().requireModerator(bearer, url) }, "for: $it")
        }
    }

    @Test
    fun `a token made for any name of this server is accepted`() {
        listOf("api.example.org", "dataset.example.org").forEach {
            answers("contributor", it)
            assertEquals("ab12", service().forVote(bearer, url)?.code)
        }
    }

    @Test
    fun `an owner key is refused without being sent anywhere`() {
        assertEquals("invalid_token", refusal { service().forReport("Bearer pnv_" + "a".repeat(43), url) })
        verifyNoInteractions(vault)
    }

    @Test
    fun `a blocked account can neither report nor vote`() {
        answers("blocked")
        assertEquals("account_blocked", refusal { service().forReport(bearer, url) })
        assertEquals("account_blocked", refusal { service().forVote(bearer, url) })
    }

    @Test
    fun `only moderators read reports, whatever the settings`() {
        assertEquals("account_required", refusal { service(isRequired = false).requireModerator(null, null) })
        answers("contributor")
        assertEquals("moderator_required", refusal { service().requireModerator(bearer, url) })
        answers("blocked")
        assertEquals("moderator_required", refusal { service().requireModerator(bearer, url) })
        answers("moderator")
        assertEquals("ab12", service().requireModerator(bearer, url).code)
    }

    @Test
    fun `a vault that is not trusted is never called`() {
        listOf(
            null, "", "vault.example.org", "http://vault.example.org", "https://evil.example",
            "https://vault.example.org.evil.example", "https://vault.example.org@evil.example",
            "https://evil.example#vault.example.org", "https://vault.example.org:8443", "https://user@vault.example.org",
            "file://vault.example.org", "https://localhost",
        ).forEach { assertEquals("vault_not_trusted", refusal { service().forReport(bearer, it) }, "url: $it") }
        verifyNoInteractions(vault)
    }

    @Test
    fun `a listed local vault may use plain http`() {
        whenever(vault.contributor(any(), any())).thenReturn(Contributor("ab12", "contributor", isNew = true, "api.example.org"))
        assertEquals(true, service().forReport(bearer, "http://localhost:8200")?.isNew)
    }
}
