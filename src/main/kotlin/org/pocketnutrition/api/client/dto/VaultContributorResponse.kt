package org.pocketnutrition.api.client.dto

/** `GET /v1/contributor` of a Vault. Snake case on purpose, like the ML DTOs: it matches the wire. */
data class VaultContributorResponse(
    val code: String = "",
    val role: String = "",
    val is_new: Boolean = true,
    val audience: String? = null,
)
