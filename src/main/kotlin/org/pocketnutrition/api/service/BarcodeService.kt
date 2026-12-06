package org.pocketnutrition.api.service

import org.pocketnutrition.api.dto.FoodItemRequest
import org.pocketnutrition.api.dto.IngredientSuggestionWithNutrition
import org.springframework.stereotype.Service

@Service
class BarcodeService(private val ingredientSearchService: IngredientSearchService) {

    /**
     * The scanned product as `/ingredients/search` returns it — same id, pack weight and units,
     * brand, product type and eating state — plus its nutrition per 100 g. Both endpoints go through
     * [IngredientSearchService.toSuggestion] and [toResponse], so a product cannot read differently
     * depending on whether it was scanned or typed.
     */
    fun findByBarcode(barcode: String, lang: String?): IngredientSuggestionWithNutrition? {
        val doc = ingredientSearchService.lookupDocument("off:$barcode") ?: return null
        val suggestion = ingredientSearchService.toSuggestion(doc, lang) ?: return null
        val hasData = doc.energyKcal != null || doc.proteinG != null
        val request = FoodItemRequest(
            name = suggestion.label, quantity = 100.0, unit = "g", cookingMethod = "raw", measuredState = "raw",
        )
        val nutrition = doc.toOffCachedResult(barcode, suggestion.label)
            .toResponse(request, effectiveWeightG = 100.0)
            .copy(available = hasData)
        return suggestion.toResponse(nutrition)
    }
}
