package org.pocketnutrition.api.service

import org.springframework.http.HttpStatus

/**
 * The sender of a report or a vote, as its Vault describes it. Never a username nor an account id.
 * [audience] is the server the sender's token was made for, null when the Vault names none.
 */
data class Contributor(val code: String, val role: String, val isNew: Boolean, val audience: String? = null) {
    val isModerator: Boolean get() = role == ROLE_MODERATOR
    val isBlocked: Boolean get() = role == ROLE_BLOCKED

    companion object {
        const val ROLE_MODERATOR = "moderator"
        const val ROLE_BLOCKED = "blocked"
    }
}

/** A refusal the client can act on: `error` is a stable code, `message` a plain sentence in English. */
class ContributionRefusedException(
    val status: HttpStatus,
    val error: String,
    override val message: String,
    val retryAfterSeconds: Long? = null,
) : RuntimeException(message) {

    companion object {
        fun accountRequired() = ContributionRefusedException(
            HttpStatus.UNAUTHORIZED, "account_required", "A Vault account is needed.",
        )

        fun invalidToken() = ContributionRefusedException(
            HttpStatus.UNAUTHORIZED, "invalid_token", "The sign-in is no longer valid. Sign in again.",
        )

        fun vaultNotTrusted() = ContributionRefusedException(
            HttpStatus.FORBIDDEN, "vault_not_trusted", "This server does not accept accounts of that Vault.",
        )

        fun blocked() = ContributionRefusedException(
            HttpStatus.FORBIDDEN, "account_blocked", "This account can no longer send reports or votes.",
        )

        fun moderatorsOnly() = ContributionRefusedException(
            HttpStatus.FORBIDDEN, "moderator_required", "Only moderators can read reports.",
        )

        fun quotaExceeded(retryAfterSeconds: Long) = ContributionRefusedException(
            HttpStatus.TOO_MANY_REQUESTS, "quota_exceeded", "Too many sent for now. Try again later.", retryAfterSeconds,
        )

        fun vaultUnavailable() = ContributionRefusedException(
            HttpStatus.SERVICE_UNAVAILABLE, "vault_unavailable", "The Vault cannot be reached. Try again later.",
            retryAfterSeconds = 10,
        )
    }
}
