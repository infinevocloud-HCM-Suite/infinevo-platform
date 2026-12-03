package com.infinevo.core.letter;

/**
 * The kinds of HR letter a template can be for (W-124.4). Closed: a new type is a code change, a field provider in
 * the module that owns its data, and a widened CHECK on {@code core.letter_template} and {@code core.letter_issue}.
 */
public enum LetterType {
    /** A salary version: old and new CTC, the salary table, variable pay. Fields from payroll. */
    SALARY_REVISION("Salary revision letter");

    private final String label;

    LetterType(String label) {
        this.label = label;
    }

    /** What the employee and HR read, e.g. in the email: "Your Salary revision letter". */
    public String label() {
        return label;
    }
}
