package com.infinevo.core.ai.home;

/**
 * One role tile on the AI helper home view (W-114.37).
 */
public record AiHomeTile(String id, String label, Integer count, String hint, Kind kind, String prompt, String route) {

    public enum Kind {
        OPEN_SCREEN,
        ASK
    }
}
