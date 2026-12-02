package com.infinevo.hrms.exit;

import java.util.Locale;

/** The two letters of an exit (W-103.5). The path names them in lower case: {@code experience}, {@code relieving}. */
public enum ExitLetterKind {
    EXPERIENCE,
    RELIEVING;

    /** The kind a path names, or a 400 naming the field. */
    static ExitLetterKind fromPath(String kind) {
        if (kind != null) {
            for (ExitLetterKind k : values()) {
                if (k.name().equals(kind.trim().toUpperCase(Locale.ROOT))) {
                    return k;
                }
            }
        }
        throw new ExitValidationException("kind", "kind must be experience or relieving");
    }
}
