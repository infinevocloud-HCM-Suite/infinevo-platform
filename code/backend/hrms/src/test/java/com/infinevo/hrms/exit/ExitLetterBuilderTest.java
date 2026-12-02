package com.infinevo.hrms.exit;

import static org.assertj.core.api.Assertions.assertThat;

import com.infinevo.core.exit.ExitReason;
import com.infinevo.core.exit.FinalSettlementFacts;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/** W-103.5 §8: when each letter opens, for each reason with and without Payroll, and the standard words. */
class ExitLetterBuilderTest {

    private static final LocalDate NOTICE = LocalDate.of(2026, 11, 1);
    private static final LocalDate LAST_DAY = LocalDate.of(2026, 11, 30);
    private static final LocalDate ISSUED = LocalDate.of(2026, 12, 5);

    private static final FinalSettlementFacts.FinalSettlement PAID =
            new FinalSettlementFacts.FinalSettlement(FinalSettlementFacts.Status.PAID, LAST_DAY, ISSUED);
    private static final FinalSettlementFacts.FinalSettlement APPROVED =
            new FinalSettlementFacts.FinalSettlement(FinalSettlementFacts.Status.APPROVED, LAST_DAY, null);

    private static EmployeeExit exit(ExitReason reason, ExitStatus status) {
        EmployeeExit exit = new EmployeeExit(
                UUID.randomUUID(),
                UUID.randomUUID(),
                reason,
                ExitSource.HR,
                ExitStatus.WAITING_HR,
                NOTICE,
                LAST_DAY,
                30,
                null,
                "hr");
        if (status == ExitStatus.CONFIRMED || status == ExitStatus.LEFT) {
            exit.confirm(LAST_DAY, 30, null, "hr", Instant.now());
        }
        if (status == ExitStatus.LEFT) {
            exit.markLeft(Instant.now(), "hr");
        }
        return exit;
    }

    private static ExitLetterBuilder.Facts facts(String designation, String department, boolean payroll) {
        return new ExitLetterBuilder.Facts(
                "Asha",
                "Asha Rao",
                "E-001",
                LocalDate.of(2020, 4, 1),
                designation,
                department,
                "Acme Pvt Ltd",
                List.of("1 MG Road", "Pune, Maharashtra 411001"),
                "Neha Shah",
                "HR Manager",
                payroll);
    }

    @Test
    @DisplayName("Experience letter: only once confirmed, and from the last working day")
    void experienceAvailability() {
        assertThat(ExitLetterBuilder.experience(exit(ExitReason.RESIGNATION, ExitStatus.WAITING_HR), ISSUED)
                        .notReadyReason())
                .isEqualTo(ExitLetterBuilder.EXPERIENCE_NOT_CONFIRMED);
        ExitLetterState before =
                ExitLetterBuilder.experience(exit(ExitReason.RESIGNATION, ExitStatus.CONFIRMED), LAST_DAY.minusDays(1));
        assertThat(before.available()).isFalse();
        assertThat(before.notReadyReason()).isEqualTo(ExitLetterBuilder.EXPERIENCE_FROM + "30 November 2026.");
        assertThat(ExitLetterBuilder.experience(exit(ExitReason.RESIGNATION, ExitStatus.CONFIRMED), LAST_DAY)
                        .available())
                .isTrue();
        assertThat(ExitLetterBuilder.experience(exit(ExitReason.DEATH, ExitStatus.LEFT), ISSUED)
                        .available())
                .isTrue();
    }

    @ParameterizedTest
    @EnumSource(
            value = ExitReason.class,
            names = {"RESIGNATION", "RETIREMENT", "TERMINATION", "DISABLEMENT"})
    @DisplayName("Relieving letter with Payroll: left and the settlement PAID; without Payroll: left and cleared")
    void relievingAvailability(ExitReason reason) {
        assertThat(ExitLetterBuilder.relieving(exit(reason, ExitStatus.CONFIRMED), true, PAID)
                        .notReadyReason())
                .isEqualTo(ExitLetterBuilder.RELIEVING_NOT_LEFT);
        EmployeeExit left = exit(reason, ExitStatus.LEFT);
        assertThat(ExitLetterBuilder.relieving(left, true, null).notReadyReason())
                .isEqualTo(ExitLetterBuilder.RELIEVING_NOT_PAID);
        assertThat(ExitLetterBuilder.relieving(left, true, APPROVED).notReadyReason())
                .isEqualTo(ExitLetterBuilder.RELIEVING_NOT_PAID);
        assertThat(ExitLetterBuilder.relieving(left, true, PAID).available()).isTrue();

        assertThat(ExitLetterBuilder.relieving(left, false, null).notReadyReason())
                .isEqualTo(ExitLetterBuilder.RELIEVING_NOT_CLEARED);
        left.clearanceComplete(Instant.now());
        assertThat(ExitLetterBuilder.relieving(left, false, null).available()).isTrue();
    }

    @Test
    @DisplayName("P7: no relieving letter for a death, whatever else is true")
    void neverForDeath() {
        EmployeeExit left = exit(ExitReason.DEATH, ExitStatus.LEFT);
        left.clearanceComplete(Instant.now());
        assertThat(ExitLetterBuilder.relieving(left, true, PAID).notReadyReason())
                .isEqualTo(ExitLetterBuilder.RELIEVING_DEATH);
        assertThat(ExitLetterBuilder.relieving(left, false, null).available()).isFalse();
    }

    @Test
    @DisplayName("Experience letter text: certificate, position and department, the praise line, signatory")
    void experienceText() {
        ExitLetterResponse letter = ExitLetterBuilder.build(
                ExitLetterKind.EXPERIENCE,
                exit(ExitReason.RESIGNATION, ExitStatus.LEFT),
                facts("Engineer", "Platform", true),
                ISSUED);
        assertThat(letter.title()).isEqualTo("EXPERIENCE CERTIFICATE");
        assertThat(letter.addressee()).isEqualTo("TO WHOM IT MAY CONCERN");
        assertThat(letter.issuedOn()).isEqualTo(ISSUED);
        assertThat(letter.companyAddress()).containsExactly("1 MG Road", "Pune, Maharashtra 411001");
        assertThat(letter.paragraphs())
                .containsExactly(
                        "This is to certify that Asha Rao (Employee No. E-001) was employed with Acme Pvt Ltd from 1"
                                + " April 2020 to 30 November 2026.",
                        "At the time of leaving, Asha held the position of Engineer in the Platform department.",
                        "During this period we found Asha sincere and hard-working. We wish Asha every success in the"
                                + " future.");
        assertThat(letter.closing()).isEqualTo("For Acme Pvt Ltd");
        assertThat(letter.signatoryName()).isEqualTo("Neha Shah");
        assertThat(letter.signatoryTitle()).isEqualTo("HR Manager");
    }

    @Test
    @DisplayName("P7: the experience letter for DEATH has neither the praise nor the wish line; DISABLEMENT keeps both")
    void experienceForDeath() {
        ExitLetterResponse death = ExitLetterBuilder.build(
                ExitLetterKind.EXPERIENCE,
                exit(ExitReason.DEATH, ExitStatus.LEFT),
                facts("Engineer", "Platform", true),
                ISSUED);
        assertThat(death.paragraphs())
                .containsExactly(
                        "This is to certify that Asha Rao (Employee No. E-001) was employed with Acme Pvt Ltd from 1"
                                + " April 2020 to 30 November 2026.",
                        "At the time of leaving, Asha held the position of Engineer in the Platform department.");
        assertThat(String.join(" ", death.paragraphs()))
                .doesNotContain("sincere")
                .doesNotContain("wish");

        ExitLetterResponse disablement = ExitLetterBuilder.build(
                ExitLetterKind.EXPERIENCE,
                exit(ExitReason.DISABLEMENT, ExitStatus.LEFT),
                facts("Engineer", "Platform", true),
                ISSUED);
        assertThat(disablement.paragraphs().get(2))
                .isEqualTo("During this period we found Asha sincere and hard-working. We wish Asha every success in"
                        + " the future.");
    }

    @Test
    @DisplayName("P6: the experience letter for TERMINATION leaves out the praise; a missing designation or department"
            + " drops its half, both missing drop the sentence")
    void experienceVariants() {
        ExitLetterResponse terminated = ExitLetterBuilder.build(
                ExitLetterKind.EXPERIENCE,
                exit(ExitReason.TERMINATION, ExitStatus.LEFT),
                facts(null, null, true),
                ISSUED);
        assertThat(terminated.paragraphs()).hasSize(2);
        assertThat(terminated.paragraphs().get(1)).isEqualTo("We wish Asha every success in the future.");
        assertThat(String.join(" ", terminated.paragraphs())).doesNotContain("sincere");

        assertThat(ExitLetterBuilder.build(
                                ExitLetterKind.EXPERIENCE,
                                exit(ExitReason.RESIGNATION, ExitStatus.LEFT),
                                facts("Engineer", null, true),
                                ISSUED)
                        .paragraphs()
                        .get(1))
                .isEqualTo("At the time of leaving, Asha held the position of Engineer.");
        assertThat(ExitLetterBuilder.build(
                                ExitLetterKind.EXPERIENCE,
                                exit(ExitReason.RESIGNATION, ExitStatus.LEFT),
                                facts(null, "Platform", true),
                                ISSUED)
                        .paragraphs()
                        .get(1))
                .isEqualTo("At the time of leaving, Asha worked in the Platform department.");
    }

    @Test
    @DisplayName("Relieving letter text for each reason, the settlement line only with Payroll, no designation")
    void relievingText() {
        ExitLetterResponse resigned = ExitLetterBuilder.build(
                ExitLetterKind.RELIEVING,
                exit(ExitReason.RESIGNATION, ExitStatus.LEFT),
                facts("Engineer", "Platform", true),
                ISSUED);
        assertThat(resigned.recipient()).containsExactly("Asha Rao", "Employee No. E-001");
        assertThat(resigned.subject()).isEqualTo("Relieving letter");
        assertThat(resigned.salutation()).isEqualTo("Dear Asha,");
        assertThat(resigned.paragraphs())
                .containsExactly(
                        "This is with reference to your resignation dated 1 November 2026. Your resignation has been"
                                + " accepted, and you are relieved of your duties as Engineer with Acme Pvt Ltd at the"
                                + " close of working hours on 30 November 2026.",
                        "Your full and final settlement has been completed.",
                        "We thank you for your contribution to Acme Pvt Ltd and wish you every success in the"
                                + " future.");

        assertThat(ExitLetterBuilder.build(
                                ExitLetterKind.RELIEVING,
                                exit(ExitReason.RETIREMENT, ExitStatus.LEFT),
                                facts(null, null, false),
                                ISSUED)
                        .paragraphs())
                .containsExactly(
                        "On your retirement, you are relieved of your duties with Acme Pvt Ltd at the close of working"
                                + " hours on 30 November 2026.",
                        "We thank you for your contribution to Acme Pvt Ltd and wish you every success in the"
                                + " future.");

        assertThat(ExitLetterBuilder.build(
                                ExitLetterKind.RELIEVING,
                                exit(ExitReason.TERMINATION, ExitStatus.LEFT),
                                facts("Engineer", null, true),
                                ISSUED)
                        .paragraphs())
                .containsExactly(
                        "Further to the notice dated 1 November 2026 ending your employment, you are relieved of your"
                                + " duties as Engineer with Acme Pvt Ltd at the close of working hours on 30 November"
                                + " 2026.",
                        "Your full and final settlement has been completed.",
                        "We wish you every success in the future.");

        assertThat(ExitLetterBuilder.build(
                                ExitLetterKind.RELIEVING,
                                exit(ExitReason.DISABLEMENT, ExitStatus.LEFT),
                                facts("Engineer", null, false),
                                ISSUED)
                        .paragraphs()
                        .get(0))
                .isEqualTo("You are relieved of your duties as Engineer with Acme Pvt Ltd at the close of working hours"
                        + " on 30 November 2026.");
    }

    @Test
    @DisplayName("No signatory name prints no name line; no title prints HR; the filing address in lines")
    void signatoryAndAddress() {
        ExitLetterResponse letter = ExitLetterBuilder.build(
                ExitLetterKind.EXPERIENCE,
                exit(ExitReason.RESIGNATION, ExitStatus.LEFT),
                new ExitLetterBuilder.Facts(
                        "Asha", "Asha Rao", null, null, null, null, null, List.of(), " ", null, false),
                ISSUED);
        assertThat(letter.signatoryName()).isNull();
        assertThat(letter.signatoryTitle()).isEqualTo("HR");
        assertThat(letter.closing()).isEqualTo("For the company");
        assertThat(letter.paragraphs().get(0))
                .isEqualTo("This is to certify that Asha Rao was employed with the company to 30 November 2026.");
        assertThat(ExitLetterBuilder.addressLines("1 MG Road", null, "Pune", "Maharashtra", "411001"))
                .containsExactly("1 MG Road", "Pune, Maharashtra 411001");
        assertThat(ExitLetterBuilder.addressLines(null, null, null, null, null)).isEmpty();
    }
}
