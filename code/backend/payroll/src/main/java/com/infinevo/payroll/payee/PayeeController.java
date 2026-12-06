package com.infinevo.payroll.payee;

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
 * Payroll → Payees (W-125.6 §4): payees and their lower-deduction certificates. Reads take {@code payroll.payee.read};
 * every write takes {@code payroll.payee.manage}. Payroll officer, HR and tenant admin hold both (V306). Thin: every
 * check is in {@link PayeeServiceImpl}.
 */
@RestController
@RequiresModule(PlatformModule.PAYROLL)
@RequestMapping(PayeeController.BASE)
public class PayeeController {

    public static final String BASE = "/api/v1/payroll/payees";
    public static final String READ = "payroll.payee.read";
    public static final String MANAGE = "payroll.payee.manage";

    private final PayeeService service;

    public PayeeController(PayeeService service) {
        this.service = Objects.requireNonNull(service, "service must not be null");
    }

    @GetMapping
    @RequiresAction(READ)
    public ResponseEntity<PayeeApiResponse<List<PayeeResponse>>> list(
            @RequestParam(required = false) String type,
            @RequestParam(required = false) String kind,
            @RequestParam(required = false) String status,
            @RequestParam(name = "pan_status", required = false) String panStatus,
            @RequestParam(required = false) String q) {
        PayeeFilter filter = new PayeeFilter(
                parse(PayeeType.class, type, "type"),
                kind,
                parse(PayeeStatus.class, status, "status"),
                parse(PanStatus.class, panStatus, "pan_status"),
                q);
        return ResponseEntity.ok(PayeeApiResponse.ok("Payees fetched successfully", service.list(filter)));
    }

    @GetMapping("/{id}")
    @RequiresAction(READ)
    public ResponseEntity<PayeeApiResponse<PayeeResponse>> get(@PathVariable UUID id) {
        return ResponseEntity.ok(PayeeApiResponse.ok("Payee fetched successfully", service.get(id)));
    }

    @PostMapping
    @RequiresAction(MANAGE)
    public ResponseEntity<PayeeApiResponse<PayeeResponse>> create(@RequestBody PayeeRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(PayeeApiResponse.created("Payee added successfully", service.create(request)));
    }

    @PutMapping("/{id}")
    @RequiresAction(MANAGE)
    public ResponseEntity<PayeeApiResponse<PayeeResponse>> update(
            @PathVariable UUID id, @RequestBody PayeeRequest request) {
        return ResponseEntity.ok(PayeeApiResponse.ok("Payee saved successfully", service.update(id, request)));
    }

    @PostMapping("/{id}/close")
    @RequiresAction(MANAGE)
    public ResponseEntity<PayeeApiResponse<PayeeResponse>> close(
            @PathVariable UUID id, @RequestBody PayeeCloseRequest request) {
        return ResponseEntity.ok(PayeeApiResponse.ok(
                "Payee closed successfully", service.close(id, request == null ? null : request.closedOn())));
    }

    @PostMapping("/{id}/reopen")
    @RequiresAction(MANAGE)
    public ResponseEntity<PayeeApiResponse<PayeeResponse>> reopen(@PathVariable UUID id) {
        return ResponseEntity.ok(PayeeApiResponse.ok("Payee reopened successfully", service.reopen(id)));
    }

    @GetMapping("/{id}/certificates")
    @RequiresAction(READ)
    public ResponseEntity<PayeeApiResponse<List<PayeeCertificateResponse>>> certificates(@PathVariable UUID id) {
        return ResponseEntity.ok(PayeeApiResponse.ok("Certificates fetched successfully", service.certificates(id)));
    }

    @PostMapping("/{id}/certificates")
    @RequiresAction(MANAGE)
    public ResponseEntity<PayeeApiResponse<PayeeCertificateResponse>> addCertificate(
            @PathVariable UUID id, @RequestBody PayeeCertificateRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(PayeeApiResponse.created("Certificate added successfully", service.addCertificate(id, request)));
    }

    @PutMapping("/{id}/certificates/{certificateId}")
    @RequiresAction(MANAGE)
    public ResponseEntity<PayeeApiResponse<PayeeCertificateResponse>> updateCertificate(
            @PathVariable UUID id, @PathVariable UUID certificateId, @RequestBody PayeeCertificateRequest request) {
        return ResponseEntity.ok(PayeeApiResponse.ok(
                "Certificate saved successfully", service.updateCertificate(id, certificateId, request)));
    }

    @PostMapping("/{id}/certificates/{certificateId}/retire")
    @RequiresAction(MANAGE)
    public ResponseEntity<PayeeApiResponse<PayeeCertificateResponse>> retireCertificate(
            @PathVariable UUID id, @PathVariable UUID certificateId) {
        return ResponseEntity.ok(
                PayeeApiResponse.ok("Certificate retired successfully", service.retireCertificate(id, certificateId)));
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
