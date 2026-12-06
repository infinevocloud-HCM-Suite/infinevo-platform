package com.infinevo.payroll.payee.bill;

import static org.assertj.core.api.Assertions.assertThat;

import com.infinevo.payroll.payee.PanStatus;
import com.infinevo.payroll.payee.bill.PayeeTdsCalculator.Bill;
import com.infinevo.payroll.payee.bill.PayeeTdsCalculator.Certificate;
import com.infinevo.payroll.payee.bill.PayeeTdsCalculator.Input;
import com.infinevo.payroll.payee.bill.PayeeTdsCalculator.PriorBill;
import com.infinevo.payroll.payee.bill.PayeeTdsCalculator.Rates;
import com.infinevo.payroll.payee.bill.PayeeTdsCalculator.Result;
import com.infinevo.payroll.payee.bill.PayeeTdsCalculator.Row;
import com.infinevo.payroll.tdsrate.TdsThresholdRule;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** W-125.7 §3 and §7: every worked example of the spec, and every listed edge. */
class PayeeTdsCalculatorTest {

    private static final LocalDate JUNE = LocalDate.of(2026, 6, 10);
    private static final String PAN = "ABCPK1234L";

    /** Professional fees: 10%, ₹50,000 a year, no PAN 20%. */
    static Rates professional() {
        return new Rates(TdsThresholdRule.ANNUAL, bd("10"), null, bd("50000"), bd("20"), null);
    }

    /** Contractor, individual or HUF: 1%, ₹30,000 a bill or ₹1,00,000 a year. */
    static Rates contractorIndividual() {
        return new Rates(TdsThresholdRule.SINGLE_OR_ANNUAL, bd("1"), bd("30000"), bd("100000"), bd("20"), null);
    }

    /** Contractor, others: 2%, ₹30,000 a bill or ₹1,00,000 a year. */
    static Rates contractorOther() {
        return new Rates(TdsThresholdRule.SINGLE_OR_ANNUAL, bd("2"), bd("30000"), bd("100000"), bd("20"), null);
    }

    static Rates director() {
        return new Rates(TdsThresholdRule.NONE, bd("10"), null, null, bd("20"), null);
    }

    static Rates withOwn(Rates r, String own) {
        return new Rates(
                r.thresholdRule(),
                r.companyRatePercent(),
                r.singleBillThreshold(),
                r.annualThreshold(),
                r.noPanRatePercent(),
                bd(own));
    }

    private static BigDecimal bd(String v) {
        return new BigDecimal(v);
    }

    private static Bill bill(String taxable) {
        return new Bill(UUID.randomUUID(), JUNE, bd(taxable), BigDecimal.ZERO, true);
    }

    private static Result calc(Bill bill, List<PriorBill> priors, Rates rates) {
        return PayeeTdsCalculator.calculate(new Input(bill, priors, rates, null, PanStatus.VALID, PAN, null));
    }

    private static PriorBill untaxed(String base, LocalDate on) {
        return new PriorBill(UUID.randomUUID(), on, null, bd(base), false, UUID.randomUUID());
    }

    private static void money(BigDecimal actual, String expected) {
        assertThat(actual).isEqualByComparingTo(expected);
    }

    // ── worked examples

    @Test
    @DisplayName("Professional ₹40,000 then ₹15,000: first no TDS; second ₹1,500 + catch-up ₹4,000 = ₹5,500")
    void professionalCatchUp() {
        Result first = calc(bill("40000"), List.of(), professional());
        assertThat(first.taxed()).isFalse();
        money(first.totalTds().raw(), "0");
        assertThat(first.rows()).singleElement().satisfies(r -> {
            assertThat(r.reason()).isEqualTo(PayeeTdsRateReason.BELOW_THRESHOLD);
            money(r.amount(), "40000");
            money(r.tdsAmount(), "0");
        });

        PriorBill earlier = untaxed("40000", LocalDate.of(2026, 5, 2));
        Result second = calc(bill("15000"), List.of(earlier), professional());
        assertThat(second.taxed()).isTrue();
        assertThat(second.annualCrossed()).isTrue();
        money(second.yearToDate().raw(), "40000");
        money(second.billTds().raw(), "1500");
        money(second.catchUpTds().raw(), "4000");
        money(second.totalTds().raw(), "5500");
        Row catchUp = second.catchUpRows().get(0);
        assertThat(catchUp.taxedBillId()).isEqualTo(earlier.billId());
        assertThat(catchUp.supersedes()).isEqualTo(earlier.belowThresholdRowId());
        assertThat(catchUp.reason()).isEqualTo(PayeeTdsRateReason.COMPANY);
        money(catchUp.amount(), "40000");
        assertThat(second.quarter()).isEqualTo("Q1");
        assertThat(second.financialYear()).isEqualTo("2026-2027");
    }

    @Test
    @DisplayName("Contractor individual, one bill ₹35,000: more than ₹30,000 → 1% = ₹350")
    void contractorSingleBill() {
        Result r = calc(bill("35000"), List.of(), contractorIndividual());
        assertThat(r.singleCrossed()).isTrue();
        assertThat(r.annualCrossed()).isFalse();
        money(r.totalTds().raw(), "350");
    }

    @Test
    @DisplayName(
            "Contractor firm: four bills of ₹25,000 untaxed (₹1,00,000 does not exceed); fifth ₹10,000 → ₹200 + catch-up ₹2,000")
    void contractorFirmCatchUp() {
        List<PriorBill> priors = new ArrayList<>();
        for (int i = 0; i < 4; i++) {
            Result r = calc(bill("25000"), priors, contractorOther());
            assertThat(r.taxed()).as("bill %d", i + 1).isFalse();
            priors.add(untaxed("25000", JUNE.minusDays(10 - i)));
        }
        Result fifth = calc(bill("10000"), priors, contractorOther());
        money(fifth.billTds().raw(), "200");
        money(fifth.catchUpTds().raw(), "2000");
        assertThat(fifth.catchUpRows()).hasSize(4);
        assertThat(fifth.catchUpRows()).allSatisfy(r -> money(r.tdsAmount(), "500"));
    }

    @Test
    @DisplayName("Professional ₹60,000, no PAN: max(10, 20) = 20% → ₹12,000")
    void noPan() {
        Result r = PayeeTdsCalculator.calculate(
                new Input(bill("60000"), List.of(), professional(), null, PanStatus.MISSING, null, null));
        assertThat(r.rows()).singleElement().satisfies(row -> {
            assertThat(row.reason()).isEqualTo(PayeeTdsRateReason.NO_PAN);
            money(row.ratePercent(), "20");
            money(row.tdsAmount(), "12000");
        });
    }

    @Test
    @DisplayName("Professional ₹60,000, certificate 2% with ₹10,000 limit left: ₹200 + ₹5,000 = ₹5,200, two rows")
    void certificateWithinLimit() {
        Certificate cert = new Certificate(
                UUID.randomUUID(),
                "LDC-1",
                bd("2"),
                LocalDate.of(2026, 4, 1),
                LocalDate.of(2027, 3, 31),
                bd("50000"),
                bd("40000"));
        Result r = PayeeTdsCalculator.calculate(
                new Input(bill("60000"), List.of(), professional(), cert, PanStatus.VALID, PAN, null));
        assertThat(r.rows()).hasSize(2);
        assertThat(r.rows().get(0).reason()).isEqualTo(PayeeTdsRateReason.CERTIFICATE);
        assertThat(r.rows().get(0).certificateId()).isEqualTo(cert.id());
        money(r.rows().get(0).amount(), "10000");
        money(r.rows().get(0).tdsAmount(), "200");
        assertThat(r.rows().get(1).reason()).isEqualTo(PayeeTdsRateReason.COMPANY);
        money(r.rows().get(1).amount(), "50000");
        money(r.rows().get(1).tdsAmount(), "5000");
        money(r.totalTds().raw(), "5200");
        money(r.certificateUsed().raw(), "10000");
    }

    @Test
    @DisplayName("₹1,00,000 + GST ₹18,000 shown separately: base ₹1,00,000 → ₹10,000; net payable ₹1,08,000")
    void gstShownSeparately() {
        Bill b = new Bill(UUID.randomUUID(), JUNE, bd("100000"), bd("18000"), true);
        Result r = calc(b, List.of(), professional());
        money(r.base().raw(), "100000");
        money(r.totalTds().raw(), "10000");
        money(r.netPayable().raw(), "108000");
    }

    // ── edges

    @Test
    @DisplayName("GST not shown separately: base and threshold use taxable + GST")
    void gstNotShown() {
        Bill b = new Bill(UUID.randomUUID(), JUNE, bd("45000"), bd("8100"), false);
        Result r = calc(b, List.of(), professional());
        money(r.base().raw(), "53100");
        assertThat(r.taxed()).isTrue();
        money(r.totalTds().raw(), "5310");
        money(r.netPayable().raw(), "47790");
    }

    @Test
    @DisplayName("NONE (director fees): taxed from the first rupee")
    void noThreshold() {
        Result r = calc(bill("1000"), List.of(), director());
        assertThat(r.taxed()).isTrue();
        money(r.totalTds().raw(), "100");
    }

    @Test
    @DisplayName("exactly at the threshold (not exceeding) → no TDS, yearly and single")
    void exactlyAtThreshold() {
        assertThat(calc(bill("50000"), List.of(), professional()).taxed()).isFalse();
        assertThat(calc(bill("30000"), List.of(), contractorIndividual()).taxed())
                .isFalse();
        Result yearExact = calc(bill("10000"), List.of(untaxed("40000", JUNE.minusDays(5))), professional());
        assertThat(yearExact.taxed()).isFalse();
        assertThat(yearExact.catchUpRows()).isEmpty();
        assertThat(calc(bill("50000.01"), List.of(), professional()).taxed()).isTrue();
    }

    @Test
    @DisplayName("single-bill threshold crossed with the year below: this bill only, no catch-up")
    void singleWithoutCatchUp() {
        Result r = calc(bill("31000"), List.of(untaxed("20000", JUNE.minusDays(3))), contractorIndividual());
        assertThat(r.taxed()).isTrue();
        assertThat(r.catchUpRows()).isEmpty();
        money(r.totalTds().raw(), "310");
    }

    @Test
    @DisplayName("an earlier bill already taxed or caught up is never taxed again")
    void noDoubleCatchUp() {
        PriorBill caught = new PriorBill(UUID.randomUUID(), JUNE.minusDays(9), null, bd("40000"), true, null);
        Result r = calc(bill("15000"), List.of(caught), professional());
        assertThat(r.catchUpRows()).isEmpty();
        money(r.totalTds().raw(), "1500");
    }

    @Test
    @DisplayName("year to date counts opening entries and skips the bill itself")
    void yearToDate() {
        Bill b = bill("5000");
        PriorBill self = new PriorBill(b.billId(), JUNE, null, bd("5000"), false, null);
        PriorBill opening = new PriorBill(UUID.randomUUID(), LocalDate.of(2026, 4, 1), null, bd("48000"), true, null);
        Result r = calc(b, List.of(self, opening), professional());
        money(r.yearToDate().raw(), "48000");
        assertThat(r.taxed()).isTrue();
    }

    @Test
    @DisplayName("inoperative PAN: the no-PAN rate, and the certificate set aside")
    void inoperativePan() {
        Certificate cert = new Certificate(
                UUID.randomUUID(),
                "LDC-1",
                bd("2"),
                LocalDate.of(2026, 4, 1),
                LocalDate.of(2027, 3, 31),
                bd("500000"),
                BigDecimal.ZERO);
        Result r = PayeeTdsCalculator.calculate(
                new Input(bill("60000"), List.of(), professional(), cert, PanStatus.INOPERATIVE, PAN, null));
        assertThat(r.rows()).singleElement().satisfies(row -> {
            assertThat(row.reason()).isEqualTo(PayeeTdsRateReason.NO_PAN);
            money(row.tdsAmount(), "12000");
        });
    }

    @Test
    @DisplayName("no PAN below the threshold: nothing deducted")
    void noPanBelowThreshold() {
        Result r = PayeeTdsCalculator.calculate(
                new Input(bill("20000"), List.of(), professional(), null, PanStatus.MISSING, null, null));
        assertThat(r.taxed()).isFalse();
        money(r.totalTds().raw(), "0");
    }

    @Test
    @DisplayName("no PAN with an own rate above the no-PAN rate: the own rate, reason PAYEE")
    void noPanOwnRateHigher() {
        Result r = PayeeTdsCalculator.calculate(new Input(
                bill("60000"), List.of(), withOwn(professional(), "25"), null, PanStatus.MISSING, null, null));
        assertThat(r.rows().get(0).reason()).isEqualTo(PayeeTdsRateReason.PAYEE);
        money(r.totalTds().raw(), "15000");
    }

    @Test
    @DisplayName("certificate expired on the credit date: not applied")
    void certificateExpired() {
        Certificate cert = new Certificate(
                UUID.randomUUID(),
                "LDC-1",
                bd("2"),
                LocalDate.of(2026, 4, 1),
                LocalDate.of(2026, 5, 31),
                bd("500000"),
                BigDecimal.ZERO);
        Result r = PayeeTdsCalculator.calculate(
                new Input(bill("60000"), List.of(), professional(), cert, PanStatus.VALID, PAN, null));
        assertThat(r.rows()).singleElement().satisfies(row -> assertThat(row.reason())
                .isEqualTo(PayeeTdsRateReason.COMPANY));
        money(r.totalTds().raw(), "6000");
    }

    @Test
    @DisplayName("certificate limit used up: the whole amount at step 2")
    void certificateUsedUp() {
        Certificate cert = new Certificate(
                UUID.randomUUID(),
                "LDC-1",
                bd("2"),
                LocalDate.of(2026, 4, 1),
                LocalDate.of(2027, 3, 31),
                bd("50000"),
                bd("50000"));
        Result r = PayeeTdsCalculator.calculate(
                new Input(bill("60000"), List.of(), professional(), cert, PanStatus.VALID, PAN, null));
        assertThat(r.rows()).singleElement().satisfies(row -> assertThat(row.reason())
                .isEqualTo(PayeeTdsRateReason.COMPANY));
    }

    @Test
    @DisplayName("payee own rate beats the company rate")
    void ownRateBeatsCompany() {
        Result r = calc(bill("60000"), List.of(), withOwn(professional(), "5"));
        assertThat(r.rows()).singleElement().satisfies(row -> {
            assertThat(row.reason()).isEqualTo(PayeeTdsRateReason.PAYEE);
            money(row.tdsAmount(), "3000");
        });
    }

    @Test
    @DisplayName("certificate beats the own rate, within its limit")
    void certificateBeatsOwnRate() {
        Certificate cert = new Certificate(
                UUID.randomUUID(),
                "LDC-1",
                bd("1"),
                LocalDate.of(2026, 4, 1),
                LocalDate.of(2027, 3, 31),
                bd("500000"),
                BigDecimal.ZERO);
        Result r = PayeeTdsCalculator.calculate(
                new Input(bill("60000"), List.of(), withOwn(professional(), "5"), cert, PanStatus.VALID, PAN, null));
        assertThat(r.rows()).singleElement().satisfies(row -> {
            assertThat(row.reason()).isEqualTo(PayeeTdsRateReason.CERTIFICATE);
            money(row.tdsAmount(), "600");
        });
    }

    @Test
    @DisplayName("the certificate limit is used by the catch-up first, then by this bill")
    void certificateAcrossCatchUp() {
        Certificate cert = new Certificate(
                UUID.randomUUID(),
                "LDC-1",
                bd("2"),
                LocalDate.of(2026, 4, 1),
                LocalDate.of(2027, 3, 31),
                bd("45000"),
                BigDecimal.ZERO);
        Result r = PayeeTdsCalculator.calculate(new Input(
                bill("15000"),
                List.of(untaxed("40000", JUNE.minusDays(5))),
                professional(),
                cert,
                PanStatus.VALID,
                PAN,
                null));
        // Catch-up 40,000 at 2% = 800; this bill 5,000 at 2% = 100 and 10,000 at 10% = 1,000.
        money(r.catchUpTds().raw(), "800");
        money(r.billTds().raw(), "1100");
        assertThat(r.rows()).hasSize(3);
    }

    @Test
    @DisplayName("rounding to the rupee, half up: ₹123.45 → ₹123, ₹123.50 → ₹124")
    void rounding() {
        assertThat(PayeeTdsCalculator.tds(com.infinevo.shared.money.Money.of("1234.50"), bd("10")))
                .isEqualByComparingTo("123");
        assertThat(PayeeTdsCalculator.tds(com.infinevo.shared.money.Money.of("1235.00"), bd("10")))
                .isEqualByComparingTo("124");
        Result r = calc(bill("1234.50"), List.of(), director());
        money(r.totalTds().raw(), "123");
    }

    @Test
    @DisplayName("catch-up bigger than the bill: net payable 0, the rest carried as recovery")
    void recoveryCarried() {
        Result r = calc(bill("2000"), List.of(untaxed("49000", JUNE.minusDays(5))), professional());
        // 2,000 x 10% = 200, catch-up 49,000 x 10% = 4,900: 5,100 against a 2,000 bill.
        money(r.totalTds().raw(), "5100");
        money(r.netPayable().raw(), "0");
        money(r.recoveryCarried().raw(), "3100");
        money(r.recoveryApplied().raw(), "0");
    }

    @Test
    @DisplayName("recovery carried in is taken from the next bill, at most down to 0")
    void recoveryApplied() {
        Result r = PayeeTdsCalculator.calculate(
                new Input(bill("1000"), List.of(), director(), null, PanStatus.VALID, PAN, bd("300")));
        money(r.totalTds().raw(), "100");
        money(r.recoveryApplied().raw(), "300");
        money(r.netPayable().raw(), "600");
        money(r.recoveryCarried().raw(), "0");

        Result small = PayeeTdsCalculator.calculate(
                new Input(bill("1000"), List.of(), director(), null, PanStatus.VALID, PAN, bd("3000")));
        money(small.recoveryApplied().raw(), "900");
        money(small.netPayable().raw(), "0");
        money(small.recoveryCarried().raw(), "2100");
    }

    @Test
    @DisplayName("a March credit date is Q4 of the year that started the April before")
    void quarter() {
        Bill b = new Bill(null, LocalDate.of(2027, 3, 20), bd("100000"), BigDecimal.ZERO, true);
        Result r = calc(b, List.of(), professional());
        assertThat(r.financialYear()).isEqualTo("2026-2027");
        assertThat(r.quarter()).isEqualTo("Q4");
        assertThat(PayeeTdsLedgerRow.depositDueDate(LocalDate.of(2027, 3, 20))).isEqualTo(LocalDate.of(2027, 4, 30));
        assertThat(PayeeTdsLedgerRow.depositDueDate(LocalDate.of(2026, 6, 10))).isEqualTo(LocalDate.of(2026, 7, 7));
        assertThat(PayeeTdsLedgerRow.depositDueDate(LocalDate.of(2026, 12, 31))).isEqualTo(LocalDate.of(2027, 1, 7));
    }
}
