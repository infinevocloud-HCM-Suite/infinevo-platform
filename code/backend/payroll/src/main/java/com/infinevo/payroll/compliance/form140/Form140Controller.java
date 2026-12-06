package com.infinevo.payroll.compliance.form140;

import com.infinevo.payroll.taxdeclaration.dto.ApiResponse;
import com.infinevo.shared.authz.RequiresAction;
import com.infinevo.shared.entitlement.PlatformModule;
import com.infinevo.shared.entitlement.RequiresModule;
import com.infinevo.shared.error.ApiError;
import com.infinevo.shared.error.ApiErrorResponse;
import com.infinevo.shared.logging.MdcLoggingContext;
import java.util.Locale;
import java.util.Objects;
import java.util.UUID;
import org.slf4j.MDC;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * The Form 140 statement (W-125.10): preview and download for a year and quarter. {@code payroll.tax.view} reads, as
 * Form 138's {@code Form24QController}; recording challans and marking filed stay on the challan endpoints, which need
 * {@code payroll.tax.manage}.
 */
@RestController
@RequestMapping("/api/v1/payroll/compliance/140")
@RequiresModule(PlatformModule.PAYROLL)
public class Form140Controller {

    private final Form140StatementService statementService;

    public Form140Controller(Form140StatementService statementService) {
        this.statementService = Objects.requireNonNull(statementService, "statementService must not be null");
    }

    @GetMapping("/{fy}/{quarter}")
    @RequiresAction(
            value = "payroll.tax.view",
            anyOf = {"payroll.tax.manage"})
    public ResponseEntity<ApiResponse<Form140PreviewResponse>> preview(
            @PathVariable("fy") String financialYear, @PathVariable("quarter") String quarter) {
        return ResponseEntity.ok(
                ApiResponse.ok("Form 140 statement", statementService.preview(financialYear, quarter)));
    }

    @GetMapping("/{fy}/{quarter}/export")
    @RequiresAction(
            value = "payroll.tax.view",
            anyOf = {"payroll.tax.manage"})
    public ResponseEntity<byte[]> export(
            @PathVariable("fy") String financialYear,
            @PathVariable("quarter") String quarter,
            @RequestParam(name = "format", defaultValue = "CSV") String format) {
        byte[] content = statementService.export(financialYear, quarter, format);
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.parseMediaType("text/csv; charset=UTF-8"));
        String filename = String.format(
                "Form140_%s_%s_Statement.csv",
                financialYear.replaceAll("[^0-9-]", ""),
                quarter.toUpperCase(Locale.ROOT).replaceAll("[^Q1-4]", ""));
        headers.set(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"" + filename + "\"");
        return new ResponseEntity<>(content, headers, HttpStatus.OK);
    }

    @ExceptionHandler(Form140ValidationException.class)
    public ResponseEntity<ApiErrorResponse> handleValidation(Form140ValidationException ex) {
        return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                .body(ApiErrorResponse.of(ApiError.VALIDATION_FAILED, ex.getMessage(), getTraceId()));
    }

    private String getTraceId() {
        String traceId = MDC.get(MdcLoggingContext.CORRELATION_ID_KEY);
        return traceId != null ? traceId : UUID.randomUUID().toString();
    }
}
