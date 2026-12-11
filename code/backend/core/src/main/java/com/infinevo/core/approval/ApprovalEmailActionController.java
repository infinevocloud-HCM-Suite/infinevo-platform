package com.infinevo.core.approval;

import com.infinevo.shared.error.ApiError;
import com.infinevo.shared.error.ApiErrorResponse;
import com.infinevo.shared.logging.MdcLoggingContext;
import com.infinevo.shared.security.PublicEndpoints;
import java.util.Objects;
import java.util.UUID;
import org.slf4j.MDC;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Public endpoints for previewing and confirming single-use email approval actions without requiring
 * a browser login session (registered in {@link PublicEndpoints}).
 */
@RestController
public class ApprovalEmailActionController {

    private final ApprovalEmailActionService emailActionService;

    public ApprovalEmailActionController(ApprovalEmailActionService emailActionService) {
        this.emailActionService = Objects.requireNonNull(emailActionService, "emailActionService must not be null");
    }

    @GetMapping(PublicEndpoints.APPROVAL_EMAIL_PREVIEW)
    public ResponseEntity<ApprovalEmailActionService.EmailActionPreviewResponse> preview(
            @RequestParam(value = "token", required = false) String token) {
        return ResponseEntity.ok(emailActionService.preview(token));
    }

    @PostMapping(PublicEndpoints.APPROVAL_EMAIL_CONFIRM)
    public ResponseEntity<ApprovalEmailActionService.EmailActionConfirmResponse> confirm(
            @RequestBody ApprovalEmailActionService.EmailActionConfirmRequest request) {
        if (request == null) {
            throw new IllegalArgumentException("Request body is required");
        }
        return ResponseEntity.ok(emailActionService.confirm(request.token(), request.comment()));
    }

    @ExceptionHandler(ApprovalEmailActionService.InvalidEmailActionTokenException.class)
    public ResponseEntity<ApiErrorResponse> handleInvalidToken(
            ApprovalEmailActionService.InvalidEmailActionTokenException e) {
        return ResponseEntity.status(HttpStatus.NOT_FOUND)
                .body(ApiErrorResponse.of(ApiError.NOT_FOUND, e.getMessage(), traceId()));
    }

    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<ApiErrorResponse> handleValidation(IllegalArgumentException e) {
        return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                .body(ApiErrorResponse.of(ApiError.VALIDATION_FAILED, e.getMessage(), traceId()));
    }

    @ExceptionHandler(IllegalStateException.class)
    public ResponseEntity<ApiErrorResponse> handleConflict(IllegalStateException e) {
        return ResponseEntity.status(HttpStatus.CONFLICT)
                .body(ApiErrorResponse.of(ApiError.CONFLICT, e.getMessage(), traceId()));
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<ApiErrorResponse> handleUnreadableBody(HttpMessageNotReadableException e) {
        return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                .body(ApiErrorResponse.of(ApiError.VALIDATION_FAILED, "Invalid request body", traceId()));
    }

    private static String traceId() {
        String traceId = MDC.get(MdcLoggingContext.CORRELATION_ID_KEY);
        return traceId == null || traceId.isBlank()
                ? UUID.randomUUID().toString().substring(0, 8)
                : traceId;
    }
}
