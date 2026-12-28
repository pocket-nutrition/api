package org.pocketnutrition.api.service

import org.junit.jupiter.api.Test
import org.mockito.kotlin.mock
import org.pocketnutrition.api.dto.FoodItemRequest
import org.springframework.http.MediaType
import org.springframework.test.web.client.MockRestServiceServer
import org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo
import org.springframework.test.web.client.response.MockRestResponseCreators.withServerError
import org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess
import org.springframework.web.client.RestClient
import kotlin.test.assertEquals
import kotlin.test.assertNull

class HttpMlClientServiceTest {

    private fun item(id: String) = ResolvedFoodItem(FoodItemRequest(id, 100.0, "g", "raw", "raw"), id)

    private fun answer(kcal: Double) = withSuccess(
        """{"cooking_type":"raw","ingredients":[],"result":{"energy_kcal":$kcal,"confidence":1.0}}""",
        MediaType.APPLICATION_JSON,
    )

    @Test
    fun `a failed call keeps its place in the answers`() {
        val builder = RestClient.builder().baseUrl("http://ml")
        val server = MockRestServiceServer.bindTo(builder).build()
        server.expect(requestTo("http://ml/predict")).andRespond(answer(340.0))
        server.expect(requestTo("http://ml/predict")).andRespond(withServerError())
        server.expect(requestTo("http://ml/predict")).andRespond(answer(19.0))

        val answers = HttpMlClientService(builder.build(), mock()).predict(listOf(item("a"), item("b"), item("c")))

        assertEquals(3, answers.size)
        assertEquals(340.0, answers[0]?.result?.energy_kcal)
        assertNull(answers[1])
        assertEquals(19.0, answers[2]?.result?.energy_kcal)
        server.verify()
    }
}
