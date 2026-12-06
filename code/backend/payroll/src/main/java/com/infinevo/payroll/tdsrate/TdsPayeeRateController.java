package com.infinevo.payroll.tdsrate;

import com.infinevo.shared.authz.RequiresAction;
import com.infinevo.shared.entitlement.PlatformModule;
import com.infinevo.shared.entitlement.RequiresModule;
import com.infinevo.shared.error.ApiError;
import com.infinevo.shared.error.ApiErrorResponse;
import com.infinevo.shared.logging.MdcLoggingContext;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import org.slf4j.MDC;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Payroll → Settings → TDS rates (W-125.5 §4), the shape of {@code ProfessionalTaxController}
 * ({@code statutory/pt/ProfessionalTaxController.java:28,52,60,67}). Reading takes {@code payroll.tds_rate.manage},
 * {@code payroll.settings.manage} or {@code payroll.statutory_report.read} (as {@code TaxDeductorController.java:44-47});
 * every save and reset takes {@code payroll.tds_rate.manage}, which HR holds too (founder 2026-12-05).
 */
@RestController
@RequiresModule(PlatformModule.PAYROLL)
@RequestMapping(TdsPayeeRateController.BASE)
public class TdsPayeeRateController {

    public static final String BASE = "/api/v1/payroll/settings/tds-rates";
    public static final String MANAGE = "payroll.tds_rate.manage";
    static final String SETTINGS_MANAGE = "payroll.settings.manage";
    static final String STATUTORY_READ = "payroll.statutory_report.read";

    private final TdsPayeeRateService service;

    public TdsPayeeRateController(TdsPayeeRateService service) {
        this.service = Objects.requireNonNull(service, "service must not be null");
    }

    @GetMapping
    @RequiresAction(
            value = MANAGE,
            anyOf = {SETTINGS_MANAGE, STATUTORY_READ})
    public ResponseEntity<TdsRateApiResponse<List<TdsPayeeRateResponse>>> list() {
        return ResponseEntity.ok(TdsRateApiResponse.ok("TDS rates fetched successfully", service.list()));
    }

    @PutMapping("/{kind}")
    @RequiresAction(MANAGE)
    public ResponseEntity<TdsRateApiResponse<TdsPayeeRateResponse>> save(
            @PathVariable String kind, @RequestBody TdsPayeeRateRequest request) {
        return ResponseEntity.ok(TdsRateApiResponse.ok("TDS rate saved successfully", service.save(kind, request)));
    }

    @DeleteMapping("/{kind}/override")
    @RequiresAction(MANAGE)
    public ResponseEntity<Void> reset(@PathVariable String kind, @RequestParam(required = false) String reason) {
        service.reset(kind, reason);
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/{kind}/history")
    @RequiresAction(
            value = MANAGE,
            anyOf = {SETTINGS_MANAGE, STATUTORY_READ})
    public ResponseEntity<TdsRateApiResponse<List<TdsPayeeRateHistoryResponse>>> history(@PathVariable String kind) {
        return ResponseEntity.ok(TdsRateApiResponse.ok("TDS rate history fetched successfully", service.history(kind)));
    }

    @ExceptionHandler(TdsRateNotFoundException.class)
    public ResponseEntity<ApiErrorResponse> handleNotFound(TdsRateNotFoundException e) {
        return ResponseEntity.status(HttpStatus.NOT_FOUND)
                .body(ApiErrorResponse.of(ApiError.NOT_FOUND, e.getMessage(), traceId()));
    }

    @ExceptionHandler(TdsRateValidationException.class)
    public ResponseEntity<ApiErrorResponse> handleValidation(TdsRateValidationException e) {
        return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                .body(new ApiErrorResponse(
                        ApiError.VALIDATION_FAILED.code(),
                        e.getMessage(),
                        e.getFieldErrors(),
                        traceId(),
                        Instant.now()));
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<ApiErrorResponse> handleNotReadable(HttpMessageNotReadableException e) {
        return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                .body(ApiErrorResponse.of(ApiError.VALIDATION_FAILED, "The request body could not be read", traceId()));
    }

    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<ApiErrorResponse> handleIllegalArgument(IllegalArgumentException e) {
        return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                .body(ApiErrorResponse.of(ApiError.VALIDATION_FAILED, e.getMessage(), traceId()));
    }

    private static String traceId() {
        String id = MDC.get(MdcLoggingContext.CORRELATION_ID_KEY);
        return id != null ? id : "";
    }
}
