package org.pocketnutrition.api.repository

import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable
import org.pocketnutrition.api.dto.FeedbackRequest
import org.pocketnutrition.api.dto.MappingVoteRequest
import org.pocketnutrition.api.service.ContributionRefusedException
import org.pocketnutrition.api.service.ContributionRetentionService
import org.pocketnutrition.api.service.Contributor
import org.pocketnutrition.api.service.FeedbackService
import org.pocketnutrition.api.service.IngredientResolutionService
import org.pocketnutrition.api.service.IngredientSearchService
import org.pocketnutrition.api.service.MappingVoteService
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.bean.override.mockito.MockitoBean
import java.sql.Timestamp
import java.time.Instant
import java.time.temporal.ChronoUnit
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import kotlin.test.assertEquals

/**
 * What mocks cannot prove: the migrations, the lock and the deletion, on a real PostgreSQL. CI has none, so it
 * runs only where PN_TEST_DATABASE_URL names an EMPTY database, for example jdbc:postgresql://localhost:5433/test
 * (user and password in PN_TEST_DATABASE_USER and PN_TEST_DATABASE_PASSWORD).
 */
@EnabledIfEnvironmentVariable(named = "PN_TEST_DATABASE_URL", matches = ".+")
@SpringBootTest(
    properties = [
        "spring.datasource.url=\${PN_TEST_DATABASE_URL}",
        "spring.datasource.username=\${PN_TEST_DATABASE_USER:postgres}",
        "spring.datasource.password=\${PN_TEST_DATABASE_PASSWORD:}",
        "spring.flyway.enabled=true",
        "spring.jpa.hibernate.ddl-auto=none",
        "spring.jpa.database-platform=org.hibernate.dialect.PostgreSQLDialect",
    ],
)
class ContributionDatabaseTest {

    @Autowired private lateinit var feedback: FeedbackService
    @Autowired private lateinit var votes: MappingVoteService
    @Autowired private lateinit var retention: ContributionRetentionService
    @Autowired private lateinit var jdbc: JdbcTemplate

    @MockitoBean private lateinit var nutritionCacheRepository: NutritionCacheRepository
    @MockitoBean private lateinit var ingredientResolutionService: IngredientResolutionService
    @MockitoBean private lateinit var ingredientSearchService: IngredientSearchService

    private val alice = Contributor("a".repeat(32), "contributor", isNew = true)
    private val bob = Contributor("b".repeat(32), "contributor", isNew = false)

    @BeforeEach
    fun empty() {
        jdbc.execute("TRUNCATE feedback_report, contribution_event, contributor_vote, mapping_vote_tally")
    }

    private fun report(who: Contributor) =
        feedback.submit(FeedbackRequest(name = "riz", comment = "x", ingredientId = "rice"), who, null, null)

    @Test
    fun `a burst of parallel reports stores exactly the quota`() {
        val pool = Executors.newFixedThreadPool(8)
        val accepted = pool.invokeAll(
            List(30) { Callable { try { report(alice); 1 } catch (_: ContributionRefusedException) { 0 } } },
        ).sumOf { it.get() }
        pool.shutdown()
        assertEquals(5, accepted)
        assertEquals(5, feedback.list("rice", 0, 50).total)
        assertEquals(setOf(alice.code), feedback.list(null, 0, 50).reports.map { it.contributorCode }.toSet())
    }

    @Test
    fun `one vote per account, on top of the votes cast before accounts`() {
        fun vote(who: Contributor?, direction: String) = votes.vote(MappingVoteRequest("ciqual", "9102", "raw", direction), who)
            .let { it.upvotes to it.downvotes }
        assertEquals(1 to 0, vote(null, "up"))
        assertEquals(2 to 0, vote(alice, "up"))
        assertEquals(2 to 0, vote(alice, "up"))
        assertEquals(3 to 0, vote(bob, "up"))
        assertEquals(2 to 1, vote(alice, "down"))
        assertEquals(3 to 0, vote(alice, "up"))
    }

    @Test
    fun `the daily task deletes a report older than twelve months and keeps a more recent one`() {
        val old = report(bob).id
        val recent = report(bob).id
        fun age(id: Long?, days: Long) = jdbc.update(
            "UPDATE feedback_report SET created_at = ? WHERE id = ?",
            Timestamp.from(Instant.now().minus(days, ChronoUnit.DAYS)), id,
        )
        age(old, 367)
        age(recent, 360)
        retention.deleteExpired()
        assertEquals(listOf(recent), feedback.list(null, 0, 50).reports.map { it.id })
    }
}
