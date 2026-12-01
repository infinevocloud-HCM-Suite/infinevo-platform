package com.infinevo.core.ai;

import java.util.UUID;

/**
 * Thumbs up or down on one of the caller's own helper answers (W-114.25). One rating per message; the owner of the
 * chat may change it or take it back. Calls no model and counts against nothing.
 */
public interface AiFeedbackService {

    /**
     * Sets or replaces the rating of an {@code ASSISTANT} message of one of the caller's chats.
     *
     * @param reason allowed with {@link AiFeedbackRating#DOWN} only, else {@code null}
     * @throws AiMessageNotFoundException when the message is not an answer in one of the caller's chats
     * @throws IllegalArgumentException when the rating is missing or a reason comes with {@code UP}
     */
    AiMessageResponse.Feedback set(UUID messageId, AiFeedbackRating rating, AiFeedbackReason reason);

    /**
     * Removes the rating, if there is one.
     *
     * @throws AiMessageNotFoundException when the message is not an answer in one of the caller's chats
     */
    void remove(UUID messageId);
}
