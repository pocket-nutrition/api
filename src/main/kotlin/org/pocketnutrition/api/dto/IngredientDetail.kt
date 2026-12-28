package org.pocketnutrition.api.dto

import io.swagger.v3.oas.annotations.media.Schema

@Schema(
    description = "Full reference detail for one ingredient from the knowledge base — the current " +
        "known values a client shows alongside a correction form (e.g. the feedback dialog)",
)
data class IngredientDetailResponse(
    @Schema(description = "Stable ASCII slug identifier, as returned by /ingredients/search", example = "poulet_filet")
    val ingredientId: String,
    @Schema(description = "Canonical name per available language; empty when the knowledge base has none")
    val names: List<LocalizedText> = emptyList(),
    @Schema(description = "Alternate names / synonyms per language")
    val aliases: List<LocalizedText> = emptyList(),
    @Schema(description = "Knowledge-base food group (21-value closed vocabulary); 'other' for OFF products and recipes")
    val foodGroup: String? = null,
    @Schema(description = "Typical serving size in grams from the knowledge base; null when unavailable")
    val referenceWeightG: Double? = null,
    @Schema(description = "Preferred display unit in the UI: 'g' or 'ml'; null means grams")
    val displayUnit: String? = null,
    @Schema(description = "Available culinary units with gram equivalents; empty when density is unknown")
    val servingUnits: List<ServingUnit> = emptyList(),
    @Schema(description = "Whether this ingredient can be eaten raw; null when unknown")
    val canEatRaw: Boolean? = null,
    @Schema(description = "Whether this ingredient can be cooked; null when unknown")
    val canEatCooked: Boolean? = null,
    @Schema(description = "Typical eating state from the knowledge base: 'raw' or 'cooked'; null when unknown")
    val typicalState: String? = null,
    @Schema(description = "Reference macro-nutrient profile per 100 g, present as soon as one of its values is known; null when none is")
    val referenceNutrition: ReferenceNutritionResponse? = null,
    // What a search result carries, with the same server-side defaults, so a client can log a food it
    // only knows by id. The fields above keep their own meaning: `referenceWeightG` and
    // `typicalState` stay null when unknown.
    @Schema(
        description = "One serving (\"1 Part\") in the display unit, as in a search result: never 0, and "
            + "100 when nothing better is known. `referenceWeightG` is the same figure without the fallbacks.",
        example = "100.0",
    )
    val servingG: Double? = null,
    @Schema(
        description = "Whether servingG is measured before cooking ('raw') or after ('cooked'), as in a "
            + "search result. Defaults to 'cooked' when the knowledge base has no value.",
    )
    val portionMeasuredState: String? = null,
    @Schema(description = "Per-method yield factor (cooked_weight / raw_weight) from the knowledge base; null when unknown")
    val yieldFactors: Map<String, Double>? = null,
    @Schema(description = "Natural measurement mode: 'item' = countable whole units, 'weight' = grams, 'volume' = mL, 'measure' = culinary units; null = weight by default")
    val servingMode: String? = null,
    @Schema(description = "Display label for one whole unit per available language, when serving_mode is 'item' (e.g. 'oeuf'/'egg')")
    val unitLabels: List<LocalizedText> = emptyList(),
    @Schema(description = "Brand that sells this Open Food Facts product; null for canonical ingredients and recipes")
    val brand: String? = null,
    @Schema(description = "Source type: 'ingredient', 'recipe' or 'off_product'")
    val productType: String? = null,
    @Schema(description = "Product front image URL from Open Food Facts; null for canonical ingredients or when unavailable")
    val imageUrl: String? = null,
    @Schema(description = "Recipe components with per-person default weights; only present when productType is 'recipe'")
    val recipeComponents: List<RecipeComponentResponse>? = null,
)

@Schema(description = "Reference macro-nutrient values per 100 g, from the Ciqual-aligned source")
data class ReferenceNutritionResponse(
    @Schema(description = "Energy (kcal) per 100 g") val energyKcal: Double? = null,
    @Schema(description = "Protein (g) per 100 g") val proteinG: Double? = null,
    @Schema(description = "Total fat (g) per 100 g") val fatG: Double? = null,
    @Schema(description = "Carbohydrates (g) per 100 g") val carbohydratesG: Double? = null,
    @Schema(description = "Dietary fibre (g) per 100 g") val fiberG: Double? = null,
)
