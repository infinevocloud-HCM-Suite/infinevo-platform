package com.infinevo.hrms.exit;

import java.time.LocalDate;
import java.util.List;

/**
 * One letter as the browser lays it out and prints it (W-103.5 §8): the facts and the paragraphs in standard words,
 * filled on the server. There is no PDF: "Download" is the browser's Save as PDF.
 *
 * @param title the heading over the letter ("EXPERIENCE CERTIFICATE"); null for the relieving letter
 * @param addressee "TO WHOM IT MAY CONCERN" on the experience letter; null on the relieving letter
 * @param recipient the relieving letter's name and number lines; empty on the experience letter
 * @param subject "Relieving letter"; null on the experience letter
 * @param salutation "Dear Asha,"; null on the experience letter
 * @param signatoryName null prints no name line
 */
public record ExitLetterResponse(
        ExitLetterKind kind,
        String employeeName,
        LocalDate issuedOn,
        String companyName,
        List<String> companyAddress,
        String title,
        String addressee,
        List<String> recipient,
        String subject,
        String salutation,
        List<String> paragraphs,
        String closing,
        String signatoryName,
        String signatoryTitle) {}
