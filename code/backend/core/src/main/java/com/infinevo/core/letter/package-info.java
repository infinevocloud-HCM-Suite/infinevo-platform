/**
 * W-124.4: letter templates for every HR letter, and the letters issued from them.
 *
 * <p>A template is written in the editor (cleaned HTML with {@code {{field}}} placeholders, an optional letterhead)
 * or uploaded as a Word {@code .docx}. A module supplies the fields of one letter type through a
 * {@link com.infinevo.core.letter.LetterFieldProvider} - payroll's salary revision letter first. Issuing fills the
 * template, stores the file in the employee's documents ({@code HR_LETTER}) and records it; sending emails a link.
 */
package com.infinevo.core.letter;
