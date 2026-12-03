package com.infinevo.core.letter;

import java.util.List;

/** The fields every letter has, whatever its type (W-124.4). Filled by core from the employee, tenant and template. */
public final class LetterFields {

    public static final List<LetterField> COMMON = List.of(
            LetterField.text("employee_name", "Employee name", "Asha Verma"),
            LetterField.text("employee_first_name", "Employee first name", "Asha"),
            LetterField.text("employee_number", "Employee number", "P021"),
            LetterField.text("designation", "Designation", "Senior Engineer"),
            LetterField.text("department", "Department", "Engineering"),
            LetterField.text("date_of_joining", "Date of joining", "1 June 2022"),
            LetterField.text("issue_date", "Issue date", "3 December 2026"),
            LetterField.text("company_name", "Company name", "Infinevo Test Co"),
            LetterField.text("signatory_name", "Signatory name", "Priya Nair"),
            LetterField.text("signatory_title", "Signatory title", "Head of HR"));

    private LetterFields() {}
}
