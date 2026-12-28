package org.pocketnutrition.api.service

import org.pocketnutrition.api.dto.IngredientSuggestion
import org.pocketnutrition.api.dto.IngredientSuggestionWithNutrition
import org.pocketnutrition.api.dto.NutritionalProfileResponse
import org.pocketnutrition.api.dto.RecipeComponentResponse

/**
 * Portion and state defaults applied when the knowledge base has no value for a suggestion.
 *
 * These belong to the server on purpose: they are the same answer for every client, and duplicating
 * them per platform is how the sandbox ended up with two regex tables mapping food labels to weights.
 * `DEFAULT_SERVING_G` is the "100 g default" the published contract has always documented for
 * `servingG`.
 */
private const val DEFAULT_SERVING_G = 100.0

/** No cooking transform assumed — the neutral answer when knowledge has no eating state. */
private const val DEFAULT_TYPICAL_STATE = "raw"

/** Portion read as an as-served weight, so a client does not apply the yield factor to it. */
private const val DEFAULT_PORTION_MEASURED_STATE = "cooked"

/**
 * What one serving ("1 Part") weighs, in the suggestion's display unit.
 *
 * In order: the manufacturer's serving when the product declares one (the `serving` unit, its
 * `volumeMl` for a food shown in millilitres), then the knowledge or pack-derived `portionG`, then
 * the documented default. A non-positive `portionG` counts as missing: some Open Food Facts
 * documents carry a 0 g portion, and a 0 g serving would add nothing in a client.
 */
private fun IngredientSuggestion.oneServing(): Double {
    val serving = servingUnits.firstOrNull { it.unit == "serving" }
        ?.let { if (displayUnit == "ml" && it.volumeMl > 0) it.volumeMl else it.grams }
    return onePart(serving, portionG)
}

/**
 * The same "1 Part" for an Open Food Facts document, so that `POST /nutrition` with unit `item`
 * weighs what search and barcode answers announce as `servingG`.
 */
internal fun SearchDoc.productServing(): Double = onePart(servingSizeG, portionG)

private fun onePart(serving: Double?, portion: Double?): Double =
    serving?.takeIf { it > 0 } ?: portion?.takeIf { it > 0 } ?: DEFAULT_SERVING_G

/**
 * The one mapping from a search suggestion to its public response, shared by the search and the
 * barcode endpoints so a product reads the same whichever way the client found it.
 */
internal fun IngredientSuggestion.toResponse(nutrition: NutritionalProfileResponse?): IngredientSuggestionWithNutrition =
    IngredientSuggestionWithNutrition(
        ingredientId = ingredientId,
        label = label,
        lang = lang,
        // Defaults live here, not in the clients. Open Food Facts documents carry no knowledge
        // metadata at all — index_search._build_off_document hardcodes typical_state to null and
        // derives portion_g from the package quantity — so without these fallbacks every client
        // has to invent a portion weight and an eating state from the product label. The real
        // fix is upstream (populate knowledge source_mappings/off/ so an OFF barcode inherits its
        // canonical ingredient's metadata); until then the server answers, once, for everyone.
        servingG = oneServing(),
        nutrition = nutrition,
        servingUnits = servingUnits,
        displayUnit = displayUnit,
        typicalState = typicalState ?: DEFAULT_TYPICAL_STATE,
        portionMeasuredState = portionMeasuredState ?: DEFAULT_PORTION_MEASURED_STATE,
        canEatRaw = canEatRaw,
        canEatCooked = canEatCooked,
        yieldFactors = yieldFactors,
        productType = productType,
        imageUrl = imageUrl,
        brand = brand,
        foodGroup = foodGroup,
        alcoholVolPct = alcoholVolPct,
        servingMode = servingMode,
        unitLabels = unitLabels,
        recipeComponents = recipeComponents?.map { c ->
            RecipeComponentResponse(
                weightG = c.weightG,
                cookingMethod = c.cookingMethod,
                ingredient = c.ingredient.toResponse(null),
            )
        },
        exactMatch = exactMatch,
    )
