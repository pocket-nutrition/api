package org.pocketnutrition.api.service

import org.pocketnutrition.api.dto.FeedbackCorrection
import org.pocketnutrition.api.dto.FeedbackRequest
import org.pocketnutrition.api.model.FeedbackReport
import org.pocketnutrition.api.repository.FeedbackRepository
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.mockito.Mockito.verifyNoInteractions
import org.mockito.kotlin.any
import org.mockito.kotlin.anyOrNull
import org.mockito.kotlin.eq
import org.mockito.kotlin.mock
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever
import org.springframework.data.domain.PageImpl
import org.springframework.data.domain.PageRequest
import tools.jackson.databind.json.JsonMapper
import java.time.Instant

class FeedbackServiceTest {

    private val repository: FeedbackRepository = mock()
    private val resolution: IngredientResolutionService = mock()
    private val quotas: ContributionQuotaService = mock()
    private val objectMapper = JsonMapper.builder().build()

    private fun service(salt: String = "") = FeedbackService(repository, resolution, quotas, objectMapper, salt)

    private fun echoSave() {
        whenever(repository.save(any<FeedbackReport>())).thenAnswer { it.arguments[0] as FeedbackReport }
    }

    @Test
    fun `serialises corrections to json and resolves canonical slug`() {
        whenever(resolution.resolve("poivre noir")).thenReturn("poivre_noir")
        echoSave()

        val req = FeedbackRequest(
            name = "poivre noir",
            corrections = listOf(
                FeedbackCorrection("measures", "reference_weight", "5", "g"),
                FeedbackCorrection("measures", "serving_unit", "pinch", null),
            ),
        )
        val r = service().submit(req, null, null, null)

        assertEquals("poivre_noir", r.ingredientId)
        assertTrue(r.resolved)
        assertTrue(r.corrections!!.contains("reference_weight"))
        assertTrue(r.corrections!!.contains("pinch"))
    }

    @Test
    fun `a report with an ingredient id is stored on it, whatever its name means`() {
        // "raisin" reported from the French app is grape; by name alone it could be dried raisins.
        echoSave()

        val r = service().submit(FeedbackRequest(name = "raisin", comment = "x", ingredientId = " grape "), null, null, null)

        assertEquals("grape", r.ingredientId)
        assertEquals("raisin", r.reportedName)
        assertTrue(r.resolved)
        verifyNoInteractions(resolution)
    }

    @Test
    fun `a report on a packaged product is stored on that product`() {
        echoSave()

        val r = service().submit(
            FeedbackRequest(name = "Nutella", comment = "x", ingredientId = "off:3017620422003"), null, null, null,
        )

        assertEquals("off:3017620422003", r.ingredientId)
    }

    @Test
    fun `a blank ingredient id counts as none`() {
        whenever(resolution.resolve("rice")).thenReturn("rice_white")
        echoSave()

        val r = service().submit(FeedbackRequest(name = "rice", comment = "x", ingredientId = " "), null, null, null)

        assertEquals("rice_white", r.ingredientId)
    }

    @Test
    fun `a name that matches nothing is stored without an ingredient`() {
        whenever(resolution.resolve("EAN 3017620422003")).thenReturn(null)
        echoSave()

        val r = service().submit(FeedbackRequest(name = "EAN 3017620422003", comment = "missing"), null, null, null)

        assertNull(r.ingredientId)
        assertNull(r.corrections)
        assertFalse(r.resolved)
        assertEquals("missing", r.comment)
    }

    @Test
    fun `a report is kept when its name could not be looked up`() {
        whenever(resolution.resolve("prune")).thenThrow(IngredientLookupException("prune", RuntimeException("down")))
        echoSave()

        val r = service().submit(FeedbackRequest(name = "prune", comment = "x"), null, null, null)

        assertNull(r.ingredientId)
        assertEquals("x", r.comment)
    }

    @Test
    fun `does not hash ip when no salt configured`() {
        whenever(resolution.resolve(any(), anyOrNull())).thenReturn(null)
        echoSave()

        val r = service(salt = "").submit(FeedbackRequest(name = "rice", comment = "x"), null, "1.2.3.4", "agent")

        assertNull(r.ipHash)
    }

    @Test
    fun `never stores an address, even hashed, next to the code of an account`() {
        whenever(resolution.resolve(any(), anyOrNull())).thenReturn(null)
        echoSave()
        val sender = Contributor("ab12", "contributor", isNew = false)

        val r = service(salt = "pepper").submit(FeedbackRequest(name = "rice", comment = "x"), sender, "1.2.3.4", "agent")

        assertEquals("ab12", r.contributorCode)
        assertNull(r.ipHash)
    }

    @Test
    fun `hashes ip when salt configured and never stores the raw ip`() {
        whenever(resolution.resolve(any(), anyOrNull())).thenReturn(null)
        echoSave()

        val r = service(salt = "pepper").submit(FeedbackRequest(name = "rice", comment = "x"), null, "1.2.3.4", "agent")

        assertEquals(64, r.ipHash?.length) // SHA-256 hex
        assertTrue(r.ipHash?.contains("1.2.3.4") != true)
    }

    @Test
    fun `stores unknown when the client does not say where it is`() {
        whenever(resolution.resolve(any(), anyOrNull())).thenReturn(null)
        echoSave()

        val absent = service().submit(FeedbackRequest(name = "rice", comment = "x"), null, null, null)
        val blank = service().submit(FeedbackRequest(name = "rice", comment = "x", sourceSurface = "  "), null, null, null)

        assertEquals("unknown", absent.sourceSurface)
        assertEquals("unknown", blank.sourceSurface)
    }

    @Test
    fun `stores the given source surface`() {
        whenever(resolution.resolve(any(), anyOrNull())).thenReturn(null)
        echoSave()

        val r = service().submit(FeedbackRequest(name = "rice", comment = "x", sourceSurface = "community"), null, null, null)

        assertEquals("community", r.sourceSurface)
    }

    @Test
    fun `lists reports for an ingredient with corrections parsed back to structured objects, newest first`() {
        val stored = FeedbackReport(
            reportedName = "riz",
            corrections = """[{"category":"measures","code":"reference_weight","value":"180","unit":"g"}]""",
            comment = null,
            ingredientId = "rice",
            cookingMethod = "raw",
            measuredState = "raw",
            sourceSurface = "community",
            createdAt = Instant.parse("2026-01-01T00:00:00Z"),
        ).also { it.id = 42L }
        whenever(repository.findByIngredientIdOrderByCreatedAtDesc(eq("rice"), eq(PageRequest.of(0, 5))))
            .thenReturn(PageImpl(listOf(stored), PageRequest.of(0, 5), 1))

        val result = service().list("rice", offset = 0, limit = 5)

        assertEquals(1L, result.total)
        val report = result.reports.single()
        assertEquals(42L, report.id)
        assertEquals("community", report.sourceSurface)
        val correction = report.corrections.single()
        assertEquals("measures", correction.category)
        assertEquals("reference_weight", correction.code)
        assertEquals("180", correction.value)
        assertEquals("g", correction.unit)
    }

    @Test
    fun `comment-only report lists with an empty corrections list`() {
        val stored = FeedbackReport(
            reportedName = "riz",
            corrections = null,
            comment = "devrait permettre une pincée",
            ingredientId = "rice",
            sourceSurface = "sandbox",
            createdAt = Instant.parse("2026-01-01T00:00:00Z"),
        ).also { it.id = 7L }
        whenever(repository.findByIngredientIdOrderByCreatedAtDesc(eq("rice"), eq(PageRequest.of(1, 5))))
            .thenReturn(PageImpl(listOf(stored), PageRequest.of(1, 5), 6))

        val result = service().list("rice", offset = 5, limit = 5)

        assertEquals(6L, result.total)
        val report = result.reports.single()
        assertTrue(report.corrections.isEmpty())
        assertEquals("devrait permettre une pincée", report.comment)
    }

    @Test
    fun `a report carries the code of its sender and uses their quota`() {
        echoSave()
        val sender = Contributor("ab12", "contributor", isNew = true)
        val r = service().submit(FeedbackRequest(name = "rice", comment = "x"), sender, null, null)
        assertEquals("ab12", r.contributorCode)
        verify(quotas).consume(sender, ContributionKind.REPORT)
    }

    @Test
    fun `above the quota nothing is stored`() {
        whenever(quotas.consume(any(), any())).thenThrow(ContributionRefusedException.quotaExceeded(60))
        val sender = Contributor("ab12", "contributor", isNew = true)
        assertThrows<ContributionRefusedException> {
            service().submit(FeedbackRequest(name = "rice", comment = "x"), sender, null, null)
        }
        verifyNoInteractions(repository)
    }

    @Test
    fun `without an ingredient every report is listed`() {
        whenever(repository.findAllByOrderByCreatedAtDesc(any())).thenReturn(
            PageImpl(listOf(FeedbackReport(reportedName = "riz", contributorCode = "ab12", id = 7L)), PageRequest.of(0, 5), 1),
        )
        val report = service().list(null, offset = 0, limit = 5).reports.single()
        assertEquals("riz", report.name)
        assertEquals("ab12", report.contributorCode)
    }
}
