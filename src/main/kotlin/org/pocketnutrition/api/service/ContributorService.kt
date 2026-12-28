package org.pocketnutrition.api.service

import org.pocketnutrition.api.config.ContributionProperties
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import java.net.URI
import java.net.URISyntaxException

/** Turns the credentials of a request into a [Contributor], by asking the Vault that issued them. */
@Service
class ContributorService(
    private val vaultClient: VaultClient,
    private val properties: ContributionProperties,
) {

    /** The sender of a report, or null when none is given and the server still accepts that. */
    fun forReport(authorization: String?, vaultUrl: String?): Contributor? =
        sender(authorization, vaultUrl, properties.requireAccountForReports)

    fun forVote(authorization: String?, vaultUrl: String?): Contributor? =
        sender(authorization, vaultUrl, properties.requireAccountForVotes)

    fun requireModerator(authorization: String?, vaultUrl: String?): Contributor {
        val contributor = identify(authorization, vaultUrl) ?: throw ContributionRefusedException.accountRequired()
        if (!contributor.isModerator) throw ContributionRefusedException.moderatorsOnly()
        return contributor
    }

    private fun sender(authorization: String?, vaultUrl: String?, isRequired: Boolean): Contributor? {
        val contributor = identify(authorization, vaultUrl)
        if (contributor == null && isRequired) throw ContributionRefusedException.accountRequired()
        if (contributor?.isBlocked == true) throw ContributionRefusedException.blocked()
        return contributor
    }

    /** Null only without any credentials: a bad token is refused, never treated as no token. */
    private fun identify(authorization: String?, vaultUrl: String?): Contributor? {
        if (authorization.isNullOrBlank()) return null
        val token = authorization.trim().removePrefix(BEARER)
        // An owner key pasted here by mistake must go nowhere, not even back to its Vault.
        if (!TOKEN.matches(token)) throw ContributionRefusedException.invalidToken()
        val contributor = vaultClient.contributor(trustedOrigin(vaultUrl), token)
            ?: throw ContributionRefusedException.invalidToken()
        requireMadeForThisServer(contributor)
        return contributor
    }

    /** A token another server received, and could send here in the person's name, was made for that server. */
    private fun requireMadeForThisServer(contributor: Contributor) {
        if (contributor.audience?.lowercase() in properties.acceptedAudiences) return
        // The usual cause is an address missing from the setting, which the sender cannot tell.
        log.warn("Refused a contributor token made for '{}': not in pn.contributions.token-audiences", contributor.audience)
        throw ContributionRefusedException.invalidToken()
    }

    /** Scheme and host of a trusted Vault. Anything else is refused before any call leaves this server. */
    private fun trustedOrigin(vaultUrl: String?): String {
        val uri = try {
            URI(vaultUrl.orEmpty().trim())
        } catch (_: URISyntaxException) {
            throw ContributionRefusedException.vaultNotTrusted()
        }
        val host = uri.host?.lowercase() ?: throw ContributionRefusedException.vaultNotTrusted()
        val authority = if (uri.port == -1) host else "$host:${uri.port}"
        // Phone keyboards capitalise the first letter of an address typed by hand.
        val scheme = uri.scheme?.lowercase()
        val isAllowedScheme = scheme == "https" || (scheme == "http" && host in LOCAL_HOSTS)
        if (!isAllowedScheme || uri.userInfo != null || authority !in properties.trustedVaultHosts) {
            throw ContributionRefusedException.vaultNotTrusted()
        }
        return "$scheme://$authority"
    }

    private companion object {
        val log = LoggerFactory.getLogger(ContributorService::class.java)
        const val BEARER = "Bearer "
        val TOKEN = Regex("pnc_[A-Za-z0-9_-]{20,128}")
        val LOCAL_HOSTS = setOf("localhost", "127.0.0.1")
    }
}
