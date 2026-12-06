package com.infinevo.payroll.payee.bill;

import com.infinevo.payroll.payee.PayeeApiResponse;
import com.infinevo.payroll.payee.PayeeConflictException;
import com.infinevo.payroll.payee.PayeeController;
import com.infinevo.payroll.payee.PayeeNotFoundException;
import com.infinevo.payroll.payee.PayeeValidationException;
import com.infinevo.shared.authz.RequiresAction;
import com.infinevo.shared.entitlement.PlatformModule;
import com.infinevo.shared.entitlement.RequiresModule;
import com.infinevo.shared.error.ApiError;
import com.infinevo.shared.error.ApiErrorResponse;
import com.infinevo.shared.logging.MdcLoggingContext;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.UUID;
import org.slf4j.MDC;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

/**
 * Payroll → Payee bills (W-125.7 §4). Reads take {@code payroll.payee.read} (HR holds it too); create, edit, preview of
 * an unsaved bill, opening entry, mark paid and cancel take {@code payroll.payee_bill.manage}; approve takes
 * {@code payroll.payee_bill.approve}. Neither bill action is HR's (founder, 2026-12-05). Thin: every check is in
 * {@link PayeeBillServiceImpl}.
 */
@RestController
@RequiresModule(PlatformModule.PAYROLL)
@RequestMapping(PayeeBillController.BASE)
public class PayeeBillController {

    public static final String BASE = "/api/v1/payroll/payee-bills";
    public static final String READ = PayeeController.READ;
    public static final String MANAGE = "payroll.payee_bill.manage";
    public static final String APPROVE = "payroll.payee_bill.approve";

    private final PayeeBillService service;
    private final PayeeTdsLedgerQuery ledger;

    public PayeeBillController(PayeeBillService service, PayeeTdsLedgerQuery ledger) {
        this.service = Objects.requireNonNull(service, "service must not be null");
        this.ledger = Objects.requireNonNull(ledger, "ledger must not be null");
    }

    @GetMapping
    @RequiresAction(READ)
    public ResponseEntity<PayeeApiResponse<List<PayeeBillResponse>>> list(
            @RequestParam(name = "payee_id", required = false) UUID payeeId,
            @RequestParam(required = false) String kind,
            @RequestParam(required = false) String status,
            @RequestParam(name = "financial_year", required = false) String financialYear,
            @RequestParam(required = false) String quarter) {
        PayeeBillFilter filter = new PayeeBillFilter(
                payeeId, kind, parse(PayeeBillStatus.class, status, "status"), financialYear, quarter);
        return ResponseEntity.ok(PayeeApiResponse.ok("Bills fetched successfully", service.list(filter)));
    }

    @GetMapping("/{id}")
    @RequiresAction(READ)
    public ResponseEntity<PayeeApiResponse<PayeeBillResponse>> get(@PathVariable UUID id) {
        return ResponseEntity.ok(PayeeApiResponse.ok("Bill fetched successfully", service.get(id)));
    }

    /** The TDS deductions tab: ledger rows of a quarter (or the whole year with no quarter). */
    @GetMapping("/deductions")
    @RequiresAction(READ)
    public ResponseEntity<PayeeApiResponse<List<PayeeTdsLedgerRow>>> deductions(
            @RequestParam(name = "financial_year") String financialYear,
            @RequestParam(required = false) String quarter) {
        return ResponseEntity.ok(
                PayeeApiResponse.ok("TDS deductions fetched successfully", ledger.rows(financialYear, quarter)));
    }

    @GetMapping("/{id}/preview")
    @RequiresAction(READ)
    public ResponseEntity<PayeeApiResponse<PayeeBillPreview>> previewSaved(@PathVariable UUID id) {
        return ResponseEntity.ok(PayeeApiResponse.ok("TDS worked out", service.preview(id)));
    }

    @PostMapping("/preview")
    @RequiresAction(MANAGE)
    public ResponseEntity<PayeeApiResponse<PayeeBillPreview>> preview(@RequestBody PayeeBillRequest request) {
        return ResponseEntity.ok(PayeeApiResponse.ok("TDS worked out", service.preview(request)));
    }

    @PostMapping
    @RequiresAction(MANAGE)
    public ResponseEntity<PayeeApiResponse<PayeeBillResponse>> create(@RequestBody PayeeBillRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(PayeeApiResponse.created("Bill saved as a draft", service.create(request)));
    }

    @PutMapping("/{id}")
    @RequiresAction(MANAGE)
    public ResponseEntity<PayeeApiResponse<PayeeBillResponse>> update(
            @PathVariable UUID id, @RequestBody PayeeBillRequest request) {
        return ResponseEntity.ok(PayeeApiResponse.ok("Bill saved successfully", service.update(id, request)));
    }

    @PostMapping("/opening")
    @RequiresAction(MANAGE)
    public ResponseEntity<PayeeApiResponse<PayeeBillResponse>> opening(@RequestBody PayeeBillOpeningRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(PayeeApiResponse.created("Opening entry recorded", service.opening(request)));
    }

    @PostMapping("/{id}/approve")
    @RequiresAction(APPROVE)
    public ResponseEntity<PayeeApiResponse<PayeeBillResponse>> approve(@PathVariable UUID id) {
        return ResponseEntity.ok(PayeeApiResponse.ok("Bill approved", service.approve(id)));
    }

    @PostMapping("/{id}/paid")
    @RequiresAction(MANAGE)
    public ResponseEntity<PayeeApiResponse<PayeeBillResponse>> paid(
            @PathVariable UUID id, @RequestBody PayeeBillPaidRequest request) {
        return ResponseEntity.ok(PayeeApiResponse.ok("Bill marked paid", service.markPaid(id, request)));
    }

    @PostMapping("/{id}/cancel")
    @RequiresAction(MANAGE)
    public ResponseEntity<PayeeApiResponse<PayeeBillResponse>> cancel(
            @PathVariable UUID id, @RequestBody(required = false) PayeeBillCancelRequest request) {
        return ResponseEntity.ok(
                PayeeApiResponse.ok("Bill cancelled", service.cancel(id, request == null ? null : request.reason())));
    }

    private static <E extends Enum<E>> E parse(Class<E> type, String value, String name) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            return Enum.valueOf(type, value.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("Unknown " + name + ": " + value);
        }
    }

    @ExceptionHandler(PayeeNotFoundException.class)
    public ResponseEntity<ApiErrorResponse> handleNotFound(PayeeNotFoundException e) {
        return ResponseEntity.status(HttpStatus.NOT_FOUND)
                .body(ApiErrorResponse.of(ApiError.NOT_FOUND, e.getMessage(), traceId()));
    }

    @ExceptionHandler(PayeeConflictException.class)
    public ResponseEntity<ApiErrorResponse> handleConflict(PayeeConflictException e) {
        return ResponseEntity.status(HttpStatus.CONFLICT)
                .body(ApiErrorResponse.of(ApiError.CONFLICT, e.getMessage(), traceId()));
    }

    @ExceptionHandler(PayeeValidationException.class)
    public ResponseEntity<ApiErrorResponse> handleValidation(PayeeValidationException e) {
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

    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    public ResponseEntity<ApiErrorResponse> handleTypeMismatch(MethodArgumentTypeMismatchException e) {
        return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                .body(ApiErrorResponse.of(
                        ApiError.VALIDATION_FAILED, "Not a valid value for " + e.getName(), traceId()));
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
