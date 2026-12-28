package org.pocketnutrition.api.repository

import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Repository
import java.sql.Timestamp
import java.time.Instant

/** The quota events and the current votes of each contributor code. */
@Repository
class ContributionRepository(private val jdbc: JdbcTemplate) {

    /** Until the transaction ends, no other request of this contributor passes: a burst is counted one by one. */
    fun lock(contributorCode: String) {
        jdbc.query("SELECT pg_advisory_xact_lock(hashtextextended(?, 0))", { _ -> }, contributorCode)
    }

    /** Newest first. */
    fun eventsSince(contributorCode: String, kind: String, since: Instant): List<Instant> = jdbc.query(
        "SELECT created_at FROM contribution_event WHERE contributor_code = ? AND kind = ? AND created_at > ? " +
            "ORDER BY created_at DESC",
        { row, _ -> row.getTimestamp(1).toInstant() },
        contributorCode, kind, Timestamp.from(since),
    )

    fun addEvent(contributorCode: String, kind: String, at: Instant) {
        jdbc.update(
            "INSERT INTO contribution_event (contributor_code, kind, created_at) VALUES (?, ?, ?)",
            contributorCode, kind, Timestamp.from(at),
        )
    }

    fun deleteEventsBefore(cutoff: Instant): Int =
        jdbc.update("DELETE FROM contribution_event WHERE created_at < ?", Timestamp.from(cutoff))

    fun findVote(contributorCode: String, linkKey: String): String? = jdbc.query(
        "SELECT direction FROM contributor_vote WHERE contributor_code = ? AND link_key = ?",
        { row, _ -> row.getString(1) },
        contributorCode, linkKey,
    ).firstOrNull()

    fun saveVote(contributorCode: String, linkKey: String, direction: String, at: Instant) {
        jdbc.update(
            "INSERT INTO contributor_vote (contributor_code, link_key, direction, updated_at) VALUES (?, ?, ?, ?) " +
                "ON CONFLICT (contributor_code, link_key) DO UPDATE SET direction = EXCLUDED.direction, " +
                "updated_at = EXCLUDED.updated_at",
            contributorCode, linkKey, direction, Timestamp.from(at),
        )
    }
}
