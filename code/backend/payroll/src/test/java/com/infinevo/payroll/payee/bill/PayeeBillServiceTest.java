package com.infinevo.payroll.payee.bill;

import static com.infinevo.payroll.payee.bill.PayeeBillFixtures.JUNE;
import static com.infinevo.payroll.payee.bill.PayeeBillFixtures.TENANT;
import static com.infinevo.payroll.payee.bill.PayeeBillFixtures.fixed;
import static com.infinevo.payroll.payee.bill.PayeeBillFixtures.timesheet;
import static com.infinevo.payroll.payee.bill.PayeeBillFixtures.withLines;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.infinevo.payroll.payee.PanStatus;
import com.infinevo.payroll.payee.PayeeCertificateResponse;
import com.infinevo.payroll.payee.PayeeConflictException;
import com.infinevo.payroll.payee.PayeeConstitution;
import com.infinevo.payroll.payee.PayeeNotFoundException;
import com.infinevo.payroll.payee.PayeeValidationException;
import com.infinevo.shared.tenant.TenantContext;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** W-125.7 §7 — {@link PayeeBillServiceImpl} over in-memory repositories ({@link PayeeBillFixtures}). */
class PayeeBillServiceTest {

    private PayeeBillFixtures f;
    private PayeeBillServiceImpl service;

    @BeforeEach
    void setUp() {
        TenantContext.set(TENANT);
        f = new PayeeBillFixtures();
        service = f.service;
    }

    @AfterEach
    void tearDown() {
        TenantContext.clear();
    }

    private static PayeeValidationException refused(Runnable call) {
        try {
            call.run();
        } catch (PayeeValidationException e) {
            return e;
        }
        throw new AssertionError("expected a PayeeValidationException");
    }

    private static PayeeBillLineRequest line(String desc, String qty, String unit, String rate, String amount) {
        return new PayeeBillLineRequest(
                desc, new BigDecimal(qty), unit, new BigDecimal(rate), amount == null ? null : new BigDecimal(amount));
    }

    // ── create

    @Test
    @DisplayName("a fixed fee becomes one LUMP_SUM line; lines sum to the taxable amount, and a mismatch is refused")
    void linesSumToTaxable() {
        UUID payee = f.professional();
        PayeeBillResponse fixedFee = service.create(fixed(payee, "40000", JUNE));
        assertThat(fixedFee.status()).isEqualTo(PayeeBillStatus.DRAFT);
        assertThat(fixedFee.source()).isEqualTo(PayeeBillSource.FIXED_FEE);
        assertThat(fixedFee.kindCode()).isEqualTo("PROFESSIONAL_FEES");
        assertThat(fixedFee.lines()).singleElement().satisfies(l -> {
            assertThat(l.unit()).isEqualTo(PayeeBillUnit.LUMP_SUM);
            assertThat(l.quantity()).isEqualByComparingTo("1");
            assertThat(l.amount()).isEqualByComparingTo("40000");
        });

        PayeeBillResponse two = service.create(withLines(
                payee,
                JUNE,
                null,
                List.of(line("Design", "10", "HOUR", "1500", null), line("Review", "2", "DAY", "2500.50", null))));
        assertThat(two.taxableAmount()).isEqualByComparingTo("20001.00");
        assertThat(two.lines()).extracting(PayeeBillLineResponse::lineNo).containsExactly(1, 2);

        PayeeValidationException e = refused(() ->
                service.create(withLines(payee, JUNE, "14000", List.of(line("Design", "10", "HOUR", "1500", null)))));
        assertThat(e.getFieldErrors()).containsKey("taxable_amount");
        assertThat(refused(() -> service.create(withLines(payee, JUNE, null, null)))
                        .getFieldErrors())
                .containsKey("taxable_amount");
        assertThat(f.locked).contains(payee);
    }

    @Test
    @DisplayName("a TIMESHEET bill without period, quantity, unit or rate is refused; with them it is saved")
    void timesheetShape() {
        UUID payee = f.professional();
        PayeeValidationException e = refused(() -> service.create(timesheet(payee, null, JUNE, null, null, null)));
        assertThat(e.getFieldErrors()).containsKeys("period_from", "quantity", "unit", "rate");

        PayeeBillResponse ok = service.create(
                timesheet(payee, LocalDate.of(2026, 5, 1), LocalDate.of(2026, 5, 31), "10", "HOUR", "2000"));
        assertThat(ok.source()).isEqualTo(PayeeBillSource.TIMESHEET);
        assertThat(ok.periodFrom()).isEqualTo(LocalDate.of(2026, 5, 1));
        assertThat(ok.quantity()).isEqualByComparingTo("10");
        assertThat(ok.unit()).isEqualTo(PayeeBillUnit.HOUR);
        assertThat(ok.taxableAmount()).isEqualByComparingTo("20000");

        // W-125.9's overlap query: partial and exact overlaps found; a later period is not.
        assertThat(service.overlappingTimesheetBills(payee, LocalDate.of(2026, 5, 20), LocalDate.of(2026, 6, 10)))
                .extracting(PayeeBillResponse::id)
                .containsExactly(ok.id());
        assertThat(service.overlappingTimesheetBills(payee, LocalDate.of(2026, 6, 1), LocalDate.of(2026, 6, 30)))
                .isEmpty();
    }

    @Test
    @DisplayName(
            "credit date before 2026-04-01 refused (1961 Act); a closed payee refuses a bill dated after closed_on")
    void dates() {
        UUID payee = f.professional();
        assertThat(refused(() -> service.create(fixed(payee, "1000", LocalDate.of(2026, 3, 31))))
                        .getFieldErrors()
                        .get("credit_date"))
                .contains("1961");
        f.close(payee, LocalDate.of(2026, 6, 30));
        assertThat(service.create(fixed(payee, "1000", LocalDate.of(2026, 6, 30)))
                        .status())
                .isEqualTo(PayeeBillStatus.DRAFT);
        assertThat(refused(() -> service.create(fixed(payee, "1000", LocalDate.of(2026, 7, 1))))
                        .getFieldErrors()
                        .get("credit_date"))
                .contains("closed");
    }

    @Test
    @DisplayName("an unknown payee is 404, an opening source is refused, a contractor kind must fit the constitution")
    void otherChecks() {
        assertThatThrownBy(() -> service.create(fixed(UUID.randomUUID(), "1000", JUNE)))
                .isInstanceOf(PayeeNotFoundException.class);
        UUID firm = f.payee(PayeeConstitution.FIRM, "CONTRACTOR_OTHER", PanStatus.VALID, null);
        PayeeBillRequest opening = new PayeeBillRequest(
                firm,
                null,
                "OPENING",
                null,
                JUNE,
                null,
                new BigDecimal("1"),
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null);
        assertThat(refused(() -> service.create(opening)).getFieldErrors()).containsKey("source");
        PayeeBillRequest wrongKind = PayeeBillRequest.fixedFee(
                firm, "CONTRACTOR_INDIVIDUAL", null, JUNE, null, new BigDecimal("1000"), null, null);
        assertThat(refused(() -> service.create(wrongKind)).getFieldErrors()).containsKey("kind_code");
    }

    @Test
    @DisplayName("an invoice number another live bill of the payee holds is refused; a cancelled one frees it")
    void invoiceUnique() {
        UUID payee = f.professional();
        PayeeBillRequest r =
                PayeeBillRequest.fixedFee(payee, null, "INV-1", JUNE, null, new BigDecimal("1000"), null, null);
        PayeeBillResponse first = service.create(r);
        assertThat(refused(() -> service.create(r)).getFieldErrors()).containsKey("invoice_number");
        service.cancel(first.id(), "typo");
        assertThat(service.create(r).invoiceNumber()).isEqualTo("INV-1");
    }

    // ── approve and the ledger

    @Test
    @DisplayName("a below-threshold bill writes a BELOW_THRESHOLD row that a later catch-up supersedes")
    void belowThresholdSuperseded() {
        UUID payee = f.professional();
        PayeeBillResponse first = f.approved(payee, "40000", JUNE.minusDays(20));
        assertThat(first.status()).isEqualTo(PayeeBillStatus.APPROVED);
        assertThat(first.tdsApplied()).isFalse();
        assertThat(first.deductions()).singleElement().satisfies(d -> {
            assertThat(d.rateReason()).isEqualTo(PayeeTdsRateReason.BELOW_THRESHOLD);
            assertThat(d.tdsAmount()).isEqualByComparingTo("0");
        });
        UUID belowRow = first.deductions().get(0).id();

        PayeeBillResponse second = f.approved(payee, "15000", JUNE);
        assertThat(second.tdsAmount()).isEqualByComparingTo("5500");
        assertThat(second.tdsApplied()).isTrue();
        assertThat(second.netPayable()).isEqualByComparingTo("9500");
        assertThat(second.deductions()).hasSize(2);
        PayeeTdsLedgerRow catchUp = second.deductions().stream()
                .filter(PayeeTdsLedgerRow::catchUp)
                .findFirst()
                .orElseThrow();
        assertThat(catchUp.taxedBillId()).isEqualTo(first.id());
        assertThat(catchUp.deductionDate()).isEqualTo(JUNE);
        assertThat(catchUp.tdsAmount()).isEqualByComparingTo("4000");
        assertThat(f.ledgerRows.get(belowRow).getSupersededBy()).isEqualTo(catchUp.id());
        assertThat(service.get(first.id()).caughtUpByBillId()).isEqualTo(second.id());

        // A third bill finds nothing left to catch up.
        PayeeBillResponse third = f.approved(payee, "1000", JUNE.plusDays(1));
        assertThat(third.tdsAmount()).isEqualByComparingTo("100");
        assertThat(third.deductions()).noneMatch(PayeeTdsLedgerRow::catchUp);
    }

    @Test
    @DisplayName("status moves DRAFT → APPROVED → PAID; approve twice, pay a draft, edit an approved bill all refused")
    void statusMoves() {
        UUID payee = f.professional();
        PayeeBillResponse draft = service.create(fixed(payee, "60000", JUNE));
        assertThatThrownBy(() -> service.markPaid(
                        draft.id(), new PayeeBillPaidRequest(LocalDate.of(2026, 6, 15), "UPI", "UTR1")))
                .isInstanceOf(PayeeConflictException.class);
        PayeeBillResponse approved = service.approve(draft.id());
        assertThat(approved.approvedAt()).isNotNull();
        assertThatThrownBy(() -> service.approve(draft.id())).isInstanceOf(PayeeConflictException.class);
        assertThatThrownBy(() -> service.update(draft.id(), fixed(payee, "1", JUNE)))
                .isInstanceOf(PayeeConflictException.class);
        assertThatThrownBy(() -> service.preview(draft.id())).isInstanceOf(PayeeConflictException.class);

        assertThat(refused(() -> service.markPaid(
                                draft.id(), new PayeeBillPaidRequest(LocalDate.of(2026, 6, 15), "CHEQUE", null)))
                        .getFieldErrors())
                .containsKey("payment_reference");
        assertThat(refused(() -> service.markPaid(
                                draft.id(), new PayeeBillPaidRequest(LocalDate.of(2026, 6, 1), "CASH", null)))
                        .getFieldErrors())
                .containsKey("paid_on");
        PayeeBillResponse paid =
                service.markPaid(draft.id(), new PayeeBillPaidRequest(LocalDate.of(2026, 6, 15), "cash", null));
        assertThat(paid.status()).isEqualTo(PayeeBillStatus.PAID);
        assertThat(paid.paymentMode()).isEqualTo(PayeeBillPaymentMode.CASH);
    }

    @Test
    @DisplayName("edit a draft: lines and amounts replaced, the preview figures follow")
    void editDraft() {
        UUID payee = f.professional();
        PayeeBillResponse draft = service.create(fixed(payee, "40000", JUNE));
        assertThat(draft.tdsAmount()).isEqualByComparingTo("0");
        PayeeBillResponse edited = service.update(draft.id(), fixed(payee, "60000", JUNE));
        assertThat(edited.taxableAmount()).isEqualByComparingTo("60000");
        assertThat(edited.tdsAmount()).isEqualByComparingTo("6000");
        assertThat(edited.lines()).hasSize(1);
        assertThat(service.preview(draft.id()).billTds()).isEqualByComparingTo("6000");
        assertThatThrownBy(() -> service.update(draft.id(), fixed(f.professional(), "1", JUNE)))
                .isInstanceOf(PayeeValidationException.class);
    }

    // ── cancel

    @Test
    @DisplayName("cancel refused when paid or when a later bill of the payee, kind and year is approved")
    void cancelRefused() {
        UUID payee = f.professional();
        PayeeBillResponse first = f.approved(payee, "40000", JUNE.minusDays(5));
        f.approved(payee, "15000", JUNE);
        assertThatThrownBy(() -> service.cancel(first.id(), null))
                .isInstanceOf(PayeeConflictException.class)
                .hasMessageContaining("later bill");

        UUID other = f.professional();
        PayeeBillResponse paid = f.approved(other, "60000", JUNE);
        service.markPaid(paid.id(), new PayeeBillPaidRequest(LocalDate.of(2026, 6, 15), "UPI", "UTR9"));
        assertThatThrownBy(() -> service.cancel(paid.id(), null))
                .isInstanceOf(PayeeConflictException.class)
                .hasMessageContaining("paid");
    }

    @Test
    @DisplayName("cancel refused when the bill's carried recovery was taken by a later bill of another kind")
    void cancelRefusedWhenRecoveryTaken() {
        UUID payee = f.professional();
        f.approved(payee, "49000", JUNE.minusDays(5));
        PayeeBillResponse a = f.approved(payee, "2000", JUNE);
        assertThat(a.recoveryCarried()).isEqualByComparingTo("3100");
        PayeeBillResponse b = service.approve(service.create(PayeeBillRequest.fixedFee(
                        payee,
                        "CONTRACTOR_INDIVIDUAL",
                        null,
                        JUNE.plusDays(1),
                        null,
                        new BigDecimal("50000"),
                        null,
                        null))
                .id());
        assertThat(b.recoveryApplied()).isEqualByComparingTo("3100");
        assertThatThrownBy(() -> service.cancel(a.id(), "Wrong amount"))
                .isInstanceOf(PayeeConflictException.class)
                .hasMessageContaining("recovery");
    }

    @Test
    @DisplayName("cancel un-marks the caught-up bills, voids the ledger rows and puts the superseded row back")
    void cancelUndoesCatchUp() {
        UUID payee = f.professional();
        PayeeBillResponse first = f.approved(payee, "40000", JUNE.minusDays(5));
        UUID belowRow = first.deductions().get(0).id();
        PayeeBillResponse second = f.approved(payee, "15000", JUNE);

        PayeeBillResponse cancelled = service.cancel(second.id(), "Wrong amount");
        assertThat(cancelled.status()).isEqualTo(PayeeBillStatus.CANCELLED);
        assertThat(cancelled.cancelledReason()).isEqualTo("Wrong amount");
        assertThat(cancelled.deductions()).isEmpty();
        assertThat(f.ledgerRows.values())
                .filteredOn(d -> d.getBillId().equals(second.id()))
                .hasSize(2)
                .allSatisfy(d -> assertThat(d.getCancelledAt()).isNotNull());
        assertThat(f.ledgerRows.get(belowRow).getSupersededBy()).isNull();
        assertThat(service.get(first.id()).caughtUpByBillId()).isNull();

        // The next bill catches the first one up again.
        PayeeBillResponse again = f.approved(payee, "15000", JUNE.plusDays(1));
        assertThat(again.tdsAmount()).isEqualByComparingTo("5500");
    }

    @Test
    @DisplayName("a draft cancels with nothing to undo; a cancelled bill cannot be cancelled again")
    void cancelDraft() {
        UUID payee = f.professional();
        PayeeBillResponse draft = service.create(fixed(payee, "1000", JUNE));
        assertThat(service.cancel(draft.id(), null).status()).isEqualTo(PayeeBillStatus.CANCELLED);
        assertThatThrownBy(() -> service.cancel(draft.id(), null)).isInstanceOf(PayeeConflictException.class);
    }

    // ── opening entry, certificate, recovery

    @Test
    @DisplayName("an opening entry counts toward the threshold and, untaxed, is caught up like a bill")
    void openingCountsTowardThreshold() {
        UUID payee = f.professional();
        PayeeBillResponse opening = service.opening(new PayeeBillOpeningRequest(
                payee, null, LocalDate.of(2026, 4, 30), new BigDecimal("45000"), BigDecimal.ZERO, null, null));
        assertThat(opening.source()).isEqualTo(PayeeBillSource.OPENING);
        assertThat(opening.status()).isEqualTo(PayeeBillStatus.APPROVED);
        assertThat(opening.deductions()).singleElement().satisfies(d -> {
            assertThat(d.source()).isEqualTo(PayeeTdsLedgerSource.OPENING);
            assertThat(d.rateReason()).isEqualTo(PayeeTdsRateReason.BELOW_THRESHOLD);
        });

        PayeeBillPreview preview = service.preview(fixed(payee, "10000", JUNE));
        assertThat(preview.yearToDate()).isEqualByComparingTo("45000");
        assertThat(preview.taxed()).isTrue();
        assertThat(preview.billTds()).isEqualByComparingTo("1000");
        assertThat(preview.catchUpTds()).isEqualByComparingTo("4500");

        assertThatThrownBy(() -> service.markPaid(
                        opening.id(), new PayeeBillPaidRequest(LocalDate.of(2026, 6, 15), "CASH", null)))
                .isInstanceOf(PayeeConflictException.class);
    }

    @Test
    @DisplayName("an opening entry with TDS deducted counts as taxed: no catch-up of it")
    void openingTaxed() {
        UUID payee = f.professional();
        service.opening(new PayeeBillOpeningRequest(
                payee,
                "PROFESSIONAL_FEES",
                LocalDate.of(2026, 4, 30),
                new BigDecimal("60000"),
                new BigDecimal("6000"),
                null,
                null));
        PayeeBillPreview preview = service.preview(fixed(payee, "10000", JUNE));
        assertThat(preview.catchUpTds()).isEqualByComparingTo("0");
        assertThat(preview.billTds()).isEqualByComparingTo("1000");
        assertThat(refused(() -> service.opening(new PayeeBillOpeningRequest(
                                payee, null, JUNE, new BigDecimal("100"), new BigDecimal("200"), null, null)))
                        .getFieldErrors())
                .containsKey("tds_amount");
    }

    @Test
    @DisplayName("a certificate's limit is used across bills; the ledger rows name it; the usage bean sees it")
    void certificateLimit() {
        UUID payee = f.professional();
        UUID certId = UUID.randomUUID();
        f.certs.put(
                payee,
                List.of(new PayeeCertificateResponse(
                        certId,
                        payee,
                        "LDC-9",
                        "PROFESSIONAL_FEES",
                        "Professional fees",
                        new BigDecimal("2.00"),
                        LocalDate.of(2026, 4, 1),
                        LocalDate.of(2027, 3, 31),
                        new BigDecimal("70000"),
                        null,
                        true,
                        true)));
        PayeeBillResponse first = f.approved(payee, "60000", JUNE);
        assertThat(first.tdsAmount()).isEqualByComparingTo("1200");
        PayeeBillPreview next = service.preview(fixed(payee, "20000", JUNE.plusDays(1)));
        assertThat(next.certificate().usedBefore()).isEqualByComparingTo("60000");
        // 10,000 left at 2% = 200; 10,000 at 10% = 1,000.
        assertThat(next.billTds()).isEqualByComparingTo("1200");
        assertThat(next.rows())
                .extracting(PayeeBillPreview.Row::rateReason)
                .containsExactly(PayeeTdsRateReason.CERTIFICATE, PayeeTdsRateReason.COMPANY);
        org.mockito.Mockito.when(f.ledger.existsByTenantIdAndCertificateIdAndCancelledAtIsNull(TENANT, certId))
                .thenReturn(true);
        PayeeTdsCertificateUsageImpl usage = new PayeeTdsCertificateUsageImpl(f.ledger);
        assertThat(usage.used(TENANT, certId)).isTrue();
        assertThat(usage.used(TENANT, UUID.randomUUID())).isFalse();
        assertThat(usage.used(null, certId)).isFalse();
    }

    @Test
    @DisplayName("TDS more than the bill: net 0, recovery carried, then taken from the payee's next bill")
    void recovery() {
        UUID payee = f.professional();
        f.approved(payee, "49000", JUNE.minusDays(5));
        PayeeBillResponse small = f.approved(payee, "2000", JUNE);
        assertThat(small.tdsAmount()).isEqualByComparingTo("5100");
        assertThat(small.netPayable()).isEqualByComparingTo("0");
        assertThat(small.recoveryCarried()).isEqualByComparingTo("3100");
        PayeeBillResponse next = f.approved(payee, "10000", JUNE.plusDays(1));
        assertThat(next.tdsAmount()).isEqualByComparingTo("1000");
        assertThat(next.recoveryApplied()).isEqualByComparingTo("3100");
        assertThat(next.netPayable()).isEqualByComparingTo("5900");
        assertThat(next.recoveryCarried()).isEqualByComparingTo("0");
    }

    @Test
    @DisplayName("no PAN: the preview warns and uses 20%")
    void noPanPreview() {
        UUID payee = f.payee(PayeeConstitution.INDIVIDUAL, "PROFESSIONAL_FEES", PanStatus.MISSING, null);
        PayeeBillPreview p = service.preview(fixed(payee, "60000", JUNE));
        assertThat(p.totalTds()).isEqualByComparingTo("12000");
        assertThat(p.rows().get(0).rateReason()).isEqualTo(PayeeTdsRateReason.NO_PAN);
        assertThat(p.warnings()).anyMatch(w -> w.contains("No valid PAN"));
    }

    // ── list and ledger

    @Test
    @DisplayName("list filters by payee, kind, status and quarter; the ledger query returns a quarter's rows")
    void listAndLedger() {
        UUID a = f.professional();
        UUID b = f.payee(PayeeConstitution.FIRM, "CONTRACTOR_OTHER", PanStatus.VALID, null);
        f.approved(a, "60000", JUNE);
        service.create(fixed(b, "35000", LocalDate.of(2026, 10, 5)));
        assertThat(service.list(new PayeeBillFilter(a, null, null, null, null))).hasSize(1);
        assertThat(service.list(new PayeeBillFilter(null, "contractor_other", null, null, null)))
                .hasSize(1);
        assertThat(service.list(new PayeeBillFilter(null, null, PayeeBillStatus.DRAFT, null, null)))
                .hasSize(1);
        assertThat(service.list(new PayeeBillFilter(null, null, null, "2026-2027", "Q3")))
                .hasSize(1);
        assertThat(service.list(PayeeBillFilter.all())).hasSize(2);

        List<PayeeTdsLedgerRow> q1 = f.ledgerQuery.rows("2026-2027", "Q1");
        assertThat(q1).singleElement().satisfies(r -> {
            assertThat(r.tdsAmount()).isEqualByComparingTo("6000");
            assertThat(r.depositDueDate()).isEqualTo(LocalDate.of(2026, 7, 7));
            assertThat(r.panStatus()).isEqualTo(PanStatus.VALID);
            assertThat(r.kindName()).isEqualTo("Professional fees");
            assertThat(r.billSource()).isEqualTo(PayeeBillSource.FIXED_FEE);
        });
        assertThat(f.ledgerQuery.rows("2026-2027", "Q3")).isEmpty();
        assertThatThrownBy(() -> f.ledgerQuery.rows("2026", "Q1")).isInstanceOf(IllegalArgumentException.class);
    }
}
