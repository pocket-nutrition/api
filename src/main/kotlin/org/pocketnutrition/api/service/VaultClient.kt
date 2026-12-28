package org.pocketnutrition.api.service

import org.pocketnutrition.api.client.dto.VaultContributorResponse
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.http.HttpHeaders
import org.springframework.stereotype.Service
import org.springframework.web.client.HttpClientErrorException
import org.springframework.web.client.RestClient
import org.springframework.web.client.RestClientException

interface VaultClient {
    /** What the token proves, or null when the Vault does not know it. Throws when the Vault cannot say. */
    fun contributor(vaultOrigin: String, token: String): Contributor?
}

@Service
class HttpVaultClient(@param:Qualifier("vaultRestClient") private val restClient: RestClient) : VaultClient {

    override fun contributor(vaultOrigin: String, token: String): Contributor? {
        val body = try {
            restClient.get()
                .uri("$vaultOrigin/v1/contributor")
                .header(HttpHeaders.AUTHORIZATION, "Bearer $token")
                .retrieve()
                .body(VaultContributorResponse::class.java)
        } catch (_: HttpClientErrorException.Unauthorized) {
            return null
        } catch (e: RestClientException) {
            throw ContributionRefusedException.vaultUnavailable().apply { initCause(e) }
        }
        if (body == null || !CODE.matches(body.code) || body.role.isBlank()) {
            throw ContributionRefusedException.vaultUnavailable()
        }
        return Contributor(body.code, body.role, body.is_new, body.audience)
    }

    private companion object {
        val CODE = Regex("[0-9a-f]{32}")
    }
}
