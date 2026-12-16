package com.infinevo.core.ai.home;

import com.fasterxml.jackson.annotation.JsonIgnore;

/**
 * One role tile on the AI helper home view (W-114.37).
 */
public record AiHomeTile(
        String id,
        String label,
        Integer count,
        String hint,
        Kind kind,
        String prompt,
        String route,
        @JsonIgnore Integer attention) {

    /** A tile whose whole count is new work for the badge. */
    public AiHomeTile(String id, String label, Integer count, String hint, Kind kind, String prompt, String route) {
        this(id, label, count, hint, kind, prompt, route, count);
    }

    /**
     * What this tile adds to the helper's badge: its count, less anything another tile already counts
     * (claims are counted once, by the approvals tile).
     */
    public int attentionCount() {
        Integer n = attention;
        return n != null && n > 0 ? n : 0;
    }

    public enum Kind {
        OPEN_SCREEN,
        ASK
    }
}
