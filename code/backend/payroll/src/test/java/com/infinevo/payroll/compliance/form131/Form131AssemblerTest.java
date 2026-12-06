package com.infinevo.payroll.compliance.form131;

import static org.assertj.core.api.Assertions.assertThat;

import com.infinevo.payroll.challan.PayeeDeductionChallan;
import com.infinevo.payroll.challan.TdsForm;
import com.infinevo.payroll.challan.TdsQuarter;
import com.infinevo.payroll.challan.TdsReturnResponse;
import com.infinevo.payroll.form16.DeductorDetails;
import com.infinevo.payroll.payee.PanStatus;
import com.infinevo.payroll.payee.bill.PayeeBillSource;
import com.infinevo.payroll.payee.bill.PayeeTdsLedgerRow;
import com.infinevo.payroll.payee.bill.PayeeTdsLedgerSource;
import com.infinevo.payroll.payee.bill.PayeeTdsRateReason;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** W-125.11 §8: {@link Form131Assembler} - totals, split challans, final flag, draft reasons, reasons in words. */
class Form131AssemblerTest {

    private static final TdsQuarter Q3 = TdsQuarter.parse("2026-2027", "Q3");
    private static final UUID PAYEE = UUID.randomUUID();
    private static final DeductorDetails DEDUCTOR =
            new DeductorDetails("Acme", "BLRA12345B", "AAACA1234A", null, "Rajesh Kumar", "Suresh Kumar", "Director");
    private static final Form131Assembler.PayeeFacts FACTS = new Form131Assembler.PayeeFacts(
            PAYEE, "Asha Rao", "ABCPK1234L", PanStatus.VALID, "12 MG Road, Bengaluru", "Professional fees");
    private static final Optional<TdsReturnResponse> FILED = Optional.of(new TdsReturnResponse(
            "2026-2027", "Q3", "140140140140140", LocalDate.of(2027, 1, 20), Instant.now(), "officer", TdsForm.F140));

    static PayeeTdsLedgerRow row(
            UUID payee, LocalDate on, String amount, String rate, String tds, PayeeTdsRateReason reason) {
        return row(payee, on, amount, rate, tds, reason, null, PayeeTdsLedgerSource.BILL);
    }

    static PayeeTdsLedgerRow row(
            UUID payee,
            LocalDate on,
            String amount,
            String rate,
            String tds,
            PayeeTdsRateReason reason,
            UUID supersededBy,
            PayeeTdsLedgerSource source) {
        UUID bill = UUID.randomUUID();
        boolean noPan = reason == PayeeTdsRateReason.NO_PAN;
        return new PayeeTdsLedgerRow(
                UUID.randomUUID(),
                bill,
                bill,
                payee,
                "Asha Rao",
                "PROFESSIONAL_FEES",
                "Professional fees",
                "2026-2027",
                "Q3",
                on,
                PayeeTdsLedgerRow.depositDueDate(on),
                new BigDecimal(amount),
                new BigDecimal(rate),
                new BigDecimal(tds),
                reason,
                reason == PayeeTdsRateReason.CERTIFICATE ? UUID.randomUUID() : null,
                reason == PayeeTdsRateReason.CERTIFICATE ? "LDC0001234" : null,
                noPan ? null : "ABCPK1234L",
                noPan ? PanStatus.MISSING : PanStatus.VALID,
                false,
                supersededBy,
                source,
                PayeeBillSource.FIXED_FEE,
                "INV-" + on.getDayOfMonth());
    }

    static PayeeDeductionChallan challan(UUID deduction, String serial, LocalDate on, String covered) {
        return new PayeeDeductionChallan(
                deduction,
                UUID.randomUUID(),
                "2026-2027",
                "Q3",
                "0510304",
                on,
                serial,
                "200",
                new BigDecimal(covered),
                BigDecimal.ZERO,
                BigDecimal.ZERO,
                new BigDecimal(covered));
    }

    @Test
    @DisplayName("totals at scale 2; a deduction split across two challans shows both; final when filed and covered")
    void finalWithSplitChallan() {
        PayeeTdsLedgerRow a = row(PAYEE, LocalDate.of(2026, 10, 5), "60000", "10", "6000", PayeeTdsRateReason.COMPANY);
        PayeeTdsLedgerRow b = row(PAYEE, LocalDate.of(2026, 11, 3), "40000", "10", "4000", PayeeTdsRateReason.COMPANY);
        Map<UUID, List<PayeeDeductionChallan>> challans = Map.of(
                a.id(),
                        List.of(
                                challan(a.id(), "11", LocalDate.of(2026, 11, 7), "4000"),
                                challan(a.id(), "12", LocalDate.of(2026, 12, 7), "2000")),
                b.id(), List.of(challan(b.id(), "12", LocalDate.of(2026, 12, 7), "4000")));

        Form131Statement s = Form131Assembler.statement(
                Q3, DEDUCTOR, FACTS, List.of(a, b), challans, FILED, Instant.parse("2027-01-21T10:00:00Z"));

        assertThat(s.form()).isEqualTo("131");
        assertThat(s.titleNote())
                .isEqualTo("Statement by the deductor in the Form 131 layout. The certificate issued from TRACES is"
                        + " the one to file with");
        assertThat(s.isFinal()).isTrue();
        assertThat(s.draftReasons()).isEmpty();
        assertThat(s.dueDate()).isEqualTo(LocalDate.of(2027, 2, 15));
        assertThat(s.periodFrom()).isEqualTo(LocalDate.of(2026, 10, 1));
        assertThat(s.periodTo()).isEqualTo(LocalDate.of(2026, 12, 31));
        assertThat(s.summary().tokenNumber()).isEqualTo("140140140140140");
        assertThat(s.summary().amountPaid()).isEqualTo(new BigDecimal("100000.00"));
        assertThat(s.summary().tdsDeducted()).isEqualTo(new BigDecimal("10000.00"));
        assertThat(s.summary().tdsDeposited()).isEqualTo(new BigDecimal("10000.00"));
        assertThat(s.summary().notCovered()).isEqualTo(new BigDecimal("0.00"));
        assertThat(s.rows()).hasSize(2);
        assertThat(s.rows().get(0).challans())
                .extracting(Form131Statement.Challan::challanSerialNo, Form131Statement.Challan::amountCovered)
                .containsExactly(
                        org.assertj.core.groups.Tuple.tuple("11", new BigDecimal("4000.00")),
                        org.assertj.core.groups.Tuple.tuple("12", new BigDecimal("2000.00")));
        assertThat(s.rows().get(0).reason()).isEqualTo("Company rate 10%");
        assertThat(s.deductor().tan()).isEqualTo("BLRA12345B");
        assertThat(s.deductee().pan()).isEqualTo("ABCPK1234L");
        assertThat(s.deductee().address()).isEqualTo("12 MG Road, Bengaluru");
        assertThat(s.deductee().paymentKinds()).containsExactly("Professional fees");
    }

    @Test
    @DisplayName("draft: not filed and part not covered, each named; the uncovered part on its row")
    void draftReasons() {
        PayeeTdsLedgerRow a = row(PAYEE, LocalDate.of(2026, 10, 5), "60000", "10", "6000", PayeeTdsRateReason.COMPANY);
        Map<UUID, List<PayeeDeductionChallan>> challans =
                Map.of(a.id(), List.of(challan(a.id(), "11", LocalDate.of(2026, 11, 7), "4000")));

        Form131Statement s =
                Form131Assembler.statement(Q3, DEDUCTOR, FACTS, List.of(a), challans, Optional.empty(), null);

        assertThat(s.isFinal()).isFalse();
        assertThat(s.summary().tokenNumber()).isNull();
        assertThat(s.summary().notCovered()).isEqualTo(new BigDecimal("2000.00"));
        assertThat(s.rows().get(0).notCovered()).isEqualTo(new BigDecimal("2000.00"));
        assertThat(s.draftReasons())
                .hasSize(2)
                .anySatisfy(r -> assertThat(r).contains("Form 140 for Q3 2026-2027 is not marked filed"))
                .anySatisfy(r -> assertThat(r).startsWith("2000.00 of the TDS is not yet covered"));

        // Filed but not covered: still a draft, one reason.
        Form131Statement filedOnly = Form131Assembler.statement(Q3, DEDUCTOR, FACTS, List.of(a), Map.of(), FILED, null);
        assertThat(filedOnly.isFinal()).isFalse();
        assertThat(filedOnly.draftReasons()).singleElement().asString().contains("6000.00 of the TDS");
    }

    @Test
    @DisplayName("no-PAN and lower-deduction rows say why in words; a row with no PAN prints 'PAN not available'")
    void reasonsInWords() {
        PayeeTdsLedgerRow noPan =
                row(PAYEE, LocalDate.of(2026, 10, 5), "50000", "20", "10000", PayeeTdsRateReason.NO_PAN);
        PayeeTdsLedgerRow ldc =
                row(PAYEE, LocalDate.of(2026, 10, 9), "50000", "2", "1000", PayeeTdsRateReason.CERTIFICATE);
        Form131Assembler.PayeeFacts withoutPan =
                new Form131Assembler.PayeeFacts(PAYEE, "Asha Rao", null, PanStatus.MISSING, " ", null);

        Form131Statement s = Form131Assembler.statement(
                Q3, DEDUCTOR, withoutPan, List.of(noPan, ldc), Map.of(), Optional.empty(), null);

        // The PAN as recorded: the no-PAN row says so; the later row recorded one, so the deductee block shows it.
        assertThat(s.rows().get(0).pan()).isEqualTo("PAN not available");
        assertThat(s.rows().get(0).panStatus()).isEqualTo(PanStatus.MISSING);
        assertThat(s.rows().get(1).pan()).isEqualTo("ABCPK1234L");
        assertThat(s.deductee().pan()).isEqualTo("ABCPK1234L");
        assertThat(s.deductee().panStatus()).isEqualTo(PanStatus.VALID);
        assertThat(Form131Assembler.statement(
                                Q3, DEDUCTOR, withoutPan, List.of(noPan), Map.of(), Optional.empty(), null)
                        .deductee()
                        .pan())
                .isEqualTo("PAN not available");
        assertThat(s.deductee().address()).isNull();
        assertThat(s.rows().get(0).reason()).isEqualTo("No valid PAN: higher rate 20%");
        assertThat(s.rows().get(0).rateReason()).isEqualTo(PayeeTdsRateReason.NO_PAN);
        assertThat(s.rows().get(1).reason()).isEqualTo("Lower-deduction certificate LDC0001234 at 2%");
        assertThat(s.rows().get(1).certificateNumber()).isEqualTo("LDC0001234");
    }

    @Test
    @DisplayName("GST is never in the amount: the ledger amount (taxable value) is what prints and sums")
    void gstNeverInAmount() {
        // A bill of 50,000 + 9,000 GST shown separately: the ledger row's amount is 50,000.
        PayeeTdsLedgerRow a = row(PAYEE, LocalDate.of(2026, 10, 5), "50000", "10", "5000", PayeeTdsRateReason.COMPANY);
        Form131Statement s = Form131Assembler.statement(Q3, DEDUCTOR, FACTS, List.of(a), Map.of(), FILED, null);
        assertThat(s.summary().amountPaid()).isEqualTo(new BigDecimal("50000.00"));
        assertThat(s.rows().get(0).amount()).isEqualTo(new BigDecimal("50000.00"));
    }

    @Test
    @DisplayName("only Form 140's rows: OPENING, superseded and other payees' rows are left out")
    void sameRowsAsForm140() {
        PayeeTdsLedgerRow kept =
                row(PAYEE, LocalDate.of(2026, 10, 5), "60000", "10", "6000", PayeeTdsRateReason.COMPANY);
        PayeeTdsLedgerRow opening = row(
                PAYEE,
                LocalDate.of(2026, 10, 1),
                "10000",
                "10",
                "1000",
                PayeeTdsRateReason.COMPANY,
                null,
                PayeeTdsLedgerSource.OPENING);
        PayeeTdsLedgerRow superseded = row(
                PAYEE,
                LocalDate.of(2026, 10, 2),
                "20000",
                "0",
                "0",
                PayeeTdsRateReason.BELOW_THRESHOLD,
                kept.id(),
                PayeeTdsLedgerSource.BILL);
        PayeeTdsLedgerRow other =
                row(UUID.randomUUID(), LocalDate.of(2026, 10, 3), "60000", "10", "6000", PayeeTdsRateReason.COMPANY);

        assertThat(Form131Assembler.payeeRows(List.of(other, superseded, opening, kept), PAYEE))
                .containsExactly(kept);
    }

    @Test
    @DisplayName("no deduction: an empty draft statement saying there is nothing to certify")
    void emptyStatement() {
        Form131Statement s = Form131Assembler.statement(Q3, DEDUCTOR, FACTS, List.of(), Map.of(), FILED, null);
        assertThat(s.rows()).isEmpty();
        assertThat(s.summary().tdsDeducted()).isEqualTo(new BigDecimal("0.00"));
        assertThat(s.isFinal()).isFalse();
        assertThat(s.draftReasons()).containsExactly(Form131Assembler.NO_TDS);
        assertThat(s.deductee().paymentKinds()).containsExactly("Professional fees");
    }

    @Test
    @DisplayName("due dates: 15 Aug, 15 Nov, 15 Feb, 15 Jun")
    void dueDates() {
        assertThat(Form131Assembler.dueDate(TdsQuarter.parse("2026-2027", "Q1")))
                .isEqualTo(LocalDate.of(2026, 8, 15));
        assertThat(Form131Assembler.dueDate(TdsQuarter.parse("2026-2027", "Q2")))
                .isEqualTo(LocalDate.of(2026, 11, 15));
        assertThat(Form131Assembler.dueDate(Q3)).isEqualTo(LocalDate.of(2027, 2, 15));
        assertThat(Form131Assembler.dueDate(TdsQuarter.parse("2026-2027", "Q4")))
                .isEqualTo(LocalDate.of(2027, 6, 15));
    }
}
