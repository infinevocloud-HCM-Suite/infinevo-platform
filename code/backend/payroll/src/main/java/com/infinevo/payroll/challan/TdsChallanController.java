package com.infinevo.payroll.challan;

import com.infinevo.payroll.taxdeclaration.dto.ApiResponse;
import com.infinevo.shared.authz.RequiresAction;
import com.infinevo.shared.entitlement.PlatformModule;
import com.infinevo.shared.entitlement.RequiresModule;
import com.infinevo.shared.error.ApiError;
import com.infinevo.shared.error.ApiErrorResponse;
import com.infinevo.shared.logging.MdcLoggingContext;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.slf4j.MDC;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * REST controller for ITNS 281 TDS Challan recording and allocation (W-89.1). W-125.10: {@code form} ({@code 138}
 * default, or {@code 140}) on the list, the filed quarters, mark filed and reopen; a Form 140 challan is allocated to
 * payee deductions through {@code /{id}/deduction-candidates} and {@code /{id}/allocate-deductions}.
 */
@RestController
@RequiresModule(PlatformModule.PAYROLL)
@RequestMapping("/api/v1/payroll/compliance/challans")
public class TdsChallanController {

    private final TdsChallanService challanService;
    private final PayeeAllocationService payeeAllocationService;

    public TdsChallanController(TdsChallanService challanService, PayeeAllocationService payeeAllocationService) {
        this.challanService = Objects.requireNonNull(challanService, "challanService must not be null");
        this.payeeAllocationService =
                Objects.requireNonNull(payeeAllocationService, "payeeAllocationService must not be null");
    }

    @PostMapping
    @RequiresAction("payroll.tax.manage")
    public ResponseEntity<ApiResponse<TdsChallanResponse>> create(@RequestBody TdsChallanRequest request) {
        TdsChallanResponse response = challanService.create(request);
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(ApiResponse.created("TDS Challan created successfully", response));
    }

    @GetMapping
    @RequiresAction(
            value = "payroll.tax.view",
            anyOf = {"payroll.tax.manage"})
    public ResponseEntity<ApiResponse<List<TdsChallanResponse>>> list(
            @RequestParam("financialYear") String financialYear,
            @RequestParam(value = "quarter", required = false) String quarter,
            @RequestParam(value = "form", defaultValue = "138") String form) {
        List<TdsChallanResponse> list = challanService.list(TdsForm.parse(form), financialYear, quarter);
        return ResponseEntity.ok(ApiResponse.ok("TDS Challans retrieved successfully", list));
    }

    @GetMapping("/{id}")
    @RequiresAction(
            value = "payroll.tax.view",
            anyOf = {"payroll.tax.manage"})
    public ResponseEntity<ApiResponse<TdsChallanResponse>> get(@PathVariable("id") UUID id) {
        TdsChallanResponse response = challanService
                .findById(id)
                .orElseThrow(() -> new TdsChallanNotFoundException("TDS Challan not found: " + id));
        return ResponseEntity.ok(ApiResponse.ok("TDS Challan retrieved successfully", response));
    }

    @PutMapping("/{id}")
    @RequiresAction("payroll.tax.manage")
    public ResponseEntity<ApiResponse<TdsChallanResponse>> update(
            @PathVariable("id") UUID id, @RequestBody TdsChallanRequest request) {
        TdsChallanResponse response = challanService.update(id, request);
        return ResponseEntity.ok(ApiResponse.ok("TDS Challan updated successfully", response));
    }

    @DeleteMapping("/{id}")
    @RequiresAction("payroll.tax.manage")
    public ResponseEntity<Void> delete(@PathVariable("id") UUID id) {
        challanService.delete(id);
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/{id}/allocate")
    @RequiresAction("payroll.tax.manage")
    public ResponseEntity<ApiResponse<TdsChallanResponse>> allocate(
            @PathVariable("id") UUID id, @RequestBody ChallanAllocationRequest request) {
        TdsChallanResponse response = challanService.allocate(id, request);
        return ResponseEntity.ok(ApiResponse.ok("TDS Challan allocated successfully", response));
    }

    @GetMapping("/{id}/allocations")
    @RequiresAction(
            value = "payroll.tax.view",
            anyOf = {"payroll.tax.manage"})
    public ResponseEntity<ApiResponse<List<TdsChallanAllocationResponse>>> listAllocations(
            @PathVariable("id") UUID id) {
        return ResponseEntity.ok(ApiResponse.ok("TDS challan allocations", challanService.listAllocations(id)));
    }

    @GetMapping("/{id}/allocation-candidates")
    @RequiresAction(
            value = "payroll.tax.view",
            anyOf = {"payroll.tax.manage"})
    public ResponseEntity<ApiResponse<List<AllocationCandidate>>> candidates(@PathVariable("id") UUID id) {
        return ResponseEntity.ok(ApiResponse.ok("Employees with TDS this quarter", challanService.candidates(id)));
    }

    /** W-125.10: a Form 140 challan's candidates, the payee TDS deductions of its quarter. */
    @GetMapping("/{id}/deduction-candidates")
    @RequiresAction(
            value = "payroll.tax.view",
            anyOf = {"payroll.tax.manage"})
    public ResponseEntity<ApiResponse<List<PayeeAllocationCandidate>>> deductionCandidates(
            @PathVariable("id") UUID id) {
        return ResponseEntity.ok(
                ApiResponse.ok("Payee TDS deductions this quarter", payeeAllocationService.candidates(id)));
    }

    /** W-125.10: a Form 140 challan's allocations, one per payee deduction. */
    @GetMapping("/{id}/deduction-allocations")
    @RequiresAction(
            value = "payroll.tax.view",
            anyOf = {"payroll.tax.manage"})
    public ResponseEntity<ApiResponse<List<PayeeDeductionChallan>>> deductionAllocations(@PathVariable("id") UUID id) {
        return ResponseEntity.ok(
                ApiResponse.ok("TDS challan allocations to payee deductions", payeeAllocationService.allocations(id)));
    }

    /** W-125.10: allocates a Form 140 challan to payee TDS deductions. */
    @PostMapping("/{id}/allocate-deductions")
    @RequiresAction("payroll.tax.manage")
    public ResponseEntity<ApiResponse<TdsChallanResponse>> allocateDeductions(
            @PathVariable("id") UUID id, @RequestBody PayeeAllocationRequest request) {
        return ResponseEntity.ok(
                ApiResponse.ok("TDS Challan allocated successfully", payeeAllocationService.allocate(id, request)));
    }

    @GetMapping("/returns")
    @RequiresAction(
            value = "payroll.tax.view",
            anyOf = {"payroll.tax.manage"})
    public ResponseEntity<ApiResponse<List<TdsReturnResponse>>> returns(
            @RequestParam("financialYear") String financialYear,
            @RequestParam(value = "form", defaultValue = "138") String form) {
        return ResponseEntity.ok(
                ApiResponse.ok("Filed quarters", challanService.returns(TdsForm.parse(form), financialYear)));
    }

    @PostMapping("/returns/{financialYear}/{quarter}")
    @RequiresAction("payroll.tax.manage")
    public ResponseEntity<ApiResponse<TdsReturnResponse>> markFiled(
            @PathVariable("financialYear") String financialYear,
            @PathVariable("quarter") String quarter,
            @RequestParam(value = "form", defaultValue = "138") String form,
            @RequestBody TdsReturnRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(ApiResponse.created(
                        "Quarter marked filed",
                        challanService.markFiled(TdsForm.parse(form), financialYear, quarter, request)));
    }

    @DeleteMapping("/returns/{financialYear}/{quarter}")
    @RequiresAction("payroll.tax.manage")
    public ResponseEntity<Void> reopen(
            @PathVariable("financialYear") String financialYear,
            @PathVariable("quarter") String quarter,
            @RequestParam(value = "form", defaultValue = "138") String form) {
        challanService.reopen(TdsForm.parse(form), financialYear, quarter);
        return ResponseEntity.noContent().build();
    }

    @ExceptionHandler(TdsChallanValidationException.class)
    public ResponseEntity<ApiErrorResponse> handleValidation(TdsChallanValidationException ex) {
        return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                .body(ApiErrorResponse.of(ApiError.VALIDATION_FAILED, ex.getMessage(), getTraceId()));
    }

    @ExceptionHandler(TdsChallanNotFoundException.class)
    public ResponseEntity<ApiErrorResponse> handleNotFound(TdsChallanNotFoundException ex) {
        return ResponseEntity.status(HttpStatus.NOT_FOUND)
                .body(ApiErrorResponse.of(ApiError.NOT_FOUND, ex.getMessage(), getTraceId()));
    }

    private String getTraceId() {
        String traceId = MDC.get(MdcLoggingContext.CORRELATION_ID_KEY);
        return traceId != null ? traceId : UUID.randomUUID().toString();
    }
}
