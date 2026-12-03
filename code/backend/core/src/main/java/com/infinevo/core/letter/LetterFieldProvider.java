package com.infinevo.core.letter;

import java.util.List;
import java.util.UUID;

/**
 * The fields of one letter type, supplied by the module that owns the data (W-124.4) - payroll for
 * {@link LetterType#SALARY_REVISION}. Core never reads another module's tables; it asks the provider.
 */
public interface LetterFieldProvider {

    LetterType type();

    /** This type's own fields, in picker order. The common fields are core's ({@link LetterFields#COMMON}). */
    List<LetterField> fields();

    /** Sample values for a preview from the template screen, with no real employee. */
    LetterValues sample();

    /**
     * The values for one subject - for a salary revision, a salary version id - in the bound tenant. Checks the
     * caller may read that data, and throws {@link LetterErrors.NotFound} when the subject does not exist.
     */
    LetterValues values(UUID subjectId);
}
