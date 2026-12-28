package org.pocketnutrition.api.config

import org.springframework.boot.context.properties.ConfigurationProperties

/** Who may send reports and votes, how many, and how long reports are kept (`pn.contributions.*`). */
@ConfigurationProperties("pn.contributions")
data class ContributionProperties(
    /**
     * Hosts of the Vault servers whose accounts are accepted, with the port when it is not the default one.
     * A vault decides its own codes and roles, so list only servers you trust. Empty: no account is accepted.
     */
    val trustedVaults: List<String> = emptyList(),
    /**
     * Names under which people reach this server: its own host and the Food Dataset site's, which passes on the
     * token of the person signed in there. With the port when it is not the default one. A token its Vault made
     * for any other server is refused.
     */
    val tokenAudiences: List<String> = emptyList(),
    val requireAccountForReports: Boolean = true,
    val requireAccountForVotes: Boolean = true,
    /** Reports are deleted, corrections included, this many months after they were sent. */
    val reportRetentionMonths: Long = 12,
    val reportsPerHour: Int = 20,
    val reportsPerDay: Int = 50,
    /** During the first week of an account, as told by the Vault. */
    val newAccountReportsPerDay: Int = 5,
    val votesPerHour: Int = 120,
    val votesPerDay: Int = 300,
) {
    init {
        require(reportRetentionMonths >= 1) { "pn.contributions.report-retention-months must be at least 1" }
        val quotas = listOf(reportsPerHour, reportsPerDay, newAccountReportsPerDay, votesPerHour, votesPerDay)
        require(quotas.all { it >= 1 }) { "pn.contributions quotas must be at least 1" }
    }

    val trustedVaultHosts: Set<String> = hosts(trustedVaults)
    val acceptedAudiences: Set<String> = hosts(tokenAudiences)

    private fun hosts(values: List<String>) = values.map { it.trim().lowercase() }.filter { it.isNotEmpty() }.toSet()
}
