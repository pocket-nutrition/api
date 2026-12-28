package org.pocketnutrition.api.repository

import org.pocketnutrition.api.model.FeedbackReport
import org.springframework.data.domain.Page
import org.springframework.data.domain.Pageable
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Modifying
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.query.Param
import org.springframework.transaction.annotation.Transactional
import java.time.Instant

interface FeedbackRepository : JpaRepository<FeedbackReport, Long> {

    fun findByIngredientIdOrderByCreatedAtDesc(ingredientId: String, pageable: Pageable): Page<FeedbackReport>

    fun findAllByOrderByCreatedAtDesc(pageable: Pageable): Page<FeedbackReport>

    @Transactional
    @Modifying
    @Query("DELETE FROM FeedbackReport r WHERE r.createdAt < :cutoff")
    fun deleteCreatedBefore(@Param("cutoff") cutoff: Instant): Int
}
