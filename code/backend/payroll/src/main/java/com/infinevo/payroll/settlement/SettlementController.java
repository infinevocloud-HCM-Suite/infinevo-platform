package com.infinevo.payroll.settlement;

import com.infinevo.core.employee.EmployeeService;
import com.infinevo.core.exit.ExitSummary;
import com.infinevo.shared.authz.RequiresAction;
import com.infinevo.shared.entitlement.PlatformModule;
import com.infinevo.shared.entitlement.RequiresModule;
import com.infinevo.shared.error.ApiError;
import com.infinevo.shared.error.ApiErrorResponse;
import com.infinevo.shared.logging.MdcLoggingContext;
import java.net.URI;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.slf4j.MDC;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

/**
 * Full and final settlement (W-90.3 §9): prepare, change, approve; and the leaver's own statement.
 * Paying is the pay run's own step. No request carries a status or an approver.
 */
@RestController
@RequiresModule(PlatformModule.PAYROLL)
public class SettlementController {

    static final String BASE = "/api/v1/payroll/settlements";

    private final SettlementService settlementService;

    public SettlementController(SettlementService settlementService) {
        this.settlementService = Objects.requireNonNull(settlementService, "settlementService must not be null");
    }

    @PostMapping(BASE + "/preview")
    @RequiresAction("payroll.settlement.manage")
    public SettlementResponse preview(@RequestBody SettlementRequest request) {
        return settlementService.preview(request);
    }

    @PostMapping(BASE)
    @RequiresAction("payroll.settlement.manage")
    public ResponseEntity<SettlementResponse> start(@RequestBody SettlementRequest request) {
        SettlementResponse created = settlementService.start(request);
        return ResponseEntity.created(URI.create(BASE + "/" + created.id())).body(created);
    }

    /**
     * W-103.4: the leaver's confirmed exit, for the start form to fill its empty fields from; {@code 204} when there
     * is none, or HRMS is absent.
     */
    @GetMapping(BASE + "/exit-facts")
    @RequiresAction("payroll.settlement.manage")
    public ResponseEntity<ExitSummary> exitFacts(@RequestParam(name = "employeeId") UUID employeeId) {
        return settlementService.exitOf(employeeId).map(ResponseEntity::ok).orElseGet(() -> ResponseEntity.noContent()
                .build());
    }

    @GetMapping(BASE)
    @RequiresAction("payroll.settlement.read")
    public List<SettlementListItem> list(@RequestParam(name = "status", required = false) SettlementStatus status) {
        return settlementService.list(status);
    }

    @GetMapping(BASE + "/{id}")
    @RequiresAction("payroll.settlement.read")
    public SettlementResponse get(@PathVariable("id") UUID id) {
        return settlementService.get(id);
    }

    @PutMapping(BASE + "/{id}")
    @RequiresAction("payroll.settlement.manage")
    public SettlementResponse updateHeader(@PathVariable("id") UUID id, @RequestBody SettlementRequest request) {
        return settlementService.updateHeader(id, request);
    }

    @PutMapping(BASE + "/{id}/lines/{lineId}")
    @RequiresAction("payroll.settlement.manage")
    public SettlementResponse updateLine(
            @PathVariable("id") UUID id,
            @PathVariable("lineId") UUID lineId,
            @RequestBody SettlementLineUpdateRequest request) {
        return settlementService.updateLine(id, lineId, request);
    }

    @PostMapping(BASE + "/{id}/lines")
    @RequiresAction("payroll.settlement.manage")
    public SettlementResponse addLine(@PathVariable("id") UUID id, @RequestBody SettlementLineAddRequest request) {
        return settlementService.addLine(id, request);
    }

    @DeleteMapping(BASE + "/{id}/lines/{lineId}")
    @RequiresAction("payroll.settlement.manage")
    public SettlementResponse deleteLine(@PathVariable("id") UUID id, @PathVariable("lineId") UUID lineId) {
        return settlementService.deleteLine(id, lineId);
    }

    @PostMapping(BASE + "/{id}/recalculate")
    @RequiresAction("payroll.settlement.manage")
    public SettlementResponse recalculate(@PathVariable("id") UUID id) {
        return settlementService.recalculate(id);
    }

    @PostMapping(BASE + "/{id}/cancel")
    @RequiresAction("payroll.settlement.manage")
    public SettlementResponse cancel(@PathVariable("id") UUID id, @RequestBody SettlementCancelRequest request) {
        return settlementService.cancel(id, request);
    }

    @PostMapping(BASE + "/{id}/approve")
    @RequiresAction("payroll.settlement.approve")
    public SettlementResponse approve(@PathVariable("id") UUID id) {
        return settlementService.approve(id);
    }

    /** The signed-in leaver's own statement: only once the settlement is approved or paid. */
    @GetMapping("/api/v1/me/settlement")
    @RequiresAction("payroll.settlement.read_own")
    public SettlementResponse ownSettlement() {
        return settlementService.ownSettlement();
    }

    @ExceptionHandler(SettlementNotFoundException.class)
    public ResponseEntity<ApiErrorResponse> handleNotFound(SettlementNotFoundException e) {
        return ResponseEntity.status(HttpStatus.NOT_FOUND)
                .body(ApiErrorResponse.of(ApiError.NOT_FOUND, e.getMessage(), traceId()));
    }

    @ExceptionHandler(EmployeeService.NotFoundException.class)
    public ResponseEntity<ApiErrorResponse> handleEmployeeNotFound(EmployeeService.NotFoundException e) {
        return ResponseEntity.status(HttpStatus.NOT_FOUND)
                .body(ApiErrorResponse.of(ApiError.NOT_FOUND, e.getMessage(), traceId()));
    }

    @ExceptionHandler(SettlementConflictException.class)
    public ResponseEntity<ApiErrorResponse> handleConflict(SettlementConflictException e) {
        return ResponseEntity.status(HttpStatus.CONFLICT)
                .body(ApiErrorResponse.of(ApiError.CONFLICT, e.getMessage(), traceId()));
    }

    /** Two people changed the same settlement at once: the second is asked to load it again. */
    @ExceptionHandler(ObjectOptimisticLockingFailureException.class)
    public ResponseEntity<ApiErrorResponse> handleStale(ObjectOptimisticLockingFailureException e) {
        return ResponseEntity.status(HttpStatus.CONFLICT)
                .body(ApiErrorResponse.of(
                        ApiError.CONFLICT,
                        "This settlement was changed by someone else just now. Load it again.",
                        traceId()));
    }

    @ExceptionHandler(SettlementValidationException.class)
    public ResponseEntity<ApiErrorResponse> handleValidation(SettlementValidationException e) {
        return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                .body(ApiErrorResponse.validation(e.getFieldErrors(), traceId()));
    }

    @ExceptionHandler({HttpMessageNotReadableException.class, MethodArgumentTypeMismatchException.class})
    public ResponseEntity<ApiErrorResponse> handleUnreadable(Exception e) {
        return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                .body(ApiErrorResponse.of(ApiError.VALIDATION_FAILED, "Malformed request", traceId()));
    }

    private static String traceId() {
        String traceId = MDC.get(MdcLoggingContext.CORRELATION_ID_KEY);
        return traceId == null || traceId.isBlank() ? UUID.randomUUID().toString() : traceId;
    }
}
