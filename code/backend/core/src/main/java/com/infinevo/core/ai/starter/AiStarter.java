package com.infinevo.core.ai.starter;

import java.util.List;

/**
 * One suggested question or task for an empty chat (W-114.22, W-126.4).
 *
 * @param id stable id, unique in the registry
 * @param label what the chip shows, at most 40 characters
 * @param prompt what is sent when the chip is clicked
 * @param kind a question, or a task the helper does after Confirm
 * @param toolName the tool that answers it; the starter exists for a caller only when that tool is offered to them
 * @param screenKey a menu key that must also be in the caller's menu, or {@code null}
 * @param group the action group used for round-robin chip ordering
 * @param requiredActions action codes of which the caller must hold at least one (empty means any caller)
 */
public record AiStarter(
        String id,
        String label,
        String prompt,
        Kind kind,
        String toolName,
        String screenKey,
        String group,
        List<String> requiredActions) {

    public enum Kind {
        QUESTION,
        TASK
    }

    public AiStarter {
        requiredActions = requiredActions == null ? List.of() : List.copyOf(requiredActions);
    }
}
