package org.pocketnutrition.api.controller

/** Names the Vault that issued the token of the request. */
const val VAULT_URL_HEADER = "X-Vault-Url"

const val VAULT_TOKEN_DOC =
    "Bearer contributor token, from POST /v1/contributor-tokens of the person's Vault. Never an owner key."
const val VAULT_URL_DOC = "Address of the Vault that issued the token. It must be one this server trusts."
