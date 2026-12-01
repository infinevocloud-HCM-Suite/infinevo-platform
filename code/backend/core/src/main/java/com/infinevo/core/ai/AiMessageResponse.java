package com.infinevo.core.ai;

import java.time.Instant;
import java.util.UUID;

/**
 * One message as the API shows it (W-114.3). {@code proposedAction} is {@code { intentId }} on an assistant message
 * that proposed an action, else {@code null}; the card reads the intent's state from {@code W-114.8}'s endpoint.
 * {@code feedback} is the owner's rating of an assistant message (W-114.25), else {@code null}.
 */
public record AiMessageResponse(
        UUID id,
        AiMessageRole role,
        String content,
        Instant createdAt,
        ProposedAction proposedAction,
        Feedback feedback) {

    /** The action an assistant message proposed. */
    public record ProposedAction(UUID intentId) {}

    /** The rating of an assistant message; {@code reasonCode} only ever with {@code DOWN}. */
    public record Feedback(AiFeedbackRating rating, AiFeedbackReason reasonCode) {}
}
