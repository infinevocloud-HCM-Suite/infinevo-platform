package com.infinevo.core.ai.help;

import java.util.List;
import java.util.Set;

/**
 * One duty guide (W-114.12, W-126.4), shipped as {@code help/roles/<guide>.md}: what those duties are, in sections
 * such as "Every day", each line naming the one screen it needs and, when there is one, the how-to article.
 *
 * @param role the guide identifier, for example {@code hr}
 * @param title the guide's plain name, for example {@code HR}
 * @param requiredActions action codes of which a caller must hold at least one to match this guide
 * @param sections in file order
 */
public record RoleGuide(String role, String title, List<String> requiredActions, List<Section> sections) {

    public RoleGuide {
        requiredActions = requiredActions == null ? List.of() : List.copyOf(requiredActions);
        sections = List.copyOf(sections);
    }

    /** Convenience constructor when no explicit required actions are supplied. */
    public RoleGuide(String role, String title, List<Section> sections) {
        this(role, title, List.of(), sections);
    }

    /** True when the caller holds at least one required action for this guide. */
    public boolean matches(Set<String> heldActions) {
        if (requiredActions.isEmpty() || heldActions == null || heldActions.isEmpty()) {
            return false;
        }
        return requiredActions.stream().anyMatch(heldActions::contains);
    }

    /** The section headings, in order. */
    public List<String> headings() {
        return sections.stream().map(Section::heading).toList();
    }

    /** A heading and its duty lines. */
    public record Section(String heading, List<Line> lines) {

        public Section {
            lines = List.copyOf(lines);
        }
    }

    /**
     * One duty.
     *
     * @param text the words, with the markers taken out
     * @param screen the menu key the duty needs, for example {@code core.leave.requests}
     * @param article the how-to article id, or {@code null}
     * @param action an action the duty needs beyond opening the screen (approving on a screen anyone with read can
     *     open), or {@code null}; never returned to the model
     */
    public record Line(String text, String screen, String article, String action) {

        /** A line needing no extra action. */
        public Line(String text, String screen, String article) {
            this(text, screen, article, null);
        }
    }
}
