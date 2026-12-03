package com.infinevo.hrms.performance;

import com.infinevo.shared.error.ApiError;
import com.infinevo.shared.error.ApiErrorResponse;
import com.infinevo.shared.logging.MdcLoggingContext;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

/**
 * The performance controllers' error mapping (W-106.1 §4): bad input 400, not allowed 403 (the shared
 * {@code AuthzExceptionHandler}), another tenant's id 404, a wrong state or a passed deadline 409. A rating outside
 * 1-5 is a 400, never a 500. Declared on the controllers themselves (by inheritance), so it wins over global advice.
 */
abstract class PerformanceControllerSupport {

    static final String STALE = "This was changed by someone else just now. Load it again.";
    static final String REVIEW_PER_EMPLOYEE_INDEX = "uk_performance_review_tenant_cycle_employee";
    static final String ALREADY_ACTIVATED = "This cycle has already been activated. Load it again.";
    static final String NOT_SAVED = "This change could not be saved because it conflicts with existing data. Load it"
            + " again and check the details.";

    private static final Logger log = LoggerFactory.getLogger(PerformanceControllerSupport.class);

    @ExceptionHandler(PerformanceNotFoundException.class)
    public ResponseEntity<ApiErrorResponse> handleNotFound(PerformanceNotFoundException e) {
        return ResponseEntity.status(HttpStatus.NOT_FOUND)
                .body(ApiErrorResponse.of(ApiError.NOT_FOUND, e.getMessage(), traceId()));
    }

    @ExceptionHandler(PerformanceConflictException.class)
    public ResponseEntity<ApiErrorResponse> handleConflict(PerformanceConflictException e) {
        return ResponseEntity.status(HttpStatus.CONFLICT)
                .body(ApiErrorResponse.of(ApiError.CONFLICT, e.getMessage(), traceId()));
    }

    /** Two people changed the same cycle or review at once: the second is asked to load it again. */
    @ExceptionHandler(ObjectOptimisticLockingFailureException.class)
    public ResponseEntity<ApiErrorResponse> handleStale(ObjectOptimisticLockingFailureException e) {
        return ResponseEntity.status(HttpStatus.CONFLICT)
                .body(ApiErrorResponse.of(ApiError.CONFLICT, STALE, traceId()));
    }

    /**
     * A second activation racing the first meets the one-review-per-employee index: 409 with that reason. Any other
     * constraint is a rule the service should have checked first; it is logged and answered with a plain 409, never
     * a 500 and never the database's text.
     */
    @ExceptionHandler(DataIntegrityViolationException.class)
    public ResponseEntity<ApiErrorResponse> handleIntegrity(DataIntegrityViolationException e) {
        String detail = String.valueOf(e.getMostSpecificCause().getMessage());
        if (detail.contains(REVIEW_PER_EMPLOYEE_INDEX)) {
            return ResponseEntity.status(HttpStatus.CONFLICT)
                    .body(ApiErrorResponse.of(ApiError.CONFLICT, ALREADY_ACTIVATED, traceId()));
        }
        String traceId = traceId();
        log.warn("Performance change refused by a database constraint [traceId={}]: {}", traceId, detail);
        return ResponseEntity.status(HttpStatus.CONFLICT)
                .body(ApiErrorResponse.of(ApiError.CONFLICT, NOT_SAVED, traceId));
    }

    @ExceptionHandler(PerformanceValidationException.class)
    public ResponseEntity<ApiErrorResponse> handleValidation(PerformanceValidationException e) {
        return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                .body(ApiErrorResponse.validation(e.getFieldErrors(), traceId()));
    }

    @ExceptionHandler({HttpMessageNotReadableException.class, MethodArgumentTypeMismatchException.class})
    public ResponseEntity<ApiErrorResponse> handleUnreadable(Exception e) {
        return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                .body(ApiErrorResponse.of(ApiError.VALIDATION_FAILED, "Malformed request", traceId()));
    }

    static String traceId() {
        String traceId = MDC.get(MdcLoggingContext.CORRELATION_ID_KEY);
        return traceId == null || traceId.isBlank() ? UUID.randomUUID().toString() : traceId;
    }
}
