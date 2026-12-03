package com.infinevo.core.letter;

import java.util.Map;
import java.util.UUID;

/**
 * What one letter is filled with (W-124.4): the employee it is for, a title for its file name, and a value for
 * each of the provider's fields. The common fields (employee, company, signatory, issue date) are added by core.
 *
 * @param employeeId the employee the letter is issued to
 * @param fileTitle the start of the file name, e.g. {@code Salary revision 2026-04-01}
 */
public record LetterValues(
        UUID employeeId, String fileTitle, Map<String, String> text, Map<String, LetterTable> tables) {

    public LetterValues {
        text = Map.copyOf(text);
        tables = Map.copyOf(tables);
    }
}
