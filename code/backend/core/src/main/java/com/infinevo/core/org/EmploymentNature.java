package com.infinevo.core.org;

/**
 * What an employment type means in law and in pay (W-125.1) — {@code core.employment_type.nature},
 * {@code V304__employment_type_master.sql} (the CHECK holds exactly these four names).
 *
 * <p>Fixed in code. HR picks one for each type and never adds one: payroll (W-125.3) and leave
 * (W-125.2) branch on the nature, never on the type's code, so a company can call its types anything
 * and the rules still follow.
 *
 * <p>Stored as the string name, never as an ordinal.
 */
public enum EmploymentNature {
    EMPLOYEE("Employee", "On the payroll and paid a salary."),
    APPRENTICE("Apprentice", "On the payroll and paid a stipend, under the Apprentices Act."),
    NON_EMPLOYEE("Not an employee", "A consultant or contractor; paid against an invoice, not a salary."),
    NON_EXEC_DIRECTOR("Non-executive director", "A director who is not an employee; paid sitting fees, not a salary.");

    private final String label;
    private final String meaning;

    EmploymentNature(String label, String meaning) {
        this.label = label;
        this.meaning = meaning;
    }

    /** True for the two natures the pay run pays a salary to; false for the two it leaves out (W-125.3). */
    public boolean paidBySalary() {
        return this == EMPLOYEE || this == APPRENTICE;
    }

    /** The nature in plain words, as a card or a screen shows it. */
    public String label() {
        return label;
    }

    /** One sentence on what this nature does. */
    public String meaning() {
        return meaning;
    }

    /** The label and its meaning together, for a confirm card. */
    public String inWords() {
        return label + " — " + meaning;
    }
}
