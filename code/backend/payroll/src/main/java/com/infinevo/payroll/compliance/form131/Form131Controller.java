package com.infinevo.payroll.compliance.form131;

import com.infinevo.payroll.form16.exception.DeductorNotSetException;
import com.infinevo.payroll.payee.PayeeNotFoundException;
import com.infinevo.payroll.taxdeclaration.dto.ApiResponse;
import com.infinevo.shared.authz.RequiresAction;
import com.infinevo.shared.entitlement.PlatformModule;
import com.infinevo.shared.entitlement.RequiresModule;
import com.infinevo.shared.error.ApiError;
import com.infinevo.shared.error.ApiErrorResponse;
import com.infinevo.shared.logging.MdcLoggingContext;
import java.util.Objects;
import java.util.UUID;
import org.slf4j.MDC;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

/**
 * Form 131, the quarterly TDS statement per payee (W-125.11 §4): the quarter's payee list and one payee's statement.
 * Read-only, behind {@code payroll.statutory_report.read} as Form 16 ({@code Form16Controller.java:43}). An unknown
 * payee, or another tenant's, is 404; no TDS deductor is 409, as Form 16.
 */
@RestController
@RequestMapping(Form131Controller.BASE)
@RequiresModule(PlatformModule.PAYROLL)
public class Form131Controller {

    public static final String BASE = "/api/v1/payroll/compliance/131";
    public static final String READ = "payroll.statutory_report.read";

    private final Form131Service service;

    public Form131Controller(Form131Service service) {
        this.service = Objects.requireNonNull(service, "service must not be null");
    }

    /** The current quarter's payee list: the menu item's landing call. */
    @GetMapping
    @RequiresAction(READ)
    public ApiResponse<Form131PayeeList> currentQuarter() {
        return ApiResponse.ok("Form 131 payees", service.currentQuarterPayees());
    }

    @GetMapping("/{fy}/{quarter}")
    @RequiresAction(READ)
    public ApiResponse<Form131PayeeList> payees(
            @PathVariable("fy") String financialYear, @PathVariable("quarter") String quarter) {
        return ApiResponse.ok("Form 131 payees", service.payees(financialYear, quarter));
    }

    @GetMapping("/{fy}/{quarter}/payees/{payeeId}")
    @RequiresAction(READ)
    public ApiResponse<Form131Statement> statement(
            @PathVariable("fy") String financialYear,
            @PathVariable("quarter") String quarter,
            @PathVariable("payeeId") UUID payeeId) {
        return ApiResponse.ok("Form 131 statement", service.statement(financialYear, quarter, payeeId));
    }

    @ExceptionHandler(PayeeNotFoundException.class)
    public ResponseEntity<ApiErrorResponse> handleNotFound(PayeeNotFoundException e) {
        return error(HttpStatus.NOT_FOUND, ApiError.NOT_FOUND, e.getMessage());
    }

    @ExceptionHandler(DeductorNotSetException.class)
    public ResponseEntity<ApiErrorResponse> handleDeductorNotSet(DeductorNotSetException e) {
        return error(HttpStatus.CONFLICT, ApiError.CONFLICT, e.getMessage());
    }

    @ExceptionHandler(Form131ValidationException.class)
    public ResponseEntity<ApiErrorResponse> handleValidation(Form131ValidationException e) {
        return error(HttpStatus.BAD_REQUEST, ApiError.VALIDATION_FAILED, e.getMessage());
    }

    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    public ResponseEntity<ApiErrorResponse> handleTypeMismatch(MethodArgumentTypeMismatchException e) {
        return error(HttpStatus.BAD_REQUEST, ApiError.VALIDATION_FAILED, "Not a valid value for " + e.getName());
    }

    private static ResponseEntity<ApiErrorResponse> error(HttpStatus status, ApiError code, String message) {
        String traceId = MDC.get(MdcLoggingContext.CORRELATION_ID_KEY);
        return ResponseEntity.status(status)
                .body(ApiErrorResponse.of(
                        code,
                        message,
                        traceId != null ? traceId : UUID.randomUUID().toString()));
    }
}
