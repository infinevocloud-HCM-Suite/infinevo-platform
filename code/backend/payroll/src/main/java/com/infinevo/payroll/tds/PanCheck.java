package com.infinevo.payroll.tds;

import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Whether a PAN is valid for salary TDS and the TDS return (W-125.4 §2): present and matching
 * {@code [A-Z]{5}[0-9]{4}[A-Z]} after trim and upper case.
 *
 * <p>The one place the pattern is held, so the Form 138 file ({@code Form24QAnnexure1ServiceImpl},
 * {@code Form24QAnnexure2ServiceImpl}) and the deduction ({@link NoPanFloor}) can never disagree. A
 * well-formed PAN counts as valid: no inoperative-PAN flag exists on the employee record (spec §2 row 5).
 */
public final class PanCheck {

    private static final Pattern PAN = Pattern.compile("^[A-Z]{5}[0-9]{4}[A-Z]$");

    private PanCheck() {}

    /** True when {@code pan}, trimmed and upper-cased, is a well-formed PAN. */
    public static boolean valid(String pan) {
        return normalised(pan) != null;
    }

    /** The PAN trimmed and upper-cased when it is valid; {@code null} when it is missing or malformed. */
    public static String normalised(String pan) {
        if (pan == null) {
            return null;
        }
        String candidate = pan.trim().toUpperCase(Locale.ROOT);
        return PAN.matcher(candidate).matches() ? candidate : null;
    }
}
