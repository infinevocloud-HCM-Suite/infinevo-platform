package com.infinevo.hrms.exit;

import com.infinevo.core.exit.ExitReason;
import com.infinevo.core.exit.FinalSettlementFacts;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * The letters' rules and standard words (W-103 §8), with nothing read from the database: when each letter can be
 * opened, and what it says. P6: the experience letter for {@code TERMINATION} leaves out the line that praises the
 * employee. P7: no relieving letter is issued for {@code DEATH}, and the experience letter for {@code DEATH} (given
 * to the family) has neither the praise line nor the "We wish ... every success in the future" line.
 */
final class ExitLetterBuilder {

    static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("d MMMM yyyy", Locale.ENGLISH);

    static final String EXPERIENCE_NOT_CONFIRMED = "The experience letter is ready once HR confirms the exit.";
    static final String EXPERIENCE_FROM = "The experience letter is ready from the last working day, ";
    static final String RELIEVING_DEATH = "No relieving letter is issued when an employee has died. The experience"
            + " letter can be given to the family.";
    static final String RELIEVING_NOT_LEFT = "The relieving letter is ready once the employee is marked as left.";
    static final String RELIEVING_NOT_PAID = "The relieving letter is ready once the final settlement is paid.";
    static final String RELIEVING_NOT_CLEARED = "The relieving letter is ready once the clearance is complete.";

    private ExitLetterBuilder() {}

    /** Whether the experience letter can be opened: from the last working day, on a confirmed or left exit. */
    static ExitLetterState experience(EmployeeExit exit, LocalDate today) {
        String reason = null;
        if (exit.getStatus() != ExitStatus.CONFIRMED && exit.getStatus() != ExitStatus.LEFT) {
            reason = EXPERIENCE_NOT_CONFIRMED;
        } else if (exit.getLastWorkingDay() == null || today.isBefore(exit.getLastWorkingDay())) {
            reason = EXPERIENCE_FROM
                    + (exit.getLastWorkingDay() == null ? "once it is set" : DATE.format(exit.getLastWorkingDay()))
                    + ".";
        }
        return new ExitLetterState(
                ExitLetterKind.EXPERIENCE, reason == null, reason, exit.getExperienceLetterIssuedOn());
    }

    /**
     * Whether the relieving letter can be opened: the employee left and the settlement is paid; for a company
     * without Payroll, left and the clearance complete. Never for a death (P7).
     *
     * @param payroll whether the company holds Payroll
     * @param settlement the final settlement payroll reports, or null
     */
    static ExitLetterState relieving(
            EmployeeExit exit, boolean payroll, FinalSettlementFacts.FinalSettlement settlement) {
        String reason = null;
        if (exit.getReason() == ExitReason.DEATH) {
            reason = RELIEVING_DEATH;
        } else if (exit.getStatus() != ExitStatus.LEFT) {
            reason = RELIEVING_NOT_LEFT;
        } else if (payroll) {
            if (settlement == null || settlement.status() != FinalSettlementFacts.Status.PAID) {
                reason = RELIEVING_NOT_PAID;
            }
        } else if (exit.getClearanceCompletedAt() == null) {
            reason = RELIEVING_NOT_CLEARED;
        }
        return new ExitLetterState(ExitLetterKind.RELIEVING, reason == null, reason, exit.getRelievingLetterIssuedOn());
    }

    /** What the letter needs that is not on the exit. Any of the strings may be null. */
    record Facts(
            String firstName,
            String fullName,
            String employeeNumber,
            LocalDate dateOfJoining,
            String designation,
            String department,
            String companyName,
            List<String> companyAddress,
            String signatoryName,
            String signatoryTitle,
            boolean payroll) {}

    static ExitLetterResponse build(ExitLetterKind kind, EmployeeExit exit, Facts facts, LocalDate issuedOn) {
        return kind == ExitLetterKind.EXPERIENCE
                ? experienceLetter(exit, facts, issuedOn)
                : relievingLetter(exit, facts, issuedOn);
    }

    private static ExitLetterResponse experienceLetter(EmployeeExit exit, Facts f, LocalDate issuedOn) {
        String company = company(f);
        String first = first(f);
        List<String> paragraphs = new ArrayList<>();
        paragraphs.add("This is to certify that " + f.fullName()
                + (blank(f.employeeNumber()) ? "" : " (Employee No. " + f.employeeNumber() + ")")
                + " was employed with " + company
                + (f.dateOfJoining() == null ? "" : " from " + DATE.format(f.dateOfJoining()))
                + " to " + DATE.format(exit.getLastWorkingDay()) + ".");
        boolean hasDesignation = !blank(f.designation());
        boolean hasDepartment = !blank(f.department());
        if (hasDesignation && hasDepartment) {
            paragraphs.add("At the time of leaving, " + first + " held the position of "
                    + f.designation().strip() + " in the " + f.department().strip() + " department.");
        } else if (hasDesignation) {
            paragraphs.add("At the time of leaving, " + first + " held the position of "
                    + f.designation().strip() + ".");
        } else if (hasDepartment) {
            paragraphs.add("At the time of leaving, " + first + " worked in the "
                    + f.department().strip() + " department.");
        }
        String wish = "We wish " + first + " every success in the future.";
        if (exit.getReason() == ExitReason.TERMINATION) {
            paragraphs.add(wish);
        } else if (exit.getReason() != ExitReason.DEATH) {
            paragraphs.add("During this period we found " + first + " sincere and hard-working. " + wish);
        }
        return new ExitLetterResponse(
                ExitLetterKind.EXPERIENCE,
                f.fullName(),
                issuedOn,
                blank(f.companyName()) ? null : f.companyName().strip(),
                f.companyAddress() == null ? List.of() : f.companyAddress(),
                "EXPERIENCE CERTIFICATE",
                "TO WHOM IT MAY CONCERN",
                List.of(),
                null,
                null,
                List.copyOf(paragraphs),
                "For " + company,
                blank(f.signatoryName()) ? null : f.signatoryName().strip(),
                blank(f.signatoryTitle())
                        ? ExitSetting.DEFAULT_TITLE
                        : f.signatoryTitle().strip());
    }

    private static ExitLetterResponse relievingLetter(EmployeeExit exit, Facts f, LocalDate issuedOn) {
        String company = company(f);
        String duties = "relieved of your duties"
                + (blank(f.designation()) ? "" : " as " + f.designation().strip())
                + " with " + company + " at the close of working hours on "
                + DATE.format(exit.getLastWorkingDay()) + ".";
        String noticeDated = exit.getNoticeDate() == null ? "" : " dated " + DATE.format(exit.getNoticeDate());
        String opening =
                switch (exit.getReason()) {
                    case RESIGNATION ->
                        "This is with reference to your resignation" + noticeDated
                                + ". Your resignation has been accepted, and you are " + duties;
                    case RETIREMENT -> "On your retirement, you are " + duties;
                    case TERMINATION ->
                        "Further to the notice" + noticeDated + " ending your employment, you are " + duties;
                    case DISABLEMENT -> "You are " + duties;
                    case DEATH -> throw new IllegalStateException("No relieving letter is issued for a death");
                };
        List<String> paragraphs = new ArrayList<>();
        paragraphs.add(opening);
        if (f.payroll()) {
            paragraphs.add("Your full and final settlement has been completed.");
        }
        paragraphs.add(
                exit.getReason() == ExitReason.TERMINATION
                        ? "We wish you every success in the future."
                        : "We thank you for your contribution to " + company
                                + " and wish you every success in the future.");
        List<String> recipient = new ArrayList<>();
        recipient.add(f.fullName());
        if (!blank(f.employeeNumber())) {
            recipient.add("Employee No. " + f.employeeNumber());
        }
        return new ExitLetterResponse(
                ExitLetterKind.RELIEVING,
                f.fullName(),
                issuedOn,
                blank(f.companyName()) ? null : f.companyName().strip(),
                f.companyAddress() == null ? List.of() : f.companyAddress(),
                null,
                null,
                List.copyOf(recipient),
                "Relieving letter",
                "Dear " + first(f) + ",",
                List.copyOf(paragraphs),
                "For " + company,
                blank(f.signatoryName()) ? null : f.signatoryName().strip(),
                blank(f.signatoryTitle())
                        ? ExitSetting.DEFAULT_TITLE
                        : f.signatoryTitle().strip());
    }

    /** The address lines of the filing address: line 1, line 2, then "city, state zip". */
    static List<String> addressLines(String line1, String line2, String city, String state, String zip) {
        List<String> lines = new ArrayList<>();
        Stream.of(line1, line2).filter(v -> !blank(v)).map(String::strip).forEach(lines::add);
        String place =
                Stream.of(city, state).filter(v -> !blank(v)).map(String::strip).collect(Collectors.joining(", "));
        String last =
                Stream.of(place, zip).filter(v -> !blank(v)).map(String::strip).collect(Collectors.joining(" "));
        if (!last.isEmpty()) {
            lines.add(last);
        }
        return List.copyOf(lines);
    }

    private static String company(Facts f) {
        return blank(f.companyName()) ? "the company" : f.companyName().strip();
    }

    private static String first(Facts f) {
        return blank(f.firstName()) ? f.fullName() : f.firstName().strip();
    }

    private static boolean blank(String s) {
        return s == null || s.isBlank();
    }
}
