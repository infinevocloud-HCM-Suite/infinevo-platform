package com.infinevo.core.ai;

import java.util.UUID;

/**
 * No helper answer with this id belongs to the caller (W-114.25). A message of another user or another tenant, a
 * {@code USER} or {@code TOOL} message and an unknown id are all reported the same way, so the answer gives away
 * nothing. Answers {@code 404 NOT_FOUND}.
 */
public class AiMessageNotFoundException extends RuntimeException {

    public AiMessageNotFoundException(UUID id) {
        super("AI message " + id + " not found");
    }
}
