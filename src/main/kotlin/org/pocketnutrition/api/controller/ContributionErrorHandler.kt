package org.pocketnutrition.api.controller

import org.pocketnutrition.api.dto.ContributionError
import org.pocketnutrition.api.service.ContributionRefusedException
import org.springframework.http.HttpHeaders
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.ExceptionHandler
import org.springframework.web.bind.annotation.RestControllerAdvice

@RestControllerAdvice
class ContributionErrorHandler {

    @ExceptionHandler(ContributionRefusedException::class)
    fun refused(e: ContributionRefusedException): ResponseEntity<ContributionError> {
        val response = ResponseEntity.status(e.status)
        e.retryAfterSeconds?.let { response.header(HttpHeaders.RETRY_AFTER, it.toString()) }
        return response.body(ContributionError(e.error, e.message))
    }
}
