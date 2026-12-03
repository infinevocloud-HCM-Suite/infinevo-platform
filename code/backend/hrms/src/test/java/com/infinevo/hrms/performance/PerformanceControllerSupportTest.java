package com.infinevo.hrms.performance;

import static org.assertj.core.api.Assertions.assertThat;

import com.infinevo.shared.error.ApiErrorResponse;
import java.sql.SQLException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

/** W-106.1 §4: a database constraint becomes a 409 with the right words, never a 500 nor the database's text. */
class PerformanceControllerSupportTest {

    private final PerformanceControllerSupport support = new PerformanceControllerSupport() {};

    @Test
    @DisplayName("A second activation meeting the one-review-per-employee index is a 409 saying it is activated")
    void secondActivation() {
        ResponseEntity<ApiErrorResponse> answer = support.handleIntegrity(
                violation(
                        "ERROR: duplicate key value violates unique constraint \"uk_performance_review_tenant_cycle_employee\""));

        assertThat(answer.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(answer.getBody().message()).isEqualTo(PerformanceControllerSupport.ALREADY_ACTIVATED);
    }

    @Test
    @DisplayName("Any other constraint is a plain 409 that neither blames another user nor shows the database text")
    void otherConstraint() {
        ResponseEntity<ApiErrorResponse> answer = support.handleIntegrity(
                violation("ERROR: new row violates check constraint \"ck_performance_review_completed\""));

        assertThat(answer.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(answer.getBody().message())
                .isEqualTo(PerformanceControllerSupport.NOT_SAVED)
                .doesNotContain("ck_performance");
    }

    private static DataIntegrityViolationException violation(String sqlMessage) {
        return new DataIntegrityViolationException("could not execute statement", new SQLException(sqlMessage));
    }
}
