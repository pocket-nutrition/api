package org.pocketnutrition.api.controller

import org.pocketnutrition.api.dto.FeedbackCorrection
import org.pocketnutrition.api.dto.FeedbackReportResponse
import org.pocketnutrition.api.dto.FeedbackReportsResponse
import org.pocketnutrition.api.model.FeedbackReport
import org.pocketnutrition.api.service.ContributionRefusedException
import org.pocketnutrition.api.service.Contributor
import org.pocketnutrition.api.service.ContributorService
import org.pocketnutrition.api.service.FeedbackService
import org.junit.jupiter.api.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.anyOrNull
import org.mockito.kotlin.argThat
import org.mockito.kotlin.eq
import org.mockito.kotlin.isNull
import org.mockito.kotlin.verify
import org.mockito.kotlin.verifyNoInteractions
import org.mockito.kotlin.whenever
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest
import org.springframework.http.MediaType
import org.springframework.test.context.bean.override.mockito.MockitoBean
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.post
import java.time.Instant

@WebMvcTest(FeedbackController::class)
class FeedbackControllerTest {

    @Autowired
    private lateinit var mockMvc: MockMvc

    @MockitoBean
    private lateinit var feedbackService: FeedbackService

    @MockitoBean
    private lateinit var contributorService: ContributorService

    private fun stubSave() {
        whenever(feedbackService.submit(any(), anyOrNull(), anyOrNull(), anyOrNull()))
            .thenReturn(FeedbackReport(reportedName = "poivre noir"))
    }

    @Test
    fun `POST feedback returns 201 with structured corrections`() {
        stubSave()
        mockMvc.post("/feedback") {
            contentType = MediaType.APPLICATION_JSON
            content = """{"name":"poivre noir","corrections":[{"category":"measures","code":"reference_weight","value":"5","unit":"g"},{"category":"measures","code":"serving_unit","value":"pinch"}]}"""
        }.andExpect {
            status { isCreated() }
            jsonPath("$.status") { value("received") }
        }
    }

    @Test
    fun `POST feedback returns 201 with comment only`() {
        stubSave()
        mockMvc.post("/feedback") {
            contentType = MediaType.APPLICATION_JSON
            content = """{"name":"poivre noir","corrections":[],"comment":"devrait permettre une pincée"}"""
        }.andExpect {
            status { isCreated() }
        }
    }

    @Test
    fun `POST feedback with no corrections and no comment returns 400`() {
        mockMvc.post("/feedback") {
            contentType = MediaType.APPLICATION_JSON
            content = """{"name":"poivre noir","corrections":[]}"""
        }.andExpect {
            status { isBadRequest() }
        }
    }

    @Test
    fun `POST feedback passes the ingredient id on`() {
        stubSave()
        mockMvc.post("/feedback") {
            contentType = MediaType.APPLICATION_JSON
            content = """{"name":"raisin","comment":"x","ingredientId":"grape"}"""
        }.andExpect { status { isCreated() } }

        verify(feedbackService).submit(argThat { ingredientId == "grape" }, anyOrNull(), anyOrNull(), anyOrNull())
    }

    @Test
    fun `POST feedback with an oversized ingredient id returns 400`() {
        mockMvc.post("/feedback") {
            contentType = MediaType.APPLICATION_JSON
            content = """{"name":"raisin","comment":"x","ingredientId":"${"a".repeat(201)}"}"""
        }.andExpect { status { isBadRequest() } }
    }

    @Test
    fun `POST feedback with blank name returns 400`() {
        mockMvc.post("/feedback") {
            contentType = MediaType.APPLICATION_JSON
            content = """{"name":"   ","corrections":[{"category":"measures","code":"reference_weight","value":"5"}]}"""
        }.andExpect {
            status { isBadRequest() }
        }
    }

    @Test
    fun `POST feedback with unknown code returns 400`() {
        mockMvc.post("/feedback") {
            contentType = MediaType.APPLICATION_JSON
            content = """{"name":"poivre noir","corrections":[{"category":"measures","code":"nonsense"}]}"""
        }.andExpect {
            status { isBadRequest() }
        }
    }

    @Test
    fun `POST feedback with unknown category returns 400`() {
        mockMvc.post("/feedback") {
            contentType = MediaType.APPLICATION_JSON
            content = """{"name":"poivre noir","corrections":[{"category":"bogus","code":"free"}]}"""
        }.andExpect {
            status { isBadRequest() }
        }
    }

    @Test
    fun `POST feedback with a code from a different category returns 400`() {
        mockMvc.post("/feedback") {
            contentType = MediaType.APPLICATION_JSON
            content = """{"name":"poivre noir","corrections":[{"category":"nutrition","code":"yield"}]}"""
        }.andExpect {
            status { isBadRequest() }
        }
    }

    @Test
    fun `POST feedback accepts every known sourceSurface`() {
        stubSave()
        for (surface in listOf("sandbox", "calculator", "community", "ios", "android")) {
            mockMvc.post("/feedback") {
                contentType = MediaType.APPLICATION_JSON
                content = """{"name":"poivre noir","comment":"x","sourceSurface":"$surface"}"""
            }.andExpect {
                status { isCreated() }
            }
        }
    }

    @Test
    fun `POST feedback refuses unknown as a sourceSurface, which only the server sets`() {
        mockMvc.post("/feedback") {
            contentType = MediaType.APPLICATION_JSON
            content = """{"name":"poivre noir","comment":"x","sourceSurface":"unknown"}"""
        }.andExpect {
            status { isBadRequest() }
        }
    }

    @Test
    fun `POST feedback with an unknown sourceSurface returns 400`() {
        mockMvc.post("/feedback") {
            contentType = MediaType.APPLICATION_JSON
            content = """{"name":"poivre noir","comment":"x","sourceSurface":"bogus"}"""
        }.andExpect {
            status { isBadRequest() }
        }
    }

    @Test
    fun `GET feedback returns reports for the ingredient`() {
        whenever(feedbackService.list(eq("rice"), eq(0), eq(5))).thenReturn(
            FeedbackReportsResponse(
                reports = listOf(
                    FeedbackReportResponse(
                        id = 1L,
                        name = "riz",
                        ingredientId = "rice",
                        contributorCode = "ab12",
                        corrections = listOf(FeedbackCorrection("measures", "reference_weight", "180", "g")),
                        comment = null,
                        cookingMethod = "raw",
                        measuredState = "raw",
                        sourceSurface = "community",
                        createdAt = Instant.parse("2026-01-01T00:00:00Z"),
                    ),
                ),
                total = 1,
            ),
        )
        mockMvc.get("/feedback") {
            param("ingredientId", "rice")
        }.andExpect {
            status { isOk() }
            jsonPath("$.total") { value(1) }
            jsonPath("$.reports[0].contributorCode") { value("ab12") }
            jsonPath("$.reports[0].sourceSurface") { value("community") }
            jsonPath("$.reports[0].corrections[0].code") { value("reference_weight") }
        }
    }

    @Test
    fun `GET feedback with a blank ingredientId returns 400`() {
        mockMvc.get("/feedback") {
            param("ingredientId", "  ")
        }.andExpect {
            status { isBadRequest() }
        }
    }

    @Test
    fun `GET feedback with a negative offset returns 400`() {
        mockMvc.get("/feedback") {
            param("ingredientId", "rice")
            param("offset", "-1")
        }.andExpect {
            status { isBadRequest() }
        }
    }

    @Test
    fun `GET feedback with a limit above the max returns 400`() {
        mockMvc.get("/feedback") {
            param("ingredientId", "rice")
            param("limit", "51")
        }.andExpect {
            status { isBadRequest() }
        }
    }

    @Test
    fun `POST feedback stores the report with its sender`() {
        stubSave()
        val sender = Contributor("ab12", "contributor", isNew = false)
        whenever(contributorService.forReport("Bearer pnc_token", "https://vault.example.org")).thenReturn(sender)
        mockMvc.post("/feedback") {
            contentType = MediaType.APPLICATION_JSON
            header("Authorization", "Bearer pnc_token")
            header("X-Vault-Url", "https://vault.example.org")
            content = """{"name":"poivre noir","comment":"x"}"""
        }.andExpect { status { isCreated() } }

        verify(feedbackService).submit(any(), eq(sender), anyOrNull(), anyOrNull())
    }

    @Test
    fun `POST feedback without an account is refused and nothing is stored`() {
        whenever(contributorService.forReport(anyOrNull(), anyOrNull()))
            .thenThrow(ContributionRefusedException.accountRequired())
        mockMvc.post("/feedback") {
            contentType = MediaType.APPLICATION_JSON
            content = """{"name":"poivre noir","comment":"x"}"""
        }.andExpect {
            status { isUnauthorized() }
            jsonPath("$.error") { value("account_required") }
        }
        verifyNoInteractions(feedbackService)
    }

    @Test
    fun `POST feedback above the quota says how long to wait`() {
        whenever(feedbackService.submit(any(), anyOrNull(), anyOrNull(), anyOrNull()))
            .thenThrow(ContributionRefusedException.quotaExceeded(120))
        mockMvc.post("/feedback") {
            contentType = MediaType.APPLICATION_JSON
            content = """{"name":"poivre noir","comment":"x"}"""
        }.andExpect {
            status { isTooManyRequests() }
            header { string("Retry-After", "120") }
            jsonPath("$.error") { value("quota_exceeded") }
        }
    }

    @Test
    fun `GET feedback without the moderator role is refused and reads nothing`() {
        whenever(contributorService.requireModerator(anyOrNull(), anyOrNull()))
            .thenThrow(ContributionRefusedException.moderatorsOnly())
        mockMvc.get("/feedback") { param("ingredientId", "rice") }.andExpect {
            status { isForbidden() }
            jsonPath("$.error") { value("moderator_required") }
        }
        verifyNoInteractions(feedbackService)
    }

    @Test
    fun `GET feedback without an ingredient lists every report`() {
        whenever(feedbackService.list(isNull(), eq(0), eq(5))).thenReturn(FeedbackReportsResponse(emptyList(), 0))
        mockMvc.get("/feedback").andExpect {
            status { isOk() }
            jsonPath("$.total") { value(0) }
        }
    }
}
