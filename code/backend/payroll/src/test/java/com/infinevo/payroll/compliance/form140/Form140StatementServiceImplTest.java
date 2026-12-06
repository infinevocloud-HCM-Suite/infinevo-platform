package com.infinevo.payroll.compliance.form140;

import static com.infinevo.payroll.compliance.form140.Form140Fixtures.ledgerRow;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.infinevo.payroll.challan.TdsChallan;
import com.infinevo.payroll.challan.TdsChallanPayeeAllocation;
import com.infinevo.payroll.challan.TdsChallanPayeeAllocationRepository;
import com.infinevo.payroll.challan.TdsChallanRepository;
import com.infinevo.payroll.challan.TdsForm;
import com.infinevo.payroll.challan.TdsQuarter;
import com.infinevo.payroll.challan.TdsReturn;
import com.infinevo.payroll.challan.TdsReturnRepository;
import com.infinevo.payroll.compliance.form24q.Form138Deductor;
import com.infinevo.payroll.compliance.form24q.Form138DeductorResolver;
import com.infinevo.payroll.payee.bill.PayeeTdsLedgerQuery;
import com.infinevo.payroll.payee.bill.PayeeTdsLedgerRow;
import com.infinevo.payroll.payee.bill.PayeeTdsLedgerSource;
import com.infinevo.payroll.payee.bill.PayeeTdsRateReason;
import com.infinevo.shared.tenant.TenantContext;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** W-125.10 §8: the Form 140 statement over mocked challans, allocations and ledger. */
class Form140StatementServiceImplTest {

    private static final UUID TENANT = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final String FY = "2026-2027";
    private static final String PAN = "ABCPK1234L";

    private final List<TdsChallan> challans = new ArrayList<>();
    private final List<TdsChallanPayeeAllocation> allocations = new ArrayList<>();
    private final List<PayeeTdsLedgerRow> ledgerRows = new ArrayList<>();
    private final List<TdsReturn> filed = new ArrayList<>();

    private Form138DeductorResolver resolver;
    private PayeeTdsLedgerQuery ledger;
    private Form140StatementServiceImpl service;

    @BeforeEach
    void setUp() {
        resolver = mock(Form138DeductorResolver.class);
        TdsChallanRepository challanRepository = mock(TdsChallanRepository.class);
        TdsChallanPayeeAllocationRepository allocationRepository = mock(TdsChallanPayeeAllocationRepository.class);
        TdsReturnRepository returnRepository = mock(TdsReturnRepository.class);
        ledger = mock(PayeeTdsLedgerQuery.class);
        service = new Form140StatementServiceImpl(
                resolver, challanRepository, allocationRepository, returnRepository, ledger);

        when(resolver.resolve()).thenReturn(new Form138DeductorResolver.Resolution(deductor(), List.of()));
        when(challanRepository.findByTenantIdAndFormAndFinancialYearAndQuarterOrderByTenderDateAsc(
                        eq(TENANT), any(), anyString(), anyString()))
                .thenAnswer(inv -> challans.stream()
                        .filter(c -> c.getForm() == inv.getArgument(1))
                        .filter(c -> c.getFinancialYear().equals(inv.getArgument(2)))
                        .filter(c -> c.getQuarter().equals(inv.getArgument(3)))
                        .toList());
        when(allocationRepository.findByTenantIdAndChallanIdIn(eq(TENANT), anyCollection()))
                .thenAnswer(inv -> {
                    Collection<?> ids = inv.getArgument(1);
                    return allocations.stream()
                            .filter(a -> ids.contains(a.getChallanId()))
                            .toList();
                });
        when(ledger.rows(anyString(), anyString())).thenAnswer(inv -> ledgerRows.stream()
                .filter(r -> r.financialYear().equals(inv.getArgument(0)))
                .filter(r -> r.quarter().equals(inv.getArgument(1)))
                .toList());
        when(returnRepository.existsByTenantIdAndFormAndFinancialYearAndQuarter(eq(TENANT), any(), any(), any()))
                .thenAnswer(inv -> filed.stream()
                        .anyMatch(r -> r.getForm() == inv.getArgument(1)
                                && r.getFinancialYear().equals(inv.getArgument(2))
                                && r.getQuarter().equals(inv.getArgument(3))));
        when(returnRepository.findByTenantIdAndFormAndFinancialYearAndQuarter(eq(TENANT), any(), any(), any()))
                .thenAnswer(inv -> filed.stream()
                        .filter(r -> r.getForm() == inv.getArgument(1)
                                && r.getFinancialYear().equals(inv.getArgument(2))
                                && r.getQuarter().equals(inv.getArgument(3)))
                        .findFirst());
        TenantContext.set(TENANT);
        fileQuarter("Q2");
    }

    @AfterEach
    void tearDown() {
        TenantContext.clear();
    }

    private static Form138Deductor deductor() {
        return new Form138Deductor(
                "BLRA12345B",
                "AAACA1234A",
                "Acme Private Limited",
                List.of("12 MG Road"),
                15,
                "560001",
                "tax@acme.example",
                "9876543210",
                "K",
                null,
                "Asha Rao",
                "Director",
                "ABCPR1234K",
                "asha@acme.example",
                "9876500000");
    }

    private void fileQuarter(String quarter) {
        filed.add(new TdsReturn(
                TENANT,
                TdsForm.F140,
                TdsQuarter.parse(FY, quarter),
                "123456789012345",
                LocalDate.of(2026, 10, 20),
                "x"));
    }

    private TdsChallan challan(TdsForm form, String tax, LocalDate on) {
        TdsChallan c = new TdsChallan();
        c.setId(UUID.randomUUID());
        c.setTenantId(TENANT);
        c.setForm(form);
        c.setFinancialYear(FY);
        c.setQuarter("Q3");
        c.setBsrCode("0510304");
        c.setChallanSerialNo(String.valueOf(10 + challans.size()));
        c.setTenderDate(on);
        c.setTaxAmount(new BigDecimal(tax).setScale(2));
        c.setTotalAmount(c.allocatable());
        challans.add(c);
        return c;
    }

    private void allocate(TdsChallan c, PayeeTdsLedgerRow d, String tax) {
        TdsChallanPayeeAllocation a = new TdsChallanPayeeAllocation(TENANT, c.getId(), d.id(), "x");
        a.setAmounts(new BigDecimal(tax).setScale(2), BigDecimal.ZERO.setScale(2), BigDecimal.ZERO.setScale(2), "x");
        allocations.add(a);
    }

    @Test
    @DisplayName("rows come from the quarter of the deduction date; covered split by challan, the rest its own row")
    void quarterByDeductionDateAndCoverage() {
        PayeeTdsLedgerRow asha = ledgerRow(
                "Asha",
                "PROFESSIONAL_FEES",
                LocalDate.of(2026, 10, 5),
                "60000",
                "10",
                "6000",
                PayeeTdsRateReason.COMPANY,
                PAN);
        PayeeTdsLedgerRow ravi = ledgerRow(
                "Ravi",
                "CONTRACTOR_INDIVIDUAL",
                LocalDate.of(2026, 11, 2),
                "50000",
                "20",
                "10000",
                PayeeTdsRateReason.NO_PAN,
                null);
        ledgerRows.addAll(List.of(asha, ravi));
        TdsChallan c1 = challan(TdsForm.F140, "4000", LocalDate.of(2026, 11, 7));
        TdsChallan c2 = challan(TdsForm.F140, "8000", LocalDate.of(2026, 12, 7));
        challan(TdsForm.F138, "99000", LocalDate.of(2026, 11, 7));
        allocate(c1, asha, "4000");
        allocate(c2, asha, "2000");
        allocate(c2, ravi, "6000");

        Form140PreviewResponse p = service.preview(FY, "q3");

        verify(ledger).rows(FY, "Q3");
        assertThat(p.form()).isEqualTo("140");
        assertThat(p.challans())
                .extracting(Form140PreviewResponse.Challan::challanId)
                .containsExactly(c1.getId(), c2.getId());
        assertThat(p.rows()).hasSize(4);
        List<Form140PreviewResponse.Row> ashaRows =
                p.rows().stream().filter(r -> r.deductionId().equals(asha.id())).toList();
        assertThat(ashaRows)
                .extracting(Form140PreviewResponse.Row::challanSerial)
                .containsExactly(1, 2);
        assertThat(ashaRows.stream()
                        .map(Form140PreviewResponse.Row::amountPaid)
                        .reduce(BigDecimal.ZERO, BigDecimal::add))
                .isEqualByComparingTo("60000");
        assertThat(ashaRows.get(0).amountPaid()).isEqualByComparingTo("40000");
        assertThat(ashaRows).allSatisfy(r -> {
            assertThat(r.tdsDeducted()).isEqualByComparingTo(r.tdsDeposited());
            assertThat(r.oldSection()).isEqualTo("194J(b)");
            assertThat(r.paymentCode()).isEmpty();
            assertThat(r.pan()).isEqualTo(PAN);
        });
        Form140PreviewResponse.Row uncovered = p.rows().get(3);
        assertThat(uncovered.deductionId()).isEqualTo(ravi.id());
        assertThat(uncovered.challanId()).isNull();
        assertThat(uncovered.pan()).isEqualTo("PANNOTAVBL");
        assertThat(uncovered.tdsDeducted()).isEqualByComparingTo("4000");
        assertThat(uncovered.tdsDeposited()).isEqualByComparingTo("0");
        assertThat(uncovered.reason()).contains("No valid PAN").contains("20%");
        assertThat(p.totals().tdsDeducted()).isEqualByComparingTo("16000");
        assertThat(p.totals().covered()).isEqualByComparingTo("12000");
        assertThat(p.totals().notCovered()).isEqualByComparingTo("4000");
        assertThat(p.totals().amountPaid()).isEqualByComparingTo("110000");
        assertThat(p.totals().bills()).isEqualTo(2);
        assertThat(p.totals().payeesWithoutPan()).isEqualTo(1);
        assertThat(p.portalFileProblems()).anyMatch(s -> s.startsWith("Allocate the remaining 4000.00"));
    }

    @Test
    @DisplayName("opening entries and below-threshold rows replaced by a catch-up are not reported")
    void openingAndSupersededLeftOut() {
        UUID payee = UUID.randomUUID();
        PayeeTdsLedgerRow catchUp = ledgerRow(
                payee,
                "Asha",
                "PROFESSIONAL_FEES",
                LocalDate.of(2026, 10, 9),
                "40000",
                "10",
                "4000",
                PayeeTdsRateReason.COMPANY,
                PAN,
                null,
                PayeeTdsLedgerSource.BILL);
        PayeeTdsLedgerRow superseded = ledgerRow(
                payee,
                "Asha",
                "PROFESSIONAL_FEES",
                LocalDate.of(2026, 10, 1),
                "40000",
                "0",
                "0",
                PayeeTdsRateReason.BELOW_THRESHOLD,
                PAN,
                catchUp.id(),
                PayeeTdsLedgerSource.BILL);
        PayeeTdsLedgerRow opening = ledgerRow(
                payee,
                "Asha",
                "PROFESSIONAL_FEES",
                LocalDate.of(2026, 10, 2),
                "90000",
                "10",
                "9000",
                PayeeTdsRateReason.COMPANY,
                PAN,
                null,
                PayeeTdsLedgerSource.OPENING);
        PayeeTdsLedgerRow below = ledgerRow(
                "Ravi",
                "CONTRACTOR_INDIVIDUAL",
                LocalDate.of(2026, 10, 3),
                "20000",
                "0",
                "0",
                PayeeTdsRateReason.BELOW_THRESHOLD,
                PAN);
        ledgerRows.addAll(List.of(superseded, opening, catchUp, below));

        Form140PreviewResponse p = service.preview(FY, "Q3");

        assertThat(p.rows())
                .extracting(Form140PreviewResponse.Row::deductionId)
                .containsExactlyInAnyOrder(catchUp.id(), below.id());
        assertThat(p.rows())
                .filteredOn(r -> r.deductionId().equals(below.id()))
                .singleElement()
                .satisfies(r -> {
                    assertThat(r.reason()).isEqualTo("Below threshold: no TDS");
                    assertThat(r.tdsDeducted()).isEqualByComparingTo("0");
                });
        assertThat(p.totals().notCovered()).isEqualByComparingTo("4000");
    }

    @Test
    @DisplayName("the problems list always holds the layout line, even when everything else is in order")
    void layoutLineAlways() {
        PayeeTdsLedgerRow asha = ledgerRow(
                "Asha",
                "PROFESSIONAL_FEES",
                LocalDate.of(2026, 10, 5),
                "60000",
                "10",
                "6000",
                PayeeTdsRateReason.COMPANY,
                PAN);
        ledgerRows.add(asha);
        allocate(challan(TdsForm.F140, "6000", LocalDate.of(2026, 11, 7)), asha, "6000");

        Form140PreviewResponse p = service.preview(FY, "Q3");

        assertThat(p.portalFileProblems()).containsExactly(Form140StatementServiceImpl.LAYOUT_NOT_PUBLISHED);
        assertThat(p.portalFileProblems().get(0)).startsWith("Protean has not yet published the Form 140 file layout");
    }

    @Test
    @DisplayName("problems: no deductor, no challans, previous Form 140 quarter not filed, over-covered")
    void problems() {
        filed.clear();
        when(resolver.resolve())
                .thenReturn(new Form138DeductorResolver.Resolution(
                        null, List.of("Deductor details (Payroll › Settings › TDS deductor)")));
        PayeeTdsLedgerRow asha = ledgerRow(
                "Asha",
                "PROFESSIONAL_FEES",
                LocalDate.of(2026, 10, 5),
                "60000",
                "10",
                "6000",
                PayeeTdsRateReason.COMPANY,
                PAN);
        ledgerRows.add(asha);

        Form140PreviewResponse p = service.preview(FY, "Q3");
        assertThat(p.tan()).isNull();
        assertThat(p.portalFileProblems())
                .contains("Fill in: Deductor details (Payroll › Settings › TDS deductor)")
                .contains("Record the quarter's Form 140 TDS challans")
                .anyMatch(s -> s.startsWith("Mark Form 140 Q2 2026-2027 filed"));

        allocate(challan(TdsForm.F140, "9000", LocalDate.of(2026, 11, 7)), asha, "7000");
        assertThat(service.preview(FY, "Q3").portalFileProblems())
                .anyMatch(s -> s.startsWith("Some payee's TDS is covered by more than was deducted"));
    }

    @Test
    @DisplayName("Q1 2026-27 needs no previous Form 140 quarter; Q1 2027-28 needs Q4 2026-27")
    void previousQuarter() {
        assertThat(service.previousQuarterNotFiled(TENANT, TdsQuarter.parse(FY, "Q1")))
                .isNull();
        assertThat(service.previousQuarterNotFiled(TENANT, TdsQuarter.parse("2027-2028", "Q1")))
                .isEqualTo("Q4 2026-2027");
        assertThat(service.previousQuarterNotFiled(TENANT, TdsQuarter.parse(FY, "Q3")))
                .isNull();
    }

    @Test
    @DisplayName("TXT, the portal file, is refused with the problems list; CSV is made")
    void txtRefused() {
        assertThatThrownBy(() -> service.export(FY, "Q3", "txt"))
                .isInstanceOf(Form140ValidationException.class)
                .hasMessageStartingWith("The portal file cannot be made yet: ")
                .hasMessageContaining("Protean has not yet published the Form 140 file layout");
        assertThat(new String(service.export(FY, "Q3", "CSV"), java.nio.charset.StandardCharsets.UTF_8))
                .startsWith(Form140CsvFormatter.HEADER);
        assertThatThrownBy(() -> service.export(FY, "Q3", "PDF")).isInstanceOf(Form140ValidationException.class);
    }

    @Test
    @DisplayName("a tax year before 2026-27 (Form 26Q) and a bad quarter are refused")
    void earlierYearRefused() {
        assertThatThrownBy(() -> service.preview("2025-2026", "Q3"))
                .isInstanceOf(Form140ValidationException.class)
                .hasMessageContaining("26Q");
        assertThatThrownBy(() -> service.preview(FY, "Q5")).isInstanceOf(Form140ValidationException.class);
        verify(ledger, never()).rows(anyString(), anyString());
    }
}
