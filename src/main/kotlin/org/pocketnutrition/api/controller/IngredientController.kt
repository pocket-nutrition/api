package org.pocketnutrition.api.controller

import org.pocketnutrition.api.dto.FoodItemRequest
import org.pocketnutrition.api.dto.IngredientDetailResponse
import org.pocketnutrition.api.dto.IngredientSuggestionWithNutrition
import org.pocketnutrition.api.dto.SUPPORTED_COOKING_METHODS
import org.pocketnutrition.api.dto.SUPPORTED_UNITS
import org.pocketnutrition.api.service.BarcodeService
import org.pocketnutrition.api.service.IngredientSearchService
import org.pocketnutrition.api.service.NutritionService
import org.pocketnutrition.api.service.toResponse
import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.Parameter
import io.swagger.v3.oas.annotations.responses.ApiResponse
import io.swagger.v3.oas.annotations.responses.ApiResponses
import io.swagger.v3.oas.annotations.tags.Tag
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController

@Tag(name = "Ingredients", description = "Ingredient search and barcode lookup")
@RestController
@RequestMapping("/ingredients")
class IngredientController(
    private val ingredientSearchService: IngredientSearchService,
    private val nutritionService: NutritionService,
    private val barcodeService: BarcodeService,
) {

    @Operation(
        summary = "Search ingredients as you type",
        description = "Returns matching suggestions. When quantity + cooking_method are provided, " +
            "each suggestion except recipes also includes its nutritional profile, the one POST /nutrition " +
            "answers for the same food and quantity."
    )
    @ApiResponses(
        ApiResponse(responseCode = "200", description = "Matching ingredient suggestions"),
        ApiResponse(responseCode = "400", description = "Blank query, unsupported unit or unsupported cooking method")
    )
    @GetMapping("/search")
    fun search(
        @Parameter(description = "Search query", required = true)
        @RequestParam q: String,
        @Parameter(description = "Preferred language code (fr, en)")
        @RequestParam(required = false) lang: String?,
        @Parameter(description = "Max results to return (1–50, default 10)")
        @RequestParam(defaultValue = "10") limit: Int,
        @Parameter(description = "Quantity for nutritional enrichment — requires cooking_method")
        @RequestParam(required = false) quantity: Double?,
        @Parameter(
            description = "Unit of quantity: 'g' (default), 'ml' or 'item'. As in POST /nutrition, an item is the " +
                "ingredient's portion or one serving of a product, and a suggestion whose weight is unknown is " +
                "answered as unavailable. Any other value is refused, even without a quantity.",
        )
        @RequestParam(required = false, defaultValue = "g") unit: String,
        @Parameter(
            description = "Cooking method, needed for the nutritional profile: 'raw', 'boiled', 'steamed', 'grilled', " +
                "'roasted', 'fried' or 'cooked'. Any other value is refused, even without a quantity.",
        )
        @RequestParam(name = "cooking_method", required = false) cookingMethod: String?,
        @Parameter(description = "Whether quantity is before or after cooking")
        @RequestParam(name = "measured_state", required = false, defaultValue = "raw") measuredState: String,
    ): ResponseEntity<List<IngredientSuggestionWithNutrition>> {
        if (q.isBlank()) return ResponseEntity.badRequest().build()
        if (unit !in SUPPORTED_UNITS) return ResponseEntity.badRequest().build()
        if (cookingMethod != null && cookingMethod !in SUPPORTED_COOKING_METHODS) return ResponseEntity.badRequest().build()
        val clampedLimit = limit.coerceIn(1, 50)
        val (termCount, suggestions) = ingredientSearchService.search(q, lang, clampedLimit)

        if (quantity != null && cookingMethod != null) {
            // Recipes are composite — nutrition is computed per component card client-side.
            val enrichable = suggestions.filter { it.productType != "recipe" }
            val nutritionResults = nutritionService.getNutrition(
                enrichable.map { suggestion ->
                    FoodItemRequest(
                        name = suggestion.label,
                        quantity = quantity,
                        unit = unit,
                        cookingMethod = cookingMethod,
                        measuredState = measuredState,
                        ingredientId = suggestion.ingredientId,
                    )
                },
            )
            val nutritionById = enrichable.mapIndexed { i, s -> s.ingredientId to nutritionResults.getOrNull(i) }.toMap()
            return ResponseEntity.ok()
                .header("X-Segment-Count", termCount.toString())
                .body(suggestions.map { it.toResponse(nutritionById[it.ingredientId]) })
        }

        return ResponseEntity.ok()
            .header("X-Segment-Count", termCount.toString())
            .body(suggestions.map { it.toResponse(null) })
    }

    @Operation(
        summary = "Get full reference detail for one ingredient",
        description = "Returns the knowledge-base detail behind one ingredient or product — name, " +
            "food group, reference weight, serving units, and reference nutrition per 100 g. Used to " +
            "show current known values alongside a correction form (e.g. the feedback dialog), and to log " +
            "a food known only by its id: it carries the portion, yields and components of a search result.",
    )
    @ApiResponses(
        ApiResponse(responseCode = "200", description = "Ingredient detail"),
        ApiResponse(responseCode = "404", description = "Unknown ingredient id")
    )
    @GetMapping("/{id}")
    fun detail(
        @Parameter(description = "Ingredient id, as returned by /ingredients/search", required = true)
        @PathVariable id: String,
        @Parameter(description = "Preferred language code (fr, en) for the names of a recipe's components")
        @RequestParam(required = false) lang: String?,
    ): ResponseEntity<IngredientDetailResponse> {
        val result = ingredientSearchService.detail(id, lang) ?: return ResponseEntity.notFound().build()
        return ResponseEntity.ok(result)
    }

    @Operation(summary = "Look up a product by EAN-13 barcode")
    @ApiResponses(
        ApiResponse(responseCode = "200", description = "Nutritional profile (per 100 g) for the scanned product"),
        ApiResponse(responseCode = "404", description = "Barcode not found in OpenFoodFacts catalogue")
    )
    @GetMapping("/barcode/{ean13}")
    fun barcode(
        @Parameter(description = "EAN-13 barcode", required = true)
        @PathVariable ean13: String,
        @Parameter(description = "Preferred language code (fr, en)")
        @RequestParam(required = false) lang: String?,
    ): ResponseEntity<IngredientSuggestionWithNutrition> {
        val result = barcodeService.findByBarcode(ean13, lang) ?: return ResponseEntity.notFound().build()
        return ResponseEntity.ok(result)
    }
}
