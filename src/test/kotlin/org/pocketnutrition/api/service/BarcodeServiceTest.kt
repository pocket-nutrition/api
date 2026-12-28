package org.pocketnutrition.api.service

import co.elastic.clients.elasticsearch.ElasticsearchClient
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import org.mockito.Mock
import org.mockito.Mockito
import org.mockito.Mockito.doReturn
import org.mockito.junit.jupiter.MockitoExtension
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@ExtendWith(MockitoExtension::class)
class BarcodeServiceTest {

    @Mock
    private lateinit var esClient: ElasticsearchClient

    private lateinit var searchService: IngredientSearchService
    private lateinit var service: BarcodeService

    @BeforeEach
    fun setup() {
        // A real search service, so the barcode answer goes through the same document mapping the
        // search uses; only the Elasticsearch read is stubbed.
        searchService = Mockito.spy(IngredientSearchService(esClient))
        service = BarcodeService(searchService)
    }

    private fun stubDocument(barcode: String, doc: SearchDoc?) {
        doReturn(doc).`when`(searchService).lookupDocument("off:$barcode")
    }

    /** The Open Food Facts document behind Ristorante pizza, as index_search writes it. */
    private val ristorante = SearchDoc(
        productId = "off:4001724027430",
        productType = "off_product",
        foodGroup = "other",
        labels = listOf(LabelDoc(lang = "en", text = "Ristorante")),
        portionG = 355.0,
        packageSizeG = 355.0,
        displayUnit = "g",
        imageUrl = "https://images.openfoodfacts.org/images/products/400/172/402/7430/front_sr.16.400.jpg",
        brand = "Dr. Oetker",
        energyKcal = 213.0,
        proteinG = 8.6,
        fatG = 9.0,
        carbohydratesG = 23.0,
        fiberG = 1.8,
        sugarsG = 2.9,
        sodiumMg = 400.0,
    )

    @Test
    fun `a scanned product carries the same pack, brand and product type as the search`() {
        stubDocument("4001724027430", ristorante)

        val result = assertNotNull(service.findByBarcode("4001724027430", "fr"))

        val expected = assertNotNull(searchService.toSuggestion(ristorante, "fr")).toResponse(null)
        assertEquals(expected, result.copy(nutrition = null))
        assertEquals("off:4001724027430", result.ingredientId)
        assertEquals(355.0, result.servingG)
        assertEquals(listOf("package"), result.servingUnits.map { it.unit })
        assertEquals(355.0, result.servingUnits.single().grams)
        assertEquals("Dr. Oetker", result.brand)
        assertEquals("off_product", result.productType)
        assertEquals("other", result.foodGroup)
        assertEquals(ristorante.imageUrl, result.imageUrl)
    }

    @Test
    fun `a scanned product gets the server's eating state defaults, not a cooking method`() {
        stubDocument("4001724027430", ristorante)

        val result = assertNotNull(service.findByBarcode("4001724027430", "fr"))

        // With these null, both apps fell back to "Grillé (pesé cuit)".
        assertEquals("raw", result.typicalState)
        assertEquals("cooked", result.portionMeasuredState)
    }

    @Test
    fun `nutrition stays a per-100 g raw profile from the product's own values`() {
        stubDocument("4001724027430", ristorante)

        val nutrition = assertNotNull(service.findByBarcode("4001724027430", "fr")?.nutrition)

        assertEquals(100.0, nutrition.quantity)
        assertEquals("g", nutrition.unit)
        assertEquals("raw", nutrition.cookingMethod)
        assertEquals(213.0, nutrition.energyKcal)
        assertEquals(8.6, nutrition.proteinG)
        assertEquals("off_direct", nutrition.source)
        assertTrue(nutrition.available)
    }

    @Test
    fun `a product with no pack size falls back to 100 g and no units`() {
        val noPack = SearchDoc(
            productId = "off:3017620422003",
            productType = "off_product",
            labels = listOf(LabelDoc(lang = "fr", text = "Pâte à tartiner")),
            energyKcal = 539.0,
        )
        stubDocument("3017620422003", noPack)

        val result = assertNotNull(service.findByBarcode("3017620422003", "fr"))

        assertEquals(100.0, result.servingG)
        assertTrue(result.servingUnits.isEmpty())
        assertNull(result.brand)
        assertEquals("off_product", result.productType)
        assertEquals("raw", result.typicalState)
    }

    @Test
    fun `a drink keeps its package volume and millilitre display unit`() {
        val drink = SearchDoc(
            productId = "off:5449000000996",
            productType = "off_product",
            labels = listOf(LabelDoc(lang = "fr", text = "Coca-Cola")),
            portionG = 330.0,
            packageSizeMl = 330.0,
            displayUnit = "ml",
            brand = "Coca-Cola",
            energyKcal = 42.0,
        )
        stubDocument("5449000000996", drink)

        val result = assertNotNull(service.findByBarcode("5449000000996", "fr"))

        assertEquals("ml", result.displayUnit)
        val pack = result.servingUnits.single()
        assertEquals("package", pack.unit)
        assertEquals(330.0, pack.volumeMl)
        assertEquals(330.0, pack.grams)
    }

    @Test
    fun `the manufacturer's serving is the product's servingG, and the pack stays a unit`() {
        // Synthetic: no indexed product carries serving_size_g today. Half a pizza.
        stubDocument("4001724027430", ristorante.copy(servingSizeG = 177.5))

        val result = assertNotNull(service.findByBarcode("4001724027430", "fr"))

        assertEquals(177.5, result.servingG)
        assertEquals(listOf("package", "serving"), result.servingUnits.map { it.unit })
        assertEquals(355.0, result.servingUnits.first().grams)
    }

    @Test
    fun `a pack over the indexed portion keeps the indexed portion as servingG`() {
        // Barilla Spaghetti n°5 as indexed: a 500 g pack, portion_g 250.
        val pasta = SearchDoc(
            productId = "off:8076800195057",
            productType = "off_product",
            labels = listOf(LabelDoc(lang = "fr", text = "Spaghetti N° 5")),
            portionG = 250.0,
            packageSizeG = 500.0,
            displayUnit = "g",
            energyKcal = 359.0,
        )
        stubDocument("8076800195057", pasta)

        val result = assertNotNull(service.findByBarcode("8076800195057", "fr"))

        assertEquals(250.0, result.servingG)
        assertEquals(500.0, result.servingUnits.single().grams)
    }

    @Test
    fun `a 0 g indexed portion counts as missing, so servingG is never 0`() {
        // Coca-Cola Original Taste as indexed today: portion_g and package_size_g 0.
        val zero = SearchDoc(
            productId = "off:5449000000996",
            productType = "off_product",
            labels = listOf(LabelDoc(lang = "fr", text = "Original Taste")),
            portionG = 0.0,
            packageSizeG = 0.0,
            displayUnit = "g",
            energyKcal = 42.0,
        )
        stubDocument("5449000000996", zero)

        val result = assertNotNull(service.findByBarcode("5449000000996", "fr"))

        assertEquals(100.0, result.servingG)
        assertTrue(result.servingUnits.isEmpty())
    }

    @Test
    fun `a product without nutrient values is returned but marked unavailable`() {
        stubDocument("1111111111116", SearchDoc(productId = "off:1111111111116", productType = "off_product"))

        val result = assertNotNull(service.findByBarcode("1111111111116", "fr"))

        assertEquals(false, result.nutrition?.available)
    }

    @Test
    fun `a scanned product with one known macro is available, and the others are null`() {
        stubDocument("5410693100553", SearchDoc(productId = "off:5410693100553", productType = "off_product",
            labels = listOf(LabelDoc(lang = "en", text = "Oil")), fatG = 100.0))

        val nutrition = assertNotNull(service.findByBarcode("5410693100553", "fr")?.nutrition)

        assertTrue(nutrition.available)
        assertEquals(100.0, nutrition.fatG)
        assertNull(nutrition.energyKcal)
        assertNull(nutrition.proteinG)
        assertNull(nutrition.carbohydratesG)
    }

    @Test
    fun `an unknown barcode returns null`() {
        stubDocument("0000000000000", null)

        assertNull(service.findByBarcode("0000000000000", "fr"))
    }

    @Test
    fun `a scanned drink carries its alcohol by volume, and the grams per 100 ml in its nutrition`() {
        stubDocument("5410693100553", ristorante.copy(
            productId = "off:5410693100553", alcoholG = 6.6276, alcoholVolPct = 8.4,
        ))

        val result = assertNotNull(service.findByBarcode("5410693100553", "fr"))

        assertEquals(8.4, result.alcoholVolPct)
        assertEquals(8.4, result.nutrition?.alcoholVolPct)
        assertEquals(6.6276, result.nutrition?.alcoholG)
    }
}
