package org.pocketnutrition.api.service

import org.pocketnutrition.api.dto.FoodItemRequest

data class ResolvedFoodItem(
    val request: FoodItemRequest,
    val ingredientId: String,
    val effectiveWeightG: Double = request.quantity,
    val hasCiqualMapping: Boolean = false,
    /** True when the quantity could not be turned into grams (a volume with no known density, an item whose document could not be read). */
    val weightUnknown: Boolean = false,
    /** True when the name could not be looked up, so which ingredient it means is not known. */
    val isUnresolved: Boolean = false,
) {
    fun isComputable(): Boolean = !weightUnknown && !isUnresolved
}
