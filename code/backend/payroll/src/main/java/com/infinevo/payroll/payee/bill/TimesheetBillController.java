package com.infinevo.payroll.payee.bill;

import com.infinevo.payroll.payee.PayeeApiResponse;
import com.infinevo.payroll.payee.PayeeConflictException;
import com.infinevo.payroll.payee.PayeeNotFoundException;
import com.infinevo.payroll.payee.PayeeValidationException;
import com.infinevo.shared.authz.RequiresAction;
import com.infinevo.shared.entitlement.PlatformModule;
import com.infinevo.shared.entitlement.RequiresModule;
import com.infinevo.shared.error.ApiError;
import com.infinevo.shared.error.ApiErrorResponse;
import com.infinevo.shared.logging.MdcLoggingContext;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Objects;
import java.util.UUID;
import org.slf4j.MDC;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

/**
 * Payroll → Payee bills → From timesheet (W-125.9 §4). The hours preview takes the bill read permission
 * ({@code payroll.payee.read}); the TDS preview and create take {@code payroll.payee_bill.manage}, as W-125.7's. Thin:
 * every check is in {@link TimesheetBillServiceImpl}.
 */
@RestController
@RequiresModule(PlatformModule.PAYROLL)
public class TimesheetBillController {

    public static final String HOURS = "/api/v1/payroll/payees/{payeeId}/timesheet-hours";
    public static final String CREATE = PayeeBillController.BASE + "/from-timesheet";

    private final TimesheetBillService service;

    public TimesheetBillController(TimesheetBillService service) {
        this.service = Objects.requireNonNull(service, "service must not be null");
    }

    @GetMapping(HOURS)
    @RequiresAction(PayeeBillController.READ)
    public ResponseEntity<PayeeApiResponse<TimesheetHoursPreview>> hours(
            @PathVariable UUID payeeId,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        return ResponseEntity.ok(
                PayeeApiResponse.ok("Timesheet hours fetched successfully", service.preview(payeeId, from, to)));
    }

    @PostMapping(CREATE + "/preview")
    @RequiresAction(PayeeBillController.MANAGE)
    public ResponseEntity<PayeeApiResponse<PayeeBillPreview>> preview(@RequestBody TimesheetBillRequest request) {
        return ResponseEntity.ok(PayeeApiResponse.ok("TDS worked out", service.previewBill(request)));
    }

    @PostMapping(CREATE)
    @RequiresAction(PayeeBillController.MANAGE)
    public ResponseEntity<PayeeApiResponse<PayeeBillResponse>> create(@RequestBody TimesheetBillRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(PayeeApiResponse.created("Bill saved as a draft", service.create(request)));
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

    private static String traceId() {
        String id = MDC.get(MdcLoggingContext.CORRELATION_ID_KEY);
        return id != null ? id : "";
    }
}
