package com.infinevo.payroll.compliance.form131;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.infinevo.core.tenant.TenantBranding;
import com.infinevo.core.tenant.TenantClock;
import com.infinevo.core.tenant.TenantProfileService;
import com.infinevo.payroll.challan.PayeeAllocationService;
import com.infinevo.payroll.challan.PayeeDeductionChallan;
import com.infinevo.payroll.form16.exception.DeductorNotSetException;
import com.infinevo.payroll.payee.PanStatus;
import com.infinevo.payroll.payee.PayeeNotFoundException;
import com.infinevo.payroll.payee.PayeeResponse;
import com.infinevo.payroll.payee.PayeeService;
import com.infinevo.payroll.payee.PayeeStatus;
import com.infinevo.payroll.payee.PayeeType;
import com.infinevo.payroll.payee.bill.PayeeTdsLedgerQuery;
import com.infinevo.payroll.payee.bill.PayeeTdsLedgerRow;
import com.infinevo.payroll.payee.bill.PayeeTdsRateReason;
import com.infinevo.payroll.taxdeductor.TaxDeductorResponse;
import com.infinevo.payroll.taxdeductor.TaxDeductorService;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** W-125.11 §8: {@link Form131ServiceImpl} over mocks - deductor, year and the empty statement. */
class Form131ServiceImplTest {

    private static final String FY = "2026-2027";

    private TaxDeductorService deductors;
    private PayeeService payees;
    private PayeeTdsLedgerQuery ledger;
    private PayeeAllocationService allocations;
    private Form131ServiceImpl service;

    @BeforeEach
    void setUp() {
        deductors = mock(TaxDeductorService.class);
        TenantProfileService profile = mock(TenantProfileService.class);
        payees = mock(PayeeService.class);
        ledger = mock(PayeeTdsLedgerQuery.class);
        allocations = mock(PayeeAllocationService.class);
        TenantClock clock = mock(TenantClock.class);
        when(clock.today()).thenReturn(LocalDate.of(2026, 12, 6));
        when(profile.branding()).thenReturn(Optional.of(new TenantBranding("Acme Private Limited", null, null, null)));
        when(allocations.filedReturn(any(), any())).thenReturn(Optional.empty());
        service = new Form131ServiceImpl(deductors, profile, payees, ledger, allocations, clock);
    }

    static TaxDeductorResponse deductor() {
        return new TaxDeductorResponse(
                UUID.randomUUID(),
                UUID.randomUUID(),
                "BLRA12345B",
                "AAACA1234A",
                "BLR/TDS/1",
                null,
                "Rajesh Kumar",
                "Suresh Kumar",
                "Director",
                "K",
                null,
                null,
                null,
                null,
                null,
                null,
                Instant.now(),
                "system",
                Instant.now(),
                "system");
    }

    static PayeeResponse payee(UUID id, String name, String pan, PanStatus status, String address) {
        return new PayeeResponse(
                id,
                PayeeType.OUTSIDE,
                null,
                null,
                name,
                name,
                null,
                pan,
                status,
                false,
                null,
                null,
                null,
                address,
                "PROFESSIONAL_FEES",
                "Professional fees",
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                PayeeStatus.ACTIVE,
                null,
                List.of(),
                Instant.now(),
                Instant.now());
    }

    @Test
    @DisplayName("no TDS deductor: the same DeductorNotSetException Form 16 gives")
    void noDeductor() {
        when(deductors.current()).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.statement(FY, "Q3", UUID.randomUUID()))
                .isInstanceOf(DeductorNotSetException.class);
        verify(ledger, never()).rows(any(), any());
    }

    @Test
    @DisplayName("a tax year before 2026-27, or a malformed quarter, is refused")
    void yearBefore2026Refused() {
        when(deductors.current()).thenReturn(Optional.of(deductor()));
        assertThatThrownBy(() -> service.statement("2025-2026", "Q3", UUID.randomUUID()))
                .isInstanceOf(Form131ValidationException.class)
                .hasMessageContaining("2026-27");
        assertThatThrownBy(() -> service.payees("2025-2026", "Q1")).isInstanceOf(Form131ValidationException.class);
        assertThatThrownBy(() -> service.payees(FY, "Q5")).isInstanceOf(Form131ValidationException.class);
    }

    @Test
    @DisplayName("a payee with no TDS in the quarter: an empty statement, not an error")
    void noTdsIsEmptyStatement() {
        UUID id = UUID.randomUUID();
        when(deductors.current()).thenReturn(Optional.of(deductor()));
        when(payees.get(id)).thenReturn(payee(id, "Asha Rao", "ABCPK1234L", PanStatus.VALID, null));
        when(ledger.rows(FY, "Q3")).thenReturn(List.of());

        Form131Statement s = service.statement(FY, "q3", id);

        assertThat(s.rows()).isEmpty();
        assertThat(s.isFinal()).isFalse();
        assertThat(s.summary().tdsDeducted()).isEqualByComparingTo("0");
        assertThat(s.deductor().name()).isEqualTo("Acme Private Limited");
        assertThat(s.deductor().signatoryParentName()).isEqualTo("Suresh Kumar");
        assertThat(s.deductee().name()).isEqualTo("Asha Rao");
        verify(allocations, never()).challansByDeduction(any());
    }

    @Test
    @DisplayName("PAN as recorded: no PAN at deduction, PAN added later - the quarter still shows PAN not available")
    void panAsRecorded() {
        UUID id = UUID.randomUUID();
        when(deductors.current()).thenReturn(Optional.of(deductor()));
        // The payee has a valid PAN today; the quarter's deduction was made without one.
        PayeeResponse today = payee(id, "Asha Rao", "ABCPK1234L", PanStatus.VALID, null);
        when(payees.get(id)).thenReturn(today);
        when(payees.list(any())).thenReturn(List.of(today));
        PayeeTdsLedgerRow noPan = Form131AssemblerTest.row(
                id, LocalDate.of(2026, 10, 5), "50000", "20", "10000", PayeeTdsRateReason.NO_PAN);
        when(ledger.rows(FY, "Q3")).thenReturn(List.of(noPan));
        when(allocations.challansByDeduction(any())).thenReturn(Map.of());

        Form131Statement s = service.statement(FY, "Q3", id);
        assertThat(s.deductee().pan()).isEqualTo(Form131Assembler.PAN_NOT_AVAILABLE);
        assertThat(s.deductee().panStatus()).isEqualTo(PanStatus.MISSING);
        assertThat(s.rows()).singleElement().satisfies(r -> assertThat(r.panStatus())
                .isEqualTo(PanStatus.MISSING));
        assertThat(service.payees(FY, "Q3").payees()).singleElement().satisfies(p -> assertThat(p.panStatus())
                .isEqualTo(PanStatus.MISSING));

        // PAN added mid-quarter: the deductee block takes the latest row's PAN; each row keeps its own status.
        PayeeTdsLedgerRow withPan = Form131AssemblerTest.row(
                id, LocalDate.of(2026, 11, 5), "50000", "10", "5000", PayeeTdsRateReason.COMPANY);
        when(ledger.rows(FY, "Q3")).thenReturn(List.of(withPan, noPan));
        Form131Statement mixed = service.statement(FY, "Q3", id);
        assertThat(mixed.deductee().pan()).isEqualTo("ABCPK1234L");
        assertThat(mixed.deductee().panStatus()).isEqualTo(PanStatus.VALID);
        assertThat(mixed.rows())
                .extracting(Form131Statement.Row::panStatus)
                .containsExactly(PanStatus.MISSING, PanStatus.VALID);
        assertThat(service.payees(FY, "Q3").payees()).singleElement().satisfies(p -> assertThat(p.panStatus())
                .isEqualTo(PanStatus.VALID));
    }

    @Test
    @DisplayName("an unknown payee (or another tenant's) is PayeeNotFoundException")
    void unknownPayee() {
        UUID id = UUID.randomUUID();
        when(deductors.current()).thenReturn(Optional.of(deductor()));
        when(payees.get(id)).thenThrow(new PayeeNotFoundException("Payee not found: " + id));
        assertThatThrownBy(() -> service.statement(FY, "Q3", id)).isInstanceOf(PayeeNotFoundException.class);
    }

    @Test
    @DisplayName("payee list: payees with TDS only, by name, with covered and the final flag")
    void payeeList() {
        UUID asha = UUID.randomUUID();
        UUID ravi = UUID.randomUUID();
        UUID below = UUID.randomUUID();
        PayeeTdsLedgerRow a = Form131AssemblerTest.row(
                asha, LocalDate.of(2026, 10, 5), "60000", "10", "6000", PayeeTdsRateReason.COMPANY);
        PayeeTdsLedgerRow r = Form131AssemblerTest.row(
                ravi, LocalDate.of(2026, 10, 6), "50000", "20", "10000", PayeeTdsRateReason.NO_PAN);
        PayeeTdsLedgerRow z = Form131AssemblerTest.row(
                below, LocalDate.of(2026, 10, 7), "20000", "0", "0", PayeeTdsRateReason.BELOW_THRESHOLD);
        when(ledger.rows(FY, "Q3")).thenReturn(List.of(r, a, z));
        Map<UUID, List<PayeeDeductionChallan>> covered =
                Map.of(a.id(), List.of(Form131AssemblerTest.challan(a.id(), "11", LocalDate.of(2026, 11, 7), "6000")));
        when(allocations.challansByDeduction(any())).thenReturn(covered);
        when(payees.list(any()))
                .thenReturn(List.of(
                        payee(asha, "Asha Rao", "ABCPK1234L", PanStatus.VALID, null),
                        payee(ravi, "Ravi Iyer", null, PanStatus.MISSING, null)));
        when(deductors.current()).thenReturn(Optional.empty());

        Form131PayeeList list = service.currentQuarterPayees();

        assertThat(list.financialYear()).isEqualTo(FY);
        assertThat(list.quarter()).isEqualTo("Q3");
        assertThat(list.dueDate()).isEqualTo(LocalDate.of(2027, 2, 15));
        assertThat(list.filed()).isFalse();
        assertThat(list.deductorSet()).isFalse();
        assertThat(list.payees()).extracting(Form131PayeeList.Payee::name).containsExactly("Asha Rao", "Ravi Iyer");
        Form131PayeeList.Payee first = list.payees().get(0);
        assertThat(first.tdsDeducted()).isEqualTo(new BigDecimal("6000.00"));
        assertThat(first.tdsDeposited()).isEqualTo(new BigDecimal("6000.00"));
        assertThat(first.isFinal()).isFalse(); // not filed
        assertThat(list.payees().get(1).panStatus()).isEqualTo(PanStatus.MISSING);
        assertThat(list.payees().get(1).notCovered()).isEqualTo(new BigDecimal("10000.00"));
    }
}
