package org.pocketnutrition.api.service

import org.pocketnutrition.api.client.dto.MlNutritionalResult
import org.pocketnutrition.api.client.dto.MlPredictionResponse
import org.pocketnutrition.api.dto.FoodItemRequest
import org.pocketnutrition.api.dto.NutritionalProfileResponse
import org.pocketnutrition.api.model.CachedNutritionResult
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service

private val log = LoggerFactory.getLogger(NutritionService::class.java)

@Service
class NutritionService(
    private val cacheService: CacheService,
    private val mlClientService: MlClientService,
    private val ingredientResolutionService: IngredientResolutionService,
    private val ingredientSearchService: IngredientSearchService,
) {

    fun getNutrition(items: List<FoodItemRequest>): List<NutritionalProfileResponse> {
        val resolvedItems: List<ResolvedFoodItem> = items.map { item ->
            val resolvedId = try {
                item.ingredientId?.takeIf { it.isNotBlank() }
                    ?: item.name?.let { ingredientResolutionService.resolve(it, item.lang) }
            } catch (e: IngredientLookupException) {
                // Unavailable, not read as an id: French "prune" is a plum, the id `prune` a dried one.
                log.warn("{}: {}", e.message, e.cause?.message)
                return@map ResolvedFoodItem(item, ingredientId = "", isUnresolved = true)
            }
            // An ingredient id sent as the name still works; anything else is unknown, so unavailable.
            val ingredientId = resolvedId ?: slugify(item.name ?: "")
            if (item.unit == "ml") {
                val density = ingredientSearchService.densityFor(ingredientId, item.measuredState)
                return@map ResolvedFoodItem(
                    item, ingredientId, density?.let { item.quantity * it } ?: item.quantity,
                    hasCiqualMapping = resolvedId != null, weightUnknown = density == null,
                )
            }
            if (item.unit == "item") {
                // Without a known weight the item is unavailable: the caller could not see that one
                // was assumed. A failed lookup says nothing about the weight either.
                val itemWeightG = lookUp(ingredientId).getOrNull()?.itemWeightG()
                return@map ResolvedFoodItem(
                    item, ingredientId, item.quantity * (itemWeightG ?: 1.0),
                    hasCiqualMapping = resolvedId != null, weightUnknown = itemWeightG == null,
                )
            }
            ResolvedFoodItem(item, ingredientId, item.quantity, hasCiqualMapping = resolvedId != null)
        }
        return getNutritionForResolved(resolvedItems)
    }

    private fun getNutritionForResolved(resolvedItems: List<ResolvedFoodItem>): List<NutritionalProfileResponse> {
        // Open Food Facts products are returned as-is (their own values, cookingMethod="raw"): the
        // ML cooking-transform model was trained only on raw-whole-food -> cooked-whole-food pairs
        // (Ciqual/McCance/USDA) and has never seen an industrial/packaged product, so running it on
        // one would extrapolate outside its training distribution. These items also bypass the
        // nutrition cache entirely — building the response below is already a single ES lookup, and
        // the cache key embeds the *requested* cooking method, which would churn on every different
        // request and would disagree with the forced "raw" result once caching is re-enabled.
        // A product's label values are per 100 ml when it is sold by volume, so a volume applies to
        // them directly and needs no density. For every other ingredient, a volume
        // with no known density has no weight and is answered as unavailable below, never with an
        // invented density.
        val docs: List<SearchDoc?> = resolvedItems.map { if (it.isUnresolved) null else lookUp(it.ingredientId).getOrNull() }
        val offResponses: Map<Int, NutritionalProfileResponse> = resolvedItems.withIndex()
            .mapNotNull { (idx, item) ->
                // An item that could not be weighed stays unavailable; a volume needs no weight here.
                val isAnswerable = !item.weightUnknown || item.request.unit == "ml"
                docs[idx]?.takeIf { isAnswerable && it.productType == "off_product" }?.let { doc ->
                    val amount = if (item.request.unit == "ml") item.request.quantity else item.effectiveWeightG
                    idx to doc.toOffCachedResult(item.ingredientId, item.request.name ?: item.ingredientId)
                        .toResponse(item.request, amount)
                        .copy(available = doc.hasCoreNutrition())
                }
            }
            .toMap()

        val cacheHits: List<CachedNutritionResult?> = resolvedItems.mapIndexed { idx, item ->
            if (idx in offResponses || !item.isComputable()) null else cacheService.find(item.ingredientId, item.request.cookingMethod, item.request.measuredState)
        }

        val mlMissIndices = cacheHits.indices.filter {
            it !in offResponses && cacheHits[it] == null && resolvedItems[it].isComputable()
        }
        val mlPredictions: List<MlPredictionResponse?> = if (mlMissIndices.isNotEmpty()) {
            mlClientService.predict(mlMissIndices.map { resolvedItems[it] })
        } else {
            emptyList()
        }
        // A failed call leaves its item out, so it is answered as unavailable.
        val mlByIndex: Map<Int, MlPredictionResponse> = mlMissIndices.zip(mlPredictions)
            .mapNotNull { (index, prediction) -> prediction?.let { index to it } }
            .toMap()

        mlByIndex.forEach { (index, prediction) ->
            // A missing or unknown-ingredient result is "no data", not a profile of zeros: never cache it.
            if (prediction.isUsable()) cacheService.store(prediction.toCachedResult(resolvedItems[index]))
        }

        return resolvedItems.mapIndexed { idx, item ->
            val cached = cacheHits[idx]
            val response = when {
                offResponses.containsKey(idx) -> offResponses.getValue(idx)
                !item.isComputable() -> unavailableResponse(item.request)
                cached != null -> cached.toResponse(item.request, item.effectiveWeightG)
                mlByIndex.containsKey(idx) -> mlByIndex.getValue(idx).let { prediction ->
                    if (prediction.result == null) unavailableResponse(item.request) else prediction.toResponse(item)
                }
                else -> unavailableResponse(item.request)
            }
            // The % vol belongs to the ingredient: it is read from its document, whatever answered.
            response.copy(alcoholVolPct = docs[idx]?.alcoholVolPct.finite())
        }
    }

    /**
     * The search document of this ingredient id, if any, an OFF product first. Tries the id as
     * given, then the `off:`-prefixed convention `RawProfileLookupService` also falls back to,
     * since search results already carry the `off:` prefix while the barcode endpoint's id is bare.
     */
    private fun IngredientSearchService.findDoc(ingredientId: String): SearchDoc? {
        val doc = fetchDocument(ingredientId)
        if (doc?.productType == "off_product" || ingredientId.startsWith("off:")) return doc
        return fetchDocument("off:$ingredientId")?.takeIf { it.productType == "off_product" } ?: doc
    }

    /** The document of this id, or the failure to read it, which is not the same as having none. */
    private fun lookUp(ingredientId: String): Result<SearchDoc?> =
        runCatching { ingredientSearchService.findDoc(ingredientId) }
            .onFailure { log.warn("Document lookup failed for '{}': {}", ingredientId, it.message) }

    /** What one item weighs: a product's "1 Part", or an ingredient's portion when it has one. */
    private fun SearchDoc.itemWeightG(): Double? =
        if (productType == "off_product") productServing()
        else portionG ?: states?.values?.firstNotNullOfOrNull { it.portionG }

    private fun unavailableResponse(item: FoodItemRequest) = NutritionalProfileResponse(
        name = item.name ?: item.ingredientId ?: "", quantity = item.quantity, unit = item.unit,
        cookingMethod = item.cookingMethod, measuredState = item.measuredState,
        energyKcal = null, proteinG = null, fatG = null, carbohydratesG = null,
        fiberG = null, waterG = null, sugarsG = null, calciumMg = null, ironMg = null,
        magnesiumMg = null, sodiumMg = null, vitaminCMg = null,
        saturatedFatG = null, monounsaturatedFatG = null, polyunsaturatedFatG = null,
        cholesterolMg = null, potassiumMg = null, phosphorusMg = null, zincMg = null,
        vitaminAUg = null, vitaminDUg = null, vitaminB6Mg = null, vitaminB12Ug = null,
        niacinMg = null, confidence = 0.0, source = "unavailable", available = false,
    )
}

// ML result arrives pre-scaled to effectiveWeightG; normalise to per-100g before caching.
private fun MlPredictionResponse.toCachedResult(item: ResolvedFoodItem): CachedNutritionResult {
    val r: MlNutritionalResult? = result
    val scale = item.effectiveWeightG / 100.0
    return CachedNutritionResult(
        id = CachedNutritionResult.cacheKey(item.ingredientId, item.request.cookingMethod, item.request.measuredState),
        name = item.request.name ?: item.ingredientId,
        cookingMethod = item.request.cookingMethod,
        energyKcal = r?.energy_kcal?.div(scale),
        proteinG = r?.protein_g?.div(scale),
        fatG = r?.fat_g?.div(scale),
        carbohydratesG = r?.carbohydrates_g?.div(scale),
        fiberG = r?.fiber_g?.div(scale),
        waterG = r?.water_g?.div(scale),
        sugarsG = r?.sugars_g?.div(scale),
        calciumMg = r?.calcium_mg?.div(scale),
        ironMg = r?.iron_mg?.div(scale),
        magnesiumMg = r?.magnesium_mg?.div(scale),
        sodiumMg = r?.sodium_mg?.div(scale),
        vitaminCMg = r?.vitamin_c_mg?.div(scale),
        saturatedFatG = r?.saturated_fat_g?.div(scale),
        monounsaturatedFatG = r?.monounsaturated_fat_g?.div(scale),
        polyunsaturatedFatG = r?.polyunsaturated_fat_g?.div(scale),
        cholesterolMg = r?.cholesterol_mg?.div(scale),
        potassiumMg = r?.potassium_mg?.div(scale),
        phosphorusMg = r?.phosphorus_mg?.div(scale),
        zincMg = r?.zinc_mg?.div(scale),
        vitaminAUg = r?.vitamin_a_ug?.div(scale),
        vitaminDUg = r?.vitamin_d_ug?.div(scale),
        vitaminB6Mg = r?.vitamin_b6_mg?.div(scale),
        vitaminB12Ug = r?.vitamin_b12_ug?.div(scale),
        niacinMg = r?.niacin_mg?.div(scale),
        alcoholG = r?.alcohol_g?.div(scale),
        confidence = r?.confidence ?: 0.0,
        source = "ml",
    )
}

private const val MIN_CONFIDENCE = 0.6

/** ML flags an ingredient as unknown when it had no raw profile to transform. */
private fun MlPredictionResponse.hasUnknownIngredient(): Boolean = ingredients.any { it.unknown }

private fun MlPredictionResponse.isUsable(): Boolean = result != null && !hasUnknownIngredient()

// Cached values are per-100g; scale to the effective gram weight.
internal fun CachedNutritionResult.toResponse(item: FoodItemRequest, effectiveWeightG: Double): NutritionalProfileResponse {
    val scale = effectiveWeightG / 100.0
    return NutritionalProfileResponse(
        name = name, quantity = item.quantity, unit = item.unit,
        cookingMethod = cookingMethod, measuredState = item.measuredState,
        energyKcal = energyKcal?.times(scale),
        proteinG = proteinG?.times(scale),
        fatG = fatG?.times(scale),
        carbohydratesG = carbohydratesG?.times(scale),
        fiberG = fiberG?.times(scale),
        waterG = waterG?.times(scale),
        sugarsG = sugarsG?.times(scale),
        calciumMg = calciumMg?.times(scale),
        ironMg = ironMg?.times(scale),
        magnesiumMg = magnesiumMg?.times(scale),
        sodiumMg = sodiumMg?.times(scale),
        vitaminCMg = vitaminCMg?.times(scale),
        saturatedFatG = saturatedFatG?.times(scale),
        monounsaturatedFatG = monounsaturatedFatG?.times(scale),
        polyunsaturatedFatG = polyunsaturatedFatG?.times(scale),
        cholesterolMg = cholesterolMg?.times(scale),
        potassiumMg = potassiumMg?.times(scale),
        phosphorusMg = phosphorusMg?.times(scale),
        zincMg = zincMg?.times(scale),
        vitaminAUg = vitaminAUg?.times(scale),
        vitaminDUg = vitaminDUg?.times(scale),
        vitaminB6Mg = vitaminB6Mg?.times(scale),
        vitaminB12Ug = vitaminB12Ug?.times(scale),
        niacinMg = niacinMg?.times(scale),
        alcoholG = alcoholG?.times(scale),
        confidence = confidence,
        source = if (source == "ml") "cache" else source,
        available = confidence >= MIN_CONFIDENCE,
    )
}

// ML result is already scaled to effectiveWeightG (= requested quantity after density conversion).
private fun MlPredictionResponse.toResponse(item: ResolvedFoodItem): NutritionalProfileResponse {
    val r: MlNutritionalResult? = result
    val confidence = r?.confidence ?: 0.0
    return NutritionalProfileResponse(
        name = item.request.name ?: item.ingredientId, quantity = item.request.quantity, unit = item.request.unit,
        cookingMethod = item.request.cookingMethod, measuredState = item.request.measuredState,
        energyKcal = r?.energy_kcal,
        proteinG = r?.protein_g,
        fatG = r?.fat_g,
        carbohydratesG = r?.carbohydrates_g,
        fiberG = r?.fiber_g,
        waterG = r?.water_g,
        sugarsG = r?.sugars_g,
        calciumMg = r?.calcium_mg,
        ironMg = r?.iron_mg,
        magnesiumMg = r?.magnesium_mg,
        sodiumMg = r?.sodium_mg,
        vitaminCMg = r?.vitamin_c_mg,
        saturatedFatG = r?.saturated_fat_g,
        monounsaturatedFatG = r?.monounsaturated_fat_g,
        polyunsaturatedFatG = r?.polyunsaturated_fat_g,
        cholesterolMg = r?.cholesterol_mg,
        potassiumMg = r?.potassium_mg,
        phosphorusMg = r?.phosphorus_mg,
        zincMg = r?.zinc_mg,
        vitaminAUg = r?.vitamin_a_ug,
        vitaminDUg = r?.vitamin_d_ug,
        vitaminB6Mg = r?.vitamin_b6_mg,
        vitaminB12Ug = r?.vitamin_b12_ug,
        niacinMg = r?.niacin_mg,
        alcoholG = r?.alcohol_g,
        confidence = confidence,
        source = "ml",
        available = confidence >= MIN_CONFIDENCE && !hasUnknownIngredient(),
    )
}
