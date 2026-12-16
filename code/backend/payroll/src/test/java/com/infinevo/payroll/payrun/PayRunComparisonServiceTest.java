package com.infinevo.payroll.payrun;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.infinevo.core.employee.EmployeeResponse;
import com.infinevo.core.employee.EmployeeService;
import com.infinevo.core.employee.EmploymentStatus;
import com.infinevo.shared.tenant.TenantContext;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class PayRunComparisonServiceTest {

    private static final UUID TENANT_ID = UUID.randomUUID();
    private static final UUID RUN_ID = UUID.randomUUID();

    private PayRunRepository payRunRepo;
    private EmployeePayRunRepository empRunRepo;
    private EmployeePayRunLineRepository lineRepo;
    private PayRunLineSnapshotRepository snapRepo;
    private EmployeeService empService;
    private PayRunComparisonService service;

    @BeforeEach
    void setUp() {
        TenantContext.set(TENANT_ID);
        payRunRepo = mock(PayRunRepository.class);
        empRunRepo = mock(EmployeePayRunRepository.class);
        lineRepo = mock(EmployeePayRunLineRepository.class);
        snapRepo = mock(PayRunLineSnapshotRepository.class);
        empService = mock(EmployeeService.class);
        service = new PayRunComparisonService(payRunRepo, empRunRepo, lineRepo, snapRepo, empService);
    }

    @AfterEach
    void tearDown() {
        TenantContext.clear();
    }

    @Test
    void groupsSharedLineChangesSortsByMagnitudeAndThrows404WhenEmpty() {
        PayRun run = mock(PayRun.class);
        when(run.getId()).thenReturn(RUN_ID);
        when(run.getPeriod()).thenReturn(YearMonth.of(2026, 11));
        when(run.getTotalNetPay()).thenReturn(new BigDecimal("10000.00"));
        when(payRunRepo.findByIdAndTenantId(RUN_ID, TENANT_ID)).thenReturn(Optional.of(run));

        // 1. Nothing to compare -> throws PayRunNothingToCompareException
        when(snapRepo.findByTenantIdAndPayrunId(TENANT_ID, RUN_ID)).thenReturn(List.of());
        when(payRunRepo.findFirstByTenantIdAndPeriodAndRunTypeAndStatusAndComputedAtIsNotNullOrderByCreatedAtDesc(
                        TENANT_ID, "2026-11", PayRunType.REGULAR, PayRunStatus.CANCELLED))
                .thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.compare(RUN_ID, PayRunComparisonService.CompareWith.PREVIOUS_COMPUTE))
                .isInstanceOf(PayRunNothingToCompareException.class)
                .hasMessage("nothing to compare");

        // 2. Snapshot comparison with 2 employees sharing identical change + 1 big TDS change
        UUID e1 = UUID.randomUUID();
        UUID e2 = UUID.randomUUID();
        UUID e3 = UUID.randomUUID();
        UUID r1Id = UUID.randomUUID();
        UUID r2Id = UUID.randomUUID();
        UUID r3Id = UUID.randomUUID();
        EmployeePayRun row1 = row(r1Id, e1, InclusionStatus.INCLUDED, new BigDecimal("5000"));
        EmployeePayRun row2 = row(r2Id, e2, InclusionStatus.INCLUDED, new BigDecimal("5000"));
        EmployeePayRun row3 = row(r3Id, e3, InclusionStatus.INCLUDED, new BigDecimal("10000"));
        when(empRunRepo.findByTenantIdAndPayrunId(TENANT_ID, RUN_ID)).thenReturn(List.of(row1, row2, row3));

        EmployeeResponse emp1 = emp(e1, "E01", "Aman", "K");
        EmployeeResponse emp2 = emp(e2, "E02", "Riya", "S");
        EmployeeResponse emp3 = emp(e3, "P001", "Priya", "N");
        when(empService.findByIdInIncludingDeleted(any())).thenReturn(Map.of(e1, emp1, e2, emp2, e3, emp3));

        when(snapRepo.findByTenantIdAndPayrunId(TENANT_ID, RUN_ID))
                .thenReturn(List.of(new PayRunLineSnapshot(
                        TENANT_ID, RUN_ID, e3, 1, LineKind.DEDUCTION, "TDS", "TDS", new BigDecimal("438720.00"))));

        EmployeePayRunLine l1 = line(r1Id, LineKind.DEDUCTION, "MANUAL", "Manual Deduction", new BigDecimal("120.00"));
        EmployeePayRunLine l2 = line(r2Id, LineKind.DEDUCTION, "MANUAL", "Manual Deduction", new BigDecimal("120.00"));
        when(lineRepo.findByTenantIdAndPayrunId(TENANT_ID, RUN_ID)).thenReturn(List.of(l1, l2));

        PayRunComparisonResponse res = service.compare(RUN_ID, PayRunComparisonService.CompareWith.PREVIOUS_COMPUTE);
        assertThat(res.totalCount()).isEqualTo(2);
        // Biggest change first: P001 TDS 438720 -> 0
        assertThat(res.rows().get(0).employeeNumber()).isEqualTo("P001");
        assertThat(res.rows().get(0).before()).isEqualByComparingTo("438720.00");
        assertThat(res.rows().get(0).now()).isEqualByComparingTo("0");
        // Grouped row: "2 people"
        assertThat(res.rows().get(1).employeeName()).isEqualTo("2 people");
        assertThat(res.rows().get(1).groupCount()).isEqualTo(2);
    }

    @Test
    void snapshotBaselineListsAddedAndRemovedAndIgnoresSkippedRowsStaleLines() {
        PayRun run = mock(PayRun.class);
        when(run.getId()).thenReturn(RUN_ID);
        when(run.getPeriod()).thenReturn(YearMonth.of(2026, 11));
        when(run.getTotalNetPay()).thenReturn(new BigDecimal("2000.00"));
        when(payRunRepo.findByIdAndTenantId(RUN_ID, TENANT_ID)).thenReturn(Optional.of(run));

        UUID stays = UUID.randomUUID();
        UUID joiner = UUID.randomUUID();
        UUID leaver = UUID.randomUUID();
        UUID oldSkip = UUID.randomUUID();
        UUID rStays = UUID.randomUUID();
        UUID rJoiner = UUID.randomUUID();
        UUID rLeaver = UUID.randomUUID();
        EmployeePayRun stayRow = row(rStays, stays, InclusionStatus.INCLUDED, new BigDecimal("1000"));
        EmployeePayRun joinRow = row(rJoiner, joiner, InclusionStatus.INCLUDED, new BigDecimal("1000"));
        // Skipped by Update this run, still holding the lines of the earlier compute.
        EmployeePayRun leaveRow = row(rLeaver, leaver, InclusionStatus.SKIPPED, new BigDecimal("900"));
        when(empRunRepo.findByTenantIdAndPayrunId(TENANT_ID, RUN_ID)).thenReturn(List.of(stayRow, joinRow, leaveRow));
        EmployeePayRunLine stayLine = line(rStays, LineKind.EARNING, "BASIC", "Basic", new BigDecimal("1000"));
        EmployeePayRunLine joinLine = line(rJoiner, LineKind.EARNING, "BASIC", "Basic", new BigDecimal("1000"));
        EmployeePayRunLine leaveLine = line(rLeaver, LineKind.EARNING, "BASIC", "Basic", new BigDecimal("900"));
        when(lineRepo.findByTenantIdAndPayrunId(TENANT_ID, RUN_ID)).thenReturn(List.of(stayLine, joinLine, leaveLine));
        when(snapRepo.findByTenantIdAndPayrunId(TENANT_ID, RUN_ID))
                .thenReturn(List.of(
                        new PayRunLineSnapshot(
                                TENANT_ID,
                                RUN_ID,
                                stays,
                                2,
                                LineKind.EARNING,
                                "BASIC",
                                "Basic",
                                new BigDecimal("1000")),
                        new PayRunLineSnapshot(
                                TENANT_ID,
                                RUN_ID,
                                leaver,
                                2,
                                LineKind.EARNING,
                                "BASIC",
                                "Basic",
                                new BigDecimal("900")),
                        // From an older compute: not the previous one, so not part of the baseline.
                        new PayRunLineSnapshot(
                                TENANT_ID,
                                RUN_ID,
                                oldSkip,
                                1,
                                LineKind.EARNING,
                                "BASIC",
                                "Basic",
                                new BigDecimal("5"))));
        EmployeeResponse empStays = emp(stays, "S-1", "Sam", "A");
        EmployeeResponse empJoiner = emp(joiner, "J-1", "Jo", "B");
        EmployeeResponse empLeaver = emp(leaver, "L-1", "Lee", "C");
        EmployeeResponse empOld = emp(oldSkip, "O-1", "Old", "D");
        when(empService.findByIdInIncludingDeleted(any()))
                .thenReturn(Map.of(stays, empStays, joiner, empJoiner, leaver, empLeaver, oldSkip, empOld));

        PayRunComparisonResponse res = service.compare(RUN_ID, PayRunComparisonService.CompareWith.PREVIOUS_COMPUTE);

        assertThat(res.added())
                .extracting(PayRunComparisonResponse.EmployeeRef::employeeNumber)
                .containsExactly("J-1");
        assertThat(res.removed())
                .extracting(PayRunComparisonResponse.EmployeeRef::employeeNumber)
                .containsExactly("L-1");
        assertThat(res.netBefore()).isEqualByComparingTo("1900");
        assertThat(res.rows())
                .extracting(PayRunComparisonResponse.Row::employeeNumber)
                .containsExactlyInAnyOrder("L-1", "J-1")
                .doesNotContain("O-1");
    }

    private static EmployeePayRun row(UUID id, UUID empId, InclusionStatus status, BigDecimal net) {
        EmployeePayRun r = mock(EmployeePayRun.class);
        when(r.getId()).thenReturn(id);
        when(r.getEmployeeId()).thenReturn(empId);
        when(r.getInclusionStatus()).thenReturn(status);
        when(r.getNetPay()).thenReturn(net);
        return r;
    }

    private static EmployeePayRunLine line(UUID empRunId, LineKind kind, String code, String name, BigDecimal amount) {
        EmployeePayRunLine l = mock(EmployeePayRunLine.class);
        when(l.getEmployeePayrunId()).thenReturn(empRunId);
        when(l.getLineKind()).thenReturn(kind);
        when(l.getComponentCode()).thenReturn(code);
        when(l.getComponentName()).thenReturn(name);
        when(l.getAmount()).thenReturn(amount);
        return l;
    }

    private static EmployeeResponse emp(UUID id, String num, String first, String last) {
        return new EmployeeResponse(
                id,
                TENANT_ID,
                num,
                first,
                null,
                last,
                null,
                LocalDate.of(2024, 1, 1),
                null,
                EmploymentStatus.ACTIVE,
                null,
                null,
                false,
                null,
                null,
                null,
                null,
                null,
                null);
    }
}
