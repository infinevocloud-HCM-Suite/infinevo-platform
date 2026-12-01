package com.infinevo.core.ai;

/**
 * The body of {@code PUT /api/v1/ai/messages/{messageId}/feedback} (W-114.25): {@code rating} is {@code UP} or
 * {@code DOWN}; {@code reasonCode} is optional and allowed with {@code DOWN} only. Both arrive as text so a wrong value
 * is refused with a message that names it. There is no text field; any other field in the body is ignored.
 */
public record AiFeedbackRequest(String rating, String reasonCode) {}
