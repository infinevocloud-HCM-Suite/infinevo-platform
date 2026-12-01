package com.infinevo.core.tenant;

import java.util.Map;

/**
 * How one customer's users rated the helper answers (W-114.25), for the platform admin: numbers only - no message
 * id, no user id, no text. The ratings that exist now, so at most the last 30 days: a rating is deleted with its chat.
 *
 * @param downByReason the thumbs down split by reason code, with {@code NONE} for a thumbs down given no reason
 */
public record AiFeedbackCounts(long up, long down, Map<String, Long> downByReason) {

    /** The {@code downByReason} key of a thumbs down with no reason code. */
    public static final String NO_REASON = "NONE";
}
