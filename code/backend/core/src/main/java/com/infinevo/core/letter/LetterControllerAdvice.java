package com.infinevo.core.letter;

import com.infinevo.core.document.DocumentService;
import com.infinevo.core.employee.EmployeeService;
import com.infinevo.shared.error.ApiError;
import com.infinevo.shared.error.ApiErrorResponse;
import com.infinevo.shared.logging.MdcLoggingContext;
import java.util.UUID;
import org.slf4j.MDC;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/** Maps the letter errors, and the document store's, to the shared error body (W-124.4). */
@RestControllerAdvice(assignableTypes = {LetterTemplateController.class, LetterController.class})
@Order(Ordered.HIGHEST_PRECEDENCE)
public class LetterControllerAdvice {

    @ExceptionHandler(LetterErrors.Invalid.class)
    public ResponseEntity<ApiErrorResponse> invalid(LetterErrors.Invalid e) {
        return ResponseEntity.badRequest().body(ApiErrorResponse.validation(e.fieldErrors(), traceId()));
    }

    @ExceptionHandler(LetterErrors.NotFound.class)
    public ResponseEntity<ApiErrorResponse> notFound(LetterErrors.NotFound e) {
        return status(HttpStatus.NOT_FOUND, ApiError.NOT_FOUND, e.getMessage());
    }

    @ExceptionHandler(EmployeeService.NotFoundException.class)
    public ResponseEntity<ApiErrorResponse> noEmployee(EmployeeService.NotFoundException e) {
        return status(HttpStatus.NOT_FOUND, ApiError.NOT_FOUND, e.getMessage());
    }

    @ExceptionHandler(LetterErrors.Conflict.class)
    public ResponseEntity<ApiErrorResponse> conflict(LetterErrors.Conflict e) {
        return status(HttpStatus.CONFLICT, ApiError.CONFLICT, e.getMessage());
    }

    @ExceptionHandler(DocumentService.ValidationException.class)
    public ResponseEntity<ApiErrorResponse> documentInvalid(DocumentService.ValidationException e) {
        return ResponseEntity.badRequest().body(ApiErrorResponse.validation(e.fieldErrors(), traceId()));
    }

    @ExceptionHandler(DocumentService.TooLargeException.class)
    public ResponseEntity<ApiErrorResponse> tooLarge(DocumentService.TooLargeException e) {
        return status(HttpStatus.PAYLOAD_TOO_LARGE, ApiError.VALIDATION_FAILED, e.getMessage());
    }

    @ExceptionHandler(DocumentService.UnsupportedTypeException.class)
    public ResponseEntity<ApiErrorResponse> unsupported(DocumentService.UnsupportedTypeException e) {
        return status(HttpStatus.UNSUPPORTED_MEDIA_TYPE, ApiError.VALIDATION_FAILED, e.getMessage());
    }

    @ExceptionHandler(DocumentService.NotFoundException.class)
    public ResponseEntity<ApiErrorResponse> noDocument(DocumentService.NotFoundException e) {
        return status(HttpStatus.NOT_FOUND, ApiError.NOT_FOUND, e.getMessage());
    }

    @ExceptionHandler(DocumentService.StorageUnavailableException.class)
    public ResponseEntity<ApiErrorResponse> noStorage(DocumentService.StorageUnavailableException e) {
        return status(HttpStatus.SERVICE_UNAVAILABLE, ApiError.INTERNAL, e.getMessage());
    }

    private static ResponseEntity<ApiErrorResponse> status(HttpStatus status, ApiError error, String message) {
        return ResponseEntity.status(status).body(ApiErrorResponse.of(error, message, traceId()));
    }

    private static String traceId() {
        String traceId = MDC.get(MdcLoggingContext.CORRELATION_ID_KEY);
        return traceId == null || traceId.isBlank()
                ? UUID.randomUUID().toString().substring(0, 8)
                : traceId;
    }
}
