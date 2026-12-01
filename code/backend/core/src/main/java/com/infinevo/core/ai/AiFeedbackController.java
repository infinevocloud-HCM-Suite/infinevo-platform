package com.infinevo.core.ai;

import com.infinevo.shared.authz.RequiresAction;
import com.infinevo.shared.error.ApiError;
import com.infinevo.shared.error.ApiErrorResponse;
import com.infinevo.shared.logging.MdcLoggingContext;
import java.util.Objects;
import java.util.UUID;
import org.slf4j.MDC;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

/**
 * Thumbs up or down on one of the caller's own helper answers (W-114.25). Needs {@code core.ai.use} and nothing else:
 * the customer's switch and the monthly cap are not asked, because a rating calls no model. Anyone but the owner of
 * the chat, and any id that is not a helper answer, gets {@code 404}.
 */
@RestController
@RequestMapping("/api/v1/ai/messages/{messageId}/feedback")
public class AiFeedbackController {

    private final AiFeedbackService feedbackService;

    public AiFeedbackController(AiFeedbackService feedbackService) {
        this.feedbackService = Objects.requireNonNull(feedbackService, "feedbackService must not be null");
    }

    /** Sets or replaces the rating. {@code 400} for a rating or reason outside the lists, or a reason with UP. */
    @PutMapping
    @RequiresAction("core.ai.use")
    public AiMessageResponse.Feedback set(
            @PathVariable("messageId") UUID messageId, @RequestBody(required = false) AiFeedbackRequest request) {
        if (request == null) {
            throw new IllegalArgumentException("rating must be UP or DOWN");
        }
        return feedbackService.set(messageId, rating(request.rating()), reason(request.reasonCode()));
    }

    /** Removes the rating. {@code 204} also when there was none. */
    @DeleteMapping
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @RequiresAction("core.ai.use")
    public void remove(@PathVariable("messageId") UUID messageId) {
        feedbackService.remove(messageId);
    }

    private static AiFeedbackRating rating(String value) {
        for (AiFeedbackRating rating : AiFeedbackRating.values()) {
            if (rating.name().equals(value)) {
                return rating;
            }
        }
        throw new IllegalArgumentException("rating must be UP or DOWN");
    }

    private static AiFeedbackReason reason(String value) {
        if (value == null) {
            return null;
        }
        for (AiFeedbackReason reason : AiFeedbackReason.values()) {
            if (reason.name().equals(value)) {
                return reason;
            }
        }
        throw new IllegalArgumentException("reasonCode must be WRONG_FIGURE, DID_NOT_ANSWER or OTHER");
    }

    @ExceptionHandler(AiMessageNotFoundException.class)
    public ResponseEntity<ApiErrorResponse> handleNotFound(AiMessageNotFoundException e) {
        return ResponseEntity.status(HttpStatus.NOT_FOUND)
                .body(ApiErrorResponse.of(ApiError.NOT_FOUND, e.getMessage(), traceId()));
    }

    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<ApiErrorResponse> handleIllegalArgument(IllegalArgumentException e) {
        return badRequest(e.getMessage());
    }

    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    public ResponseEntity<ApiErrorResponse> handleTypeMismatch(MethodArgumentTypeMismatchException e) {
        return badRequest("Invalid value for " + e.getName());
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<ApiErrorResponse> handleUnreadable(HttpMessageNotReadableException e) {
        return badRequest("The request body is not valid JSON");
    }

    private static ResponseEntity<ApiErrorResponse> badRequest(String message) {
        return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                .body(ApiErrorResponse.of(ApiError.VALIDATION_FAILED, message, traceId()));
    }

    private static String traceId() {
        String traceId = MDC.get(MdcLoggingContext.CORRELATION_ID_KEY);
        return traceId == null || traceId.isBlank()
                ? UUID.randomUUID().toString().substring(0, 8)
                : traceId;
    }
}
