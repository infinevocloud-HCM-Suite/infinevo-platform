package com.infinevo.payroll.challan;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonValue;

/**
 * Which quarterly TDS return a challan and a filed quarter belong to (W-125.10, V308): Form 138 for salary, Form 140
 * (was 26Q) for consultants, contractors and directors paid as payees. Written to the database and to JSON as
 * {@code "138"} or {@code "140"}.
 */
public enum TdsForm {
    F138("138"),
    F140("140");

    private final String code;

    TdsForm(String code) {
        this.code = code;
    }

    @JsonValue
    public String code() {
        return code;
    }

    /** {@code "138"} or {@code "140"}; null or blank is Form 138, what every caller meant before W-125.10. */
    @JsonCreator
    public static TdsForm parse(String value) {
        if (value == null || value.isBlank()) {
            return F138;
        }
        String v = value.trim();
        for (TdsForm f : values()) {
            if (f.code.equals(v) || f.name().equalsIgnoreCase(v)) {
                return f;
            }
        }
        throw new TdsChallanValidationException("Form must be 138 or 140, was " + value);
    }

    public String label() {
        return "Form " + code;
    }
}
