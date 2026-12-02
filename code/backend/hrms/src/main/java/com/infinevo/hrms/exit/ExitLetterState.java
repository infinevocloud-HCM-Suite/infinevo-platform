package com.infinevo.hrms.exit;

import java.time.LocalDate;

/**
 * Whether one letter of an exit can be opened (W-103.5 §8), as the exit page and the portal show it.
 *
 * @param notReadyReason why it cannot be opened yet, in words; null when it can
 * @param issuedOn the date printed on it, set the first time it was opened; null until then
 */
public record ExitLetterState(ExitLetterKind kind, boolean available, String notReadyReason, LocalDate issuedOn) {}
