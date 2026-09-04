package com.snowops.common;

import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;

import static org.assertj.core.api.Assertions.assertThat;

class ApiExceptionHandlerIntegrityTest {
    private final ApiExceptionHandler handler = new ApiExceptionHandler();

    @Test
    void mapsConcurrentContractorRateOverlapToStableDomainCode() {
        ResponseEntity<ProblemDetail> response = handler.conflict(violation(
            "conflicting key violates exclusion constraint \"ex_contractor_rates_active_period\""));

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().getProperties()).containsEntry("code", "CONTRACTOR_RATE_PERIOD_OVERLAP");
    }

    @Test
    void mapsConcurrentSeasonBudgetOverlapToStableDomainCode() {
        ResponseEntity<ProblemDetail> response = handler.conflict(violation(
            "conflicting key violates exclusion constraint \"ex_season_budgets_period\""));

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().getProperties()).containsEntry("code", "SEASON_BUDGET_PERIOD_OVERLAP");
    }

    @Test
    void preservesGenericConflictForUnknownConstraint() {
        ResponseEntity<ProblemDetail> response = handler.conflict(violation(
            "duplicate key violates unique constraint \"unknown_constraint\""));

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().getProperties()).containsEntry("code", "DATA_CONFLICT");
    }

    private DataIntegrityViolationException violation(String databaseMessage) {
        return new DataIntegrityViolationException("write failed", new IllegalStateException(databaseMessage));
    }
}
