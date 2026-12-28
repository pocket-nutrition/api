package org.pocketnutrition.api.service

import org.pocketnutrition.api.client.dto.MlPredictionResponse

interface MlClientService {
    /**
     * One answer per item, in the same order as [items], null when the call for that item failed:
     * the caller pairs answers and items by position.
     */
    fun predict(items: List<ResolvedFoodItem>): List<MlPredictionResponse?>
}
