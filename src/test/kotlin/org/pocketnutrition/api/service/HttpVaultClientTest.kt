package org.pocketnutrition.api.service

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.test.web.client.MockRestServiceServer
import org.springframework.test.web.client.ResponseCreator
import org.springframework.test.web.client.match.MockRestRequestMatchers.header
import org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo
import org.springframework.test.web.client.response.MockRestResponseCreators.withStatus
import org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess
import org.springframework.web.client.RestClient
import kotlin.test.assertEquals
import kotlin.test.assertNull

class HttpVaultClientTest {

    private val code = "0123456789abcdef0123456789abcdef"

    private fun ask(answer: ResponseCreator): Contributor? {
        val builder = RestClient.builder()
        val server = MockRestServiceServer.bindTo(builder).build()
        server.expect(requestTo("https://vault.example.org/v1/contributor"))
            .andExpect(header("Authorization", "Bearer pnc_x")).andRespond(answer)
        return HttpVaultClient(builder.build()).contributor("https://vault.example.org", "pnc_x")
    }

    private fun json(body: String) = withSuccess(body, MediaType.APPLICATION_JSON)

    @Test
    fun `reads the code, the role, whether the account is new and the server the token is for`() {
        assertEquals(
            Contributor(code, "moderator", isNew = false, "api.example.org"),
            ask(json("""{"code":"$code","role":"moderator","is_new":false,"audience":"api.example.org"}""")),
        )
    }

    @Test
    fun `a vault that names no server is not guessed for`() {
        listOf("", ""","audience":null""").forEach {
            assertNull(ask(json("""{"code":"$code","role":"contributor","is_new":false$it}"""))?.audience)
        }
    }

    @Test
    fun `an unknown or expired token is nobody`() {
        assertNull(ask(withStatus(HttpStatus.UNAUTHORIZED)))
    }

    @Test
    fun `any other answer means try again later, never an anonymous sender`() {
        listOf(
            withStatus(HttpStatus.SERVICE_UNAVAILABLE), withStatus(HttpStatus.NOT_FOUND), json("{}"),
            json("""{"code":"not a code","role":"moderator","is_new":false}"""),
        ).forEach {
            assertEquals("vault_unavailable", assertThrows<ContributionRefusedException> { ask(it) }.error)
        }
    }
}
