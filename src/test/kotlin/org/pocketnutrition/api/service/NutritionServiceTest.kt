package org.pocketnutrition.api.service

import co.elastic.clients.elasticsearch.ElasticsearchClient
import org.pocketnutrition.api.client.dto.MlIngredientResult
import org.pocketnutrition.api.client.dto.MlNutritionalResult
import org.pocketnutrition.api.client.dto.MlPredictionResponse
import org.pocketnutrition.api.dto.FoodItemRequest
import org.pocketnutrition.api.dto.NutritionalProfileResponse
import org.pocketnutrition.api.model.CachedNutritionResult
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import org.mockito.InjectMocks
import org.mockito.Mock
import org.mockito.Mockito.mock
import org.mockito.Mockito.never
import org.mockito.Mockito.times
import org.mockito.Mockito.verify
import org.mockito.Mockito.verifyNoInteractions
import org.mockito.Mockito.`when`
import org.mockito.junit.jupiter.MockitoExtension
import org.mockito.kotlin.any
import org.mockito.kotlin.argumentCaptor
import org.mockito.kotlin.eq

@ExtendWith(MockitoExtension::class)
class NutritionServiceTest {

    @Mock private lateinit var cacheService: CacheService
    @Mock private lateinit var mlClientService: MlClientService
    @Mock private lateinit var ingredientResolutionService: IngredientResolutionService
    @Mock private lateinit var ingredientSearchService: IngredientSearchService
    @InjectMocks private lateinit var nutritionService: NutritionService

    // Use 100 g so the per-100g scale factor is 1 and cached values equal response values.
    private val chickenRequest = FoodItemRequest("chicken", 100.0, "g", "grilled", "raw")

    private fun stubResolution(name: String, result: String? = null) {
        `when`(ingredientResolutionService.resolve(name, null)).thenReturn(result)
    }

    private fun mlResponse(
        energyKcal: Double? = 165.0,
        proteinG: Double? = 31.0,
        fatG: Double? = 3.6,
        carbsG: Double? = 0.0,
        fiberG: Double? = null,
        confidence: Double = 0.87,
        cookingType: String = "grilled",
    ) = MlPredictionResponse(
        cooking_type = cookingType,
        cooking_duration_min = null,
        ingredients = emptyList(),
        result = MlNutritionalResult(
            energy_kcal = energyKcal, protein_g = proteinG, fat_g = fatG,
            carbohydrates_g = carbsG, fiber_g = fiberG,
            water_g = null, sugars_g = null, calcium_mg = null, iron_mg = null,
            magnesium_mg = null, sodium_mg = null, vitamin_c_mg = null,
            saturated_fat_g = null, monounsaturated_fat_g = null, polyunsaturated_fat_g = null,
            cholesterol_mg = null, potassium_mg = null, phosphorus_mg = null, zinc_mg = null,
            vitamin_a_ug = null, vitamin_d_ug = null, vitamin_b6_mg = null, vitamin_b12_ug = null,
            niacin_mg = null, confidence = confidence,
        ),
    )

    private fun cachedChicken(energyKcal: Double = 165.0, source: String = "ml") = CachedNutritionResult(
        id = "chicken::grilled::raw", name = "chicken", cookingMethod = "grilled",
        energyKcal = energyKcal, proteinG = 31.0, fatG = 3.6,
        carbohydratesG = 0.0, fiberG = null, waterG = null, sugarsG = null,
        calciumMg = null, ironMg = null, magnesiumMg = null, sodiumMg = null,
        vitaminCMg = null, saturatedFatG = null, monounsaturatedFatG = null,
        polyunsaturatedFatG = null, cholesterolMg = null, potassiumMg = null,
        phosphorusMg = null, zincMg = null, vitaminAUg = null, vitaminDUg = null,
        vitaminB6Mg = null, vitaminB12Ug = null, niacinMg = null, confidence = 0.9,
        source = source,
    )

    @Test
    fun `a volume uses the Knowledge density of the measured state`() {
        val milk = FoodItemRequest("milk", 200.0, "ml", "raw", "raw", ingredientId = "milk")
        `when`(ingredientSearchService.densityFor("milk", "raw")).thenReturn(1.03)
        `when`(cacheService.find("milk", "raw", "raw")).thenReturn(null)
        `when`(mlClientService.predict(any())).thenReturn(listOf(mlResponse()))

        nutritionService.getNutrition(listOf(milk))

        val captor = argumentCaptor<List<ResolvedFoodItem>>()
        verify(mlClientService).predict(captor.capture())
        assertEquals(206.0, captor.firstValue.single().effectiveWeightG, 0.001)
    }

    @Test
    fun `a volume without a known density is unavailable, not weighed at 1 g per ml`() {
        val rice = FoodItemRequest("rice", 250.0, "ml", "boiled", "cooked", ingredientId = "rice_white")
        `when`(ingredientSearchService.densityFor("rice_white", "cooked")).thenReturn(null)

        val result = nutritionService.getNutrition(listOf(rice))

        assertEquals(false, result.single().available)
        assertEquals("unavailable", result.single().source)
        verifyNoInteractions(mlClientService, cacheService)
    }

    @Test
    fun `returns cached result scaled to quantity without calling ML`() {
        stubResolution("chicken")
        `when`(cacheService.find("chicken", "grilled", "raw")).thenReturn(cachedChicken())

        val result = nutritionService.getNutrition(listOf(chickenRequest))

        assertEquals(1, result.size)
        assertEquals("cache", result[0].source)
        // per-100g × (100g / 100) = same value
        assertEquals(165.0, result[0].energyKcal)
        verifyNoInteractions(mlClientService)
    }

    @Test
    fun `cache miss goes to ML for a Ciqual ingredient`() {
        stubResolution("chicken")
        `when`(cacheService.find("chicken", "grilled", "raw")).thenReturn(null)
        val resolvedChicken = ResolvedFoodItem(chickenRequest, "chicken")
        `when`(mlClientService.predict(listOf(resolvedChicken))).thenReturn(listOf(mlResponse()))

        val result = nutritionService.getNutrition(listOf(chickenRequest))

        assertEquals(1, result.size)
        assertEquals("ml", result[0].source)
        assertEquals(0.87, result[0].confidence)
        val captor = argumentCaptor<CachedNutritionResult>()
        verify(cacheService).store(captor.capture())
        // Stored value must be per-100g (scale=1 for 100g, so same as ML value)
        assertEquals(165.0, captor.firstValue.energyKcal!!, 0.001)
        assertEquals("ml", captor.firstValue.source)
    }

    @Test
    fun `OFF product bypasses ML and cache, forcing cookingMethod to raw`() {
        val offRequest = FoodItemRequest(null, 100.0, "g", "grilled", "raw", ingredientId = "off:1234567890123")
        val offDoc = SearchDoc(
            productType = "off_product",
            energyKcal = 250.0, proteinG = 5.0, fatG = 12.0, carbohydratesG = 30.0,
        )
        `when`(ingredientSearchService.fetchDocument("off:1234567890123")).thenReturn(offDoc)

        val result = nutritionService.getNutrition(listOf(offRequest))

        assertEquals(1, result.size)
        assertEquals("off_direct", result[0].source)
        assertEquals("raw", result[0].cookingMethod)
        assertEquals(1.0, result[0].confidence)
        assertEquals(true, result[0].available)
        assertEquals(250.0, result[0].energyKcal!!, 0.001)
        verifyNoInteractions(mlClientService)
        verifyNoInteractions(cacheService)
    }

    @Test
    fun `OFF product in ml applies its per-100 label values to the volume, with no density`() {
        val beer = FoodItemRequest(null, 750.0, "ml", "raw", "raw", ingredientId = "off:5410693100553")
        val offDoc = SearchDoc(productType = "off_product", energyKcal = 76.0)
        `when`(ingredientSearchService.fetchDocument("off:5410693100553")).thenReturn(offDoc)
        `when`(ingredientSearchService.densityFor("off:5410693100553", "raw")).thenReturn(null)

        val result = nutritionService.getNutrition(listOf(beer))

        assertEquals("off_direct", result.single().source)
        assertEquals(true, result.single().available)
        assertEquals(570.0, result.single().energyKcal!!, 0.001)
        verifyNoInteractions(mlClientService, cacheService)
    }

    @Test
    fun `OFF product in ml ignores a density, since its label values are already per 100 ml`() {
        val drink = FoodItemRequest(null, 200.0, "ml", "raw", "raw", ingredientId = "off:1111111111111")
        val offDoc = SearchDoc(productType = "off_product", energyKcal = 50.0)
        `when`(ingredientSearchService.fetchDocument("off:1111111111111")).thenReturn(offDoc)
        `when`(ingredientSearchService.densityFor("off:1111111111111", "raw")).thenReturn(1.2)

        val result = nutritionService.getNutrition(listOf(drink))

        assertEquals(100.0, result.single().energyKcal!!, 0.001)
    }

    @Test
    fun `OFF product with no macro data is marked unavailable despite full confidence`() {
        val offRequest = FoodItemRequest(null, 100.0, "g", "raw", "raw", ingredientId = "off:0000000000000")
        val offDoc = SearchDoc(productType = "off_product")
        `when`(ingredientSearchService.fetchDocument("off:0000000000000")).thenReturn(offDoc)

        val result = nutritionService.getNutrition(listOf(offRequest))

        assertEquals(1, result.size)
        assertEquals("off_direct", result[0].source)
        assertEquals(1.0, result[0].confidence)
        assertEquals(false, result[0].available)
        verifyNoInteractions(mlClientService)
        verifyNoInteractions(cacheService)
    }

    @Test
    fun `mixed Ciqual and OFF items only send the Ciqual item to ML`() {
        val offRequest = FoodItemRequest(null, 100.0, "g", "grilled", "raw", ingredientId = "off:1234567890123")
        val offDoc = SearchDoc(productType = "off_product", energyKcal = 250.0, proteinG = 5.0)
        stubResolution("chicken")
        `when`(cacheService.find("chicken", "grilled", "raw")).thenReturn(null)
        `when`(ingredientSearchService.fetchDocument("off:1234567890123")).thenReturn(offDoc)
        // findOffDoc's lookups for the Ciqual item: bare id, then the off:-prefixed fallback.
        `when`(ingredientSearchService.fetchDocument("chicken")).thenReturn(null)
        `when`(ingredientSearchService.fetchDocument("off:chicken")).thenReturn(null)
        val resolvedChicken = ResolvedFoodItem(chickenRequest, "chicken")
        `when`(mlClientService.predict(listOf(resolvedChicken))).thenReturn(listOf(mlResponse()))

        val result = nutritionService.getNutrition(listOf(chickenRequest, offRequest))

        assertEquals(2, result.size)
        assertEquals("ml", result[0].source)
        assertEquals("off_direct", result[1].source)
        assertEquals("raw", result[1].cookingMethod)
        val captor = argumentCaptor<List<ResolvedFoodItem>>()
        verify(mlClientService).predict(captor.capture())
        assertEquals(1, captor.firstValue.size)
        assertEquals("chicken", captor.firstValue[0].ingredientId)
    }

    @Test
    fun `Ciqual item with no matching search document still falls through to ML`() {
        stubResolution("chicken")
        `when`(cacheService.find("chicken", "grilled", "raw")).thenReturn(null)
        `when`(ingredientSearchService.fetchDocument("chicken")).thenReturn(null)
        val resolvedChicken = ResolvedFoodItem(chickenRequest, "chicken")
        `when`(mlClientService.predict(listOf(resolvedChicken))).thenReturn(listOf(mlResponse()))

        val result = nutritionService.getNutrition(listOf(chickenRequest))

        assertEquals(1, result.size)
        assertEquals("ml", result[0].source)
    }

    @Test
    fun `resolution resolves name to canonical ingredient ID`() {
        stubResolution("chicken breast", "poulet_filet")
        val breastRequest = FoodItemRequest("chicken breast", 100.0, "g", "grilled", "raw")
        `when`(cacheService.find("poulet_filet", "grilled", "raw")).thenReturn(
            cachedChicken().copy(id = "poulet_filet::grilled::raw", name = "chicken breast")
        )

        val result = nutritionService.getNutrition(listOf(breastRequest))

        assertEquals(1, result.size)
        assertEquals("cache", result[0].source)
        assertEquals("chicken breast", result[0].name)
        verifyNoInteractions(mlClientService)
    }

    @Test
    fun `returns unavailable when cache miss and ML returns nothing`() {
        stubResolution("chicken")
        `when`(cacheService.find("chicken", "grilled", "raw")).thenReturn(null)
        val resolvedChicken = ResolvedFoodItem(chickenRequest, "chicken")
        `when`(mlClientService.predict(listOf(resolvedChicken))).thenReturn(emptyList())

        val result = nutritionService.getNutrition(listOf(chickenRequest))

        assertEquals(1, result.size)
        assertEquals("unavailable", result[0].source)
        assertEquals(0.0, result[0].confidence)
    }

    @Test
    fun `handles mixed cache hits and misses in correct order`() {
        val riceRequest = FoodItemRequest("rice", 100.0, "g", "boiled", "raw")
        stubResolution("chicken")
        stubResolution("rice")
        `when`(cacheService.find("chicken", "grilled", "raw")).thenReturn(cachedChicken())
        `when`(cacheService.find("rice", "boiled", "raw")).thenReturn(null)
        val resolvedRice = ResolvedFoodItem(riceRequest, "rice")
        val mlRice = mlResponse(energyKcal = 130.0, proteinG = 2.7, fatG = 0.3,
            carbsG = 28.0, fiberG = 0.4, confidence = 0.75, cookingType = "boiled")
        `when`(mlClientService.predict(listOf(resolvedRice))).thenReturn(listOf(mlRice))

        val result = nutritionService.getNutrition(listOf(chickenRequest, riceRequest))

        assertEquals(2, result.size)
        assertEquals("cache", result[0].source)
        assertEquals("ml", result[1].source)
        assertEquals(0.75, result[1].confidence)
        assertNotNull(result[1].fiberG)
    }

    @Test
    fun `ML result below confidence threshold marks available as false`() {
        stubResolution("chicken")
        `when`(cacheService.find("chicken", "grilled", "raw")).thenReturn(null)
        val resolvedChicken = ResolvedFoodItem(chickenRequest, "chicken")
        `when`(mlClientService.predict(listOf(resolvedChicken))).thenReturn(listOf(mlResponse(confidence = 0.55)))

        val result = nutritionService.getNutrition(listOf(chickenRequest))

        assertEquals(1, result.size)
        assertEquals("ml", result[0].source)
        assertEquals(false, result[0].available)
    }

    @Test
    fun `ML result with null result field maps to unavailable values`() {
        stubResolution("chicken")
        val nullResultResponse = MlPredictionResponse(
            cooking_type = "grilled", cooking_duration_min = null, ingredients = emptyList(), result = null,
        )
        `when`(cacheService.find("chicken", "grilled", "raw")).thenReturn(null)
        val resolvedChicken = ResolvedFoodItem(chickenRequest, "chicken")
        `when`(mlClientService.predict(listOf(resolvedChicken))).thenReturn(listOf(nullResultResponse))

        val result = nutritionService.getNutrition(listOf(chickenRequest))

        assertEquals(1, result.size)
        assertEquals(listOf(null, null, null, null), result[0].coreValues())
        assertEquals(0.0, result[0].confidence)
        assertEquals("unavailable", result[0].source)
        assertEquals(false, result[0].available)
    }

    @Test
    fun `ML result flagging an unknown ingredient is unavailable even above the confidence threshold`() {
        stubResolution("chicken")
        `when`(cacheService.find("chicken", "grilled", "raw")).thenReturn(null)
        val resolvedChicken = ResolvedFoodItem(chickenRequest, "chicken")
        val unknownIngredient = mlResponse(confidence = 0.7).copy(
            ingredients = listOf(MlIngredientResult(ingredient_id = "chicken", weight_g = 100.0, unknown = true)),
        )
        `when`(mlClientService.predict(listOf(resolvedChicken))).thenReturn(listOf(unknownIngredient))

        val result = nutritionService.getNutrition(listOf(chickenRequest))

        assertEquals(false, result[0].available)
    }

    @Test
    fun `ML response without a result is not written to the cache`() {
        stubResolution("chicken")
        val nullResultResponse = MlPredictionResponse(
            cooking_type = "grilled", cooking_duration_min = null, ingredients = emptyList(), result = null,
        )
        `when`(cacheService.find("chicken", "grilled", "raw")).thenReturn(null)
        val resolvedChicken = ResolvedFoodItem(chickenRequest, "chicken")
        `when`(mlClientService.predict(listOf(resolvedChicken))).thenReturn(listOf(nullResultResponse))

        nutritionService.getNutrition(listOf(chickenRequest))

        verify(cacheService, never()).store(any())
    }

    @Test
    fun `cache hit propagates original source field`() {
        stubResolution("chicken")
        `when`(cacheService.find("chicken", "grilled", "raw")).thenReturn(cachedChicken(source = "off_direct"))

        val result = nutritionService.getNutrition(listOf(chickenRequest))

        assertEquals("off_direct", result[0].source)
        verifyNoInteractions(mlClientService)
    }

    @Test
    fun `item unit multiplies quantity by portion_g before ML call`() {
        val bananaRequest = FoodItemRequest("banana", 1.0, "item", "raw", "raw")
        stubResolution("banana")
        `when`(ingredientSearchService.fetchDocument("banana")).thenReturn(SearchDoc(portionG = 120.0))
        // findOffDoc's off:-prefixed fallback lookup, since this doc's productType isn't off_product.
        `when`(ingredientSearchService.fetchDocument("off:banana")).thenReturn(null)
        `when`(cacheService.find("banana", "raw", "raw")).thenReturn(null)
        // effectiveWeightG = 1 * 120 = 120g → same scale as 100g request
        val resolvedBanana = ResolvedFoodItem(bananaRequest, "banana", effectiveWeightG = 120.0)
        `when`(mlClientService.predict(listOf(resolvedBanana))).thenReturn(listOf(mlResponse(energyKcal = 89.0, proteinG = 1.1, fatG = 0.3, carbsG = 23.0, confidence = 0.9)))

        val result = nutritionService.getNutrition(listOf(bananaRequest))

        assertEquals(1, result.size)
        assertEquals("item", result[0].unit)
        assertEquals(1.0, result[0].quantity)
        assertEquals(89.0, result[0].energyKcal!!, 0.01)
    }

    // --- An item nobody knows the weight of is unavailable, not 1 g ---

    private fun assertItemUnavailable(ingredientId: String) {
        val request = FoodItemRequest(null, 2.0, "item", "raw", "raw", ingredientId = ingredientId)

        val result = nutritionService.getNutrition(listOf(request)).single()

        assertEquals("unavailable", result.source)
        assertEquals(false, result.available)
        assertEquals(2.0, result.quantity)
        assertEquals("item", result.unit)
        verifyNoInteractions(mlClientService, cacheService)
    }

    @Test
    fun `an item of an ingredient without a portion weight is unavailable`() {
        `when`(ingredientSearchService.fetchDocument("dogfish")).thenReturn(
            SearchDoc(productType = "ingredient", energyKcal = 90.0, states = mapOf("raw" to StateMetaDoc(densityGMl = 1.0))),
        )

        assertItemUnavailable("dogfish")
    }

    @Test
    fun `an item of a food that has no document is unavailable`() {
        assertItemUnavailable("unknown_fruit")
    }

    @Test
    fun `an ingredient without a portion weight still answers when it is weighed`() {
        val request = FoodItemRequest(null, 100.0, "g", "raw", "raw", ingredientId = "dogfish")
        `when`(ingredientSearchService.fetchDocument("dogfish")).thenReturn(SearchDoc(productType = "ingredient"))
        `when`(mlClientService.predict(any())).thenReturn(listOf(mlResponse()))

        assertEquals("ml", nutritionService.getNutrition(listOf(request)).single().source)
    }

    @Test
    fun `an item of an ingredient with only a cooked portion weighs that portion`() {
        val doc = SearchDoc(productType = "ingredient", states = mapOf("cooked" to StateMetaDoc(portionG = 120.0)))
        val request = FoodItemRequest(null, 2.0, "item", "raw", "raw", ingredientId = "couscous")
        `when`(ingredientSearchService.fetchDocument("couscous")).thenReturn(doc)
        `when`(mlClientService.predict(any())).thenReturn(listOf(mlResponse()))

        nutritionService.getNutrition(listOf(request))

        verify(mlClientService).predict(listOf(ResolvedFoodItem(request, "couscous", effectiveWeightG = 240.0, hasCiqualMapping = true)))
    }

    // --- One item of a product is its "1 Part" ---

    private val pizza = SearchDoc(
        productId = "off:4001724027430", productType = "off_product", labels = listOf(LabelDoc("en", "Pizza")),
        displayUnit = "g", energyKcal = 200.0, portionG = 355.0, packageSizeG = 355.0, servingSizeG = 177.5,
    )

    private fun energyOf(ingredientId: String, quantity: Double = 1.0): Double =
        nutritionService.getNutrition(listOf(FoodItemRequest(null, quantity, "item", "raw", "raw", ingredientId = ingredientId)))
            .single().energyKcal!!

    @Test
    fun `an item of a product weighs the manufacturer's serving, not the pack`() {
        `when`(ingredientSearchService.fetchDocument("off:4001724027430")).thenReturn(pizza)

        assertEquals(355.0, energyOf("off:4001724027430"), 0.01)
    }

    @Test
    fun `an item of a product sent as a bare barcode is found too`() {
        `when`(ingredientSearchService.fetchDocument("4001724027430")).thenReturn(null)
        `when`(ingredientSearchService.fetchDocument("off:4001724027430")).thenReturn(pizza)

        assertEquals(355.0, energyOf("4001724027430"), 0.01)
    }

    @Test
    fun `more items than the pack holds is a valid quantity`() {
        `when`(ingredientSearchService.fetchDocument("off:4001724027430")).thenReturn(pizza)

        assertEquals(355.0 * 2.4, energyOf("off:4001724027430", quantity = 2.4), 0.01)
    }

    @Test
    fun `an item of a product weighs the servingG of its search answer`() {
        val search = IngredientSearchService(mock(ElasticsearchClient::class.java))
        val products = listOf(
            pizza,
            pizza.copy(servingSizeG = null),
            pizza.copy(servingSizeG = 0.0, portionG = 0.0, packageSizeG = 0.0),
            pizza.copy(servingSizeG = null, portionG = null, packageSizeG = null, displayUnit = null),
            pizza.copy(displayUnit = "ml", portionG = 250.0, packageSizeG = null, packageSizeMl = 1000.0, servingSizeG = 200.0),
        )

        products.forEach { doc ->
            `when`(ingredientSearchService.fetchDocument("off:4001724027430")).thenReturn(doc)
            val servingG = search.toSuggestion(doc, "en")!!.toResponse(null).servingG!!
            assertEquals(servingG * 2.0, energyOf("off:4001724027430"), 0.01)
        }
    }

    // --- A failed lookup is not an unknown food ---

    @Test
    fun `an item whose document could not be read is unavailable, even when the next lookup works`() {
        `when`(ingredientSearchService.fetchDocument("off:4001724027430"))
            .thenThrow(RuntimeException("timeout")).thenReturn(pizza)

        val result = nutritionService.getNutrition(
            listOf(FoodItemRequest(null, 1.0, "item", "raw", "raw", ingredientId = "off:4001724027430")),
        ).single()

        assertEquals("unavailable", result.source)
        assertEquals(false, result.available)
        verifyNoInteractions(mlClientService)
    }

    @Test
    fun `a failed lookup of one item leaves the others answered`() {
        `when`(ingredientSearchService.fetchDocument("off:1")).thenThrow(RuntimeException("timeout"))
        `when`(ingredientSearchService.fetchDocument("off:4001724027430")).thenReturn(pizza)

        val results = nutritionService.getNutrition(
            listOf("off:1", "off:4001724027430").map { FoodItemRequest(null, 1.0, "item", "raw", "raw", ingredientId = it) },
        )

        assertEquals(listOf(false, true), results.map { it.available })
        assertEquals(355.0, results[1].energyKcal!!, 0.01)
    }

    // --- Alcohol ---

    @Test
    fun `an OFF beer returns its alcohol in grams for the bottle and its percentage as published`() {
        val bottle = FoodItemRequest(null, 750.0, "ml", "raw", "raw", ingredientId = "off:5410693100553")
        val offDoc = SearchDoc(productType = "off_product", energyKcal = 76.0, alcoholG = 6.6276, alcoholVolPct = 8.4)
        `when`(ingredientSearchService.fetchDocument("off:5410693100553")).thenReturn(offDoc)

        val result = nutritionService.getNutrition(listOf(bottle)).single()

        assertEquals(49.7, result.alcoholG!!, 0.05)
        assertEquals(8.4, result.alcoholVolPct)
    }

    @Test
    fun `an ingredient takes its grams from ML and its percentage from its document, unscaled`() {
        val beer = FoodItemRequest("beer", 250.0, "g", "raw", "raw", ingredientId = "beer")
        `when`(ingredientSearchService.fetchDocument("beer"))
            .thenReturn(SearchDoc(productType = "ingredient", alcoholG = 3.9, alcoholVolPct = 5.03))
        val ml = mlResponse().let { it.copy(result = it.result!!.copy(alcohol_g = 9.75)) }
        `when`(mlClientService.predict(any())).thenReturn(listOf(ml))

        val result = nutritionService.getNutrition(listOf(beer)).single()

        assertEquals(9.75, result.alcoholG)
        assertEquals(5.03, result.alcoholVolPct)
        val captor = argumentCaptor<CachedNutritionResult>()
        verify(cacheService).store(captor.capture())
        assertEquals(3.9, captor.firstValue.alcoholG!!, 0.001)
    }

    @Test
    fun `a cached answer scales its alcohol and still carries the percentage`() {
        val beer = FoodItemRequest("beer", 250.0, "g", "raw", "raw", ingredientId = "beer")
        `when`(ingredientSearchService.fetchDocument("beer"))
            .thenReturn(SearchDoc(productType = "ingredient", alcoholVolPct = 5.03))
        `when`(cacheService.find("beer", "raw", "raw")).thenReturn(cachedChicken().copy(alcoholG = 3.9))

        val result = nutritionService.getNutrition(listOf(beer)).single()

        assertEquals(9.75, result.alcoholG!!, 0.001)
        assertEquals(5.03, result.alcoholVolPct)
    }

    @Test
    fun `alcohol nobody published is null and a published zero is zero`() {
        fun off(id: String) = FoodItemRequest(null, 100.0, "g", "raw", "raw", ingredientId = id)
        `when`(ingredientSearchService.fetchDocument("off:1"))
            .thenReturn(SearchDoc(productType = "off_product", energyKcal = 250.0))
        `when`(ingredientSearchService.fetchDocument("off:2"))
            .thenReturn(SearchDoc(productType = "off_product", energyKcal = 1.0, alcoholG = 0.0, alcoholVolPct = 0.0))

        val (unknown, zero) = nutritionService.getNutrition(listOf(off("off:1"), off("off:2")))

        assertEquals(null, unknown.alcoholG)
        assertEquals(null, unknown.alcoholVolPct)
        assertEquals(0.0, zero.alcoholG)
        assertEquals(0.0, zero.alcoholVolPct)
    }

    // --- Unknown energy, protein, fat and carbohydrate are null, never 0 ---

    private fun NutritionalProfileResponse.coreValues() = listOf(energyKcal, proteinG, fatG, carbohydratesG)

    private fun offItem(id: String) = FoodItemRequest(null, 200.0, "g", "raw", "raw", ingredientId = id)

    @Test
    fun `an OFF product answers null for each value its entry lacks, and keeps a published zero`() {
        `when`(ingredientSearchService.fetchDocument("off:5410693100553"))
            .thenReturn(SearchDoc(productType = "off_product", energyKcal = 76.0, fatG = 0.0, proteinG = Double.NaN))

        val result = nutritionService.getNutrition(listOf(offItem("off:5410693100553"))).single()

        assertEquals(listOf(152.0, null, 0.0, null), result.coreValues())
        assertEquals(true, result.available)
    }

    @Test
    fun `an OFF product is available as soon as one of the four values is known`() {
        val docs = listOf(
            SearchDoc(productType = "off_product", energyKcal = 1.0), SearchDoc(productType = "off_product", proteinG = 1.0),
            SearchDoc(productType = "off_product", fatG = 1.0), SearchDoc(productType = "off_product", carbohydratesG = 1.0),
            SearchDoc(productType = "off_product", energyKcal = Double.NaN, sodiumMg = 5.0),
        )
        docs.forEachIndexed { i, doc -> `when`(ingredientSearchService.fetchDocument("off:$i")).thenReturn(doc) }

        val results = nutritionService.getNutrition(docs.indices.map { offItem("off:$it") })

        assertEquals(listOf(true, true, true, true, false), results.map { it.available })
        assertEquals(listOf(null, null, null, null), results.last().coreValues())
    }

    @Test
    fun `a value the model does not know is null in the answer and in the cache`() {
        val quark = FoodItemRequest("quark", 200.0, "g", "raw", "raw", ingredientId = "quark_cheese")
        `when`(mlClientService.predict(any()))
            .thenReturn(listOf(mlResponse(energyKcal = 140.0, proteinG = 24.0, fatG = null, carbsG = 0.0)))

        val result = nutritionService.getNutrition(listOf(quark)).single()

        assertEquals(listOf(140.0, 24.0, null, 0.0), result.coreValues())
        assertEquals(true, result.available)
        val captor = argumentCaptor<CachedNutritionResult>()
        verify(cacheService).store(captor.capture())
        assertEquals(12.0, captor.firstValue.proteinG)
        assertEquals(null, captor.firstValue.fatG)
        assertEquals(0.0, captor.firstValue.carbohydratesG)
    }

    @Test
    fun `a cached unknown value stays null`() {
        val quark = FoodItemRequest("quark", 200.0, "g", "raw", "raw", ingredientId = "quark_cheese")
        `when`(cacheService.find("quark_cheese", "raw", "raw")).thenReturn(cachedChicken().copy(fatG = null))

        val result = nutritionService.getNutrition(listOf(quark)).single()

        assertEquals(listOf(330.0, 62.0, null, 0.0), result.coreValues())
    }

    @Test
    fun `an unavailable item answers null for the four values, not zeros`() {
        val rice = FoodItemRequest("rice", 250.0, "ml", "boiled", "cooked", ingredientId = "rice_white")
        `when`(ingredientSearchService.densityFor("rice_white", "cooked")).thenReturn(null)

        val result = nutritionService.getNutrition(listOf(rice)).single()

        assertEquals("unavailable", result.source)
        assertEquals(false, result.available)
        assertEquals(listOf(null, null, null, null), result.coreValues())
    }

    // ── Name resolution ───────────────────────────

    @Test
    fun `the language of an item is used to resolve its name`() {
        `when`(ingredientResolutionService.resolve("raisin", "en")).thenReturn("dried_raisin")
        `when`(mlClientService.predict(any())).thenReturn(listOf(mlResponse()))

        nutritionService.getNutrition(listOf(FoodItemRequest("raisin", 100.0, "g", "raw", "raw", lang = "en")))

        val captor = argumentCaptor<List<ResolvedFoodItem>>()
        verify(mlClientService).predict(captor.capture())
        assertEquals("dried_raisin", captor.firstValue.single().ingredientId)
    }

    @Test
    fun `an ingredient id sent as the name keeps working`() {
        stubResolution("rice_white")
        `when`(mlClientService.predict(any())).thenReturn(listOf(mlResponse()))

        nutritionService.getNutrition(listOf(FoodItemRequest("rice_white", 100.0, "g", "raw", "raw")))

        val captor = argumentCaptor<List<ResolvedFoodItem>>()
        verify(mlClientService).predict(captor.capture())
        assertEquals("rice_white", captor.firstValue.single().ingredientId)
    }

    @Test
    fun `a name that could not be looked up is unavailable, not taken for an ingredient id`() {
        // "prune" in French is a plum, but the ingredient whose id is "prune" is the dried fruit.
        `when`(ingredientResolutionService.resolve("prune", "fr"))
            .thenThrow(IngredientLookupException("prune", RuntimeException("down")))

        for (unit in listOf("g", "ml", "item")) {
            val r = nutritionService.getNutrition(listOf(FoodItemRequest("prune", 100.0, unit, "raw", "raw", lang = "fr")))
            assertEquals("unavailable", r.single().source)
            assertEquals("prune", r.single().name)
        }
        verifyNoInteractions(mlClientService)
    }

    // ── One failed model call ──────────────────────────────────

    @Test
    fun `a food whose model call failed is unavailable and the others keep their own values`() {
        `when`(mlClientService.predict(any()))
            .thenReturn(listOf(mlResponse(energyKcal = 340.0), null, mlResponse(energyKcal = 19.0)))

        val foods = listOf("tome", "rice_white", "belgian_endive")
        val r = nutritionService.getNutrition(foods.map { FoodItemRequest(it, 100.0, "g", "raw", "raw", ingredientId = it) })

        assertEquals(foods, r.map { it.name })
        assertEquals(listOf(340.0, null, 19.0), r.map { it.energyKcal })
        assertEquals(listOf(true, false, true), r.map { it.available })
        assertEquals("unavailable", r[1].source)

        // A wrong pairing would also poison the cache.
        val stored = argumentCaptor<CachedNutritionResult>()
        verify(cacheService, times(2)).store(stored.capture())
        assertEquals(listOf("tome" to 340.0, "belgian_endive" to 19.0), stored.allValues.map { it.name to it.energyKcal })
    }
}
