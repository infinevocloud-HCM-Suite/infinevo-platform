package com.infinevo.core.leave;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.infinevo.core.attendance.OpenAttendanceSession;
import com.infinevo.core.employee.EmployeeRepository;
import com.infinevo.core.leave.AccrualWorkedDaysService.WorkedDaysEvaluation;
import com.infinevo.core.timesheet.ApprovedTimesheetHours;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Unit tests for {@link LeaveAccrualServiceImpl} W-130 streak accrual & 2026 protection. */
class LeaveAccrualServiceImplTest {

    private static final UUID TENANT = UUID.randomUUID();
    private static final UUID EMPLOYEE = UUID.randomUUID();
    private static final UUID POLICY_ID = UUID.randomUUID();

    private final LeaveAllocationRepository allocationRepo = mock(LeaveAllocationRepository.class);
    private final LeavePolicyRepository policyRepo = mock(LeavePolicyRepository.class);
    private final EmployeeRepository employeeRepo = mock(EmployeeRepository.class);
    private final AccrualWorkedDaysService workedDaysService = mock(AccrualWorkedDaysService.class);

    private final LeaveAccrualServiceImpl service = new LeaveAccrualServiceImpl(
            allocationRepo,
            policyRepo,
            employeeRepo,
            workedDaysService,
            Clock.fixed(Instant.parse("2027-03-01T01:00:00Z"), ZoneOffset.UTC));

    @Test
    @DisplayName("20 continuous worked days across month boundary credits +1 and resets streak to 0")
    void twentyDaysAcrossMonthsCreditsAndResets() {
        LeavePolicy policy = streakPolicy(20);
        when(policyRepo.findById(POLICY_ID)).thenReturn(Optional.of(policy));

        LeaveAllocation alloc = allocation2027();
        LocalDate start = LocalDate.of(2027, 1, 18);
        alloc.setStreakEvaluatedUntil(start.minusDays(1));
        LocalDate asOf = LocalDate.of(2027, 2, 12);

        Map<LocalDate, BigDecimal> worked = new HashMap<>();
        Set<LocalDate> neutral = new HashSet<>();
        int workCount = 0;
        LocalDate d = start;
        while (!d.isAfter(asOf)) {
            if (d.getDayOfWeek().getValue() >= 6) {
                neutral.add(d);
            } else if (workCount < 20) {
                worked.put(d, BigDecimal.ONE);
                workCount++;
            }
            d = d.plusDays(1);
        }

        when(workedDaysService.evaluate(TENANT, EMPLOYEE, null, policy, start, asOf))
                .thenReturn(new WorkedDaysEvaluation(worked, neutral));

        boolean updated = service.accrueAllocation(TENANT, alloc, asOf);

        assertThat(updated).isTrue();
        assertThat(alloc.getAccruedDays()).isEqualByComparingTo("1");
        assertThat(alloc.getStreakDays()).isEqualByComparingTo("0");
        assertThat(alloc.getStreakEvaluatedUntil()).isEqualTo(asOf);
        assertThat(alloc.getLastAccruedOn()).isEqualTo(asOf);

        // Idempotent re-run on same asOf does nothing
        assertThat(service.accrueAllocation(TENANT, alloc, asOf)).isFalse();
    }

    @Test
    @DisplayName("Absence on day 20 resets streak from 19 to 0 without crediting")
    void absenceResetsStreak() {
        LeavePolicy policy = streakPolicy(20);
        when(policyRepo.findById(POLICY_ID)).thenReturn(Optional.of(policy));

        LeaveAllocation alloc = allocation2027();
        LocalDate start = LocalDate.of(2027, 1, 1);
        LocalDate asOf = LocalDate.of(2027, 1, 20);

        Map<LocalDate, BigDecimal> worked = new HashMap<>();
        for (int i = 0; i < 19; i++) {
            worked.put(start.plusDays(i), BigDecimal.ONE);
        }
        // Day 20 (2027-01-20) has 0 worked and is not neutral

        when(workedDaysService.evaluate(TENANT, EMPLOYEE, null, policy, start, asOf))
                .thenReturn(new WorkedDaysEvaluation(worked, Set.of()));

        service.accrueAllocation(TENANT, alloc, asOf);

        assertThat(alloc.getAccruedDays()).isEqualByComparingTo("0");
        assertThat(alloc.getStreakDays()).isEqualByComparingTo("0");
        assertThat(alloc.getStreakEvaluatedUntil()).isEqualTo(asOf);
    }

    @Test
    @DisplayName("2026 allocations ignore streak policy and use legacy monthly accrual")
    void year2026Protected() {
        LeavePolicy policy = streakPolicy(20);
        when(policyRepo.findById(POLICY_ID)).thenReturn(Optional.of(policy));

        LeaveAllocation alloc2026 = new LeaveAllocation(
                TENANT,
                EMPLOYEE,
                UUID.randomUUID(),
                "2026",
                LocalDate.of(2026, 1, 1),
                LocalDate.of(2026, 12, 31),
                new BigDecimal("12"),
                BigDecimal.ZERO,
                BigDecimal.ZERO,
                null,
                BigDecimal.ONE,
                POLICY_ID);

        boolean updated = service.accrueAllocation(TENANT, alloc2026, LocalDate.of(2026, 3, 15));

        assertThat(updated).isTrue();
        assertThat(alloc2026.getAccruedDays()).isEqualByComparingTo("3");
        assertThat(alloc2026.getStreakEvaluatedUntil()).isNull();
    }

    @Test
    @DisplayName("Fix #1 & #3: Nightly job at 01:00 UTC and future asOf never evaluate today or future dates")
    void neverEvaluatesTodayOrFuture() {
        Clock jan10Clock = Clock.fixed(Instant.parse("2027-01-10T01:00:00Z"), ZoneOffset.UTC);
        LeaveAccrualServiceImpl jan10Service =
                new LeaveAccrualServiceImpl(allocationRepo, policyRepo, employeeRepo, workedDaysService, jan10Clock);

        LeavePolicy policy = streakPolicy(20);
        when(policyRepo.findById(POLICY_ID)).thenReturn(Optional.of(policy));
        LeaveAllocation alloc = allocation2027();
        LocalDate start = LocalDate.of(2027, 1, 1);
        LocalDate yesterday = LocalDate.of(2027, 1, 9);

        Map<LocalDate, BigDecimal> worked = new HashMap<>();
        for (int i = 0; i < 9; i++) {
            worked.put(start.plusDays(i), BigDecimal.ONE);
        }
        when(workedDaysService.evaluate(TENANT, EMPLOYEE, null, policy, start, yesterday))
                .thenReturn(new WorkedDaysEvaluation(worked, Set.of()));

        // Passing today (Jan 10) or a future date (Mar 31) caps evalEnd at yesterday (Jan 9)
        boolean updated = jan10Service.accrueAllocation(TENANT, alloc, LocalDate.of(2027, 3, 31));

        assertThat(updated).isTrue();
        assertThat(alloc.getStreakDays()).isEqualByComparingTo("9");
        assertThat(alloc.getStreakEvaluatedUntil()).isEqualTo(yesterday);
    }

    @Test
    @DisplayName("Fix #2: Mid-year switch respects lastAccruedOn and policy effectiveFrom (no double credit)")
    void midYearSwitchNoDoubleCredit() {
        Clock mayClock = Clock.fixed(Instant.parse("2027-05-01T01:00:00Z"), ZoneOffset.UTC);
        LeaveAccrualServiceImpl mayService =
                new LeaveAccrualServiceImpl(allocationRepo, policyRepo, employeeRepo, workedDaysService, mayClock);

        LeavePolicy policy = streakPolicy(20);
        policy.setEffectiveFrom(LocalDate.of(2027, 4, 1));
        when(policyRepo.findById(POLICY_ID)).thenReturn(Optional.of(policy));

        LeaveAllocation alloc = allocation2027();
        alloc.setAccruedDays(new BigDecimal("3"));
        alloc.setLastAccruedOn(LocalDate.of(2027, 3, 31));
        alloc.setStreakEvaluatedUntil(null);

        LocalDate aprStart = LocalDate.of(2027, 4, 1);
        LocalDate aprEnd = LocalDate.of(2027, 4, 30);
        Map<LocalDate, BigDecimal> worked = new HashMap<>();
        for (int i = 0; i < 20; i++) {
            worked.put(aprStart.plusDays(i), BigDecimal.ONE);
        }
        when(workedDaysService.evaluate(TENANT, EMPLOYEE, null, policy, aprStart, aprEnd))
                .thenReturn(new WorkedDaysEvaluation(worked, Set.of()));

        mayService.accrueAllocation(TENANT, alloc, LocalDate.of(2027, 4, 30));

        assertThat(alloc.getAccruedDays()).isEqualByComparingTo("4");
    }

    @Test
    @DisplayName("Fix #6: accrueAll on 1 Jan evaluates 31 Dec of previous year if streakEvaluatedUntil < yearEndDate")
    void yearEndDec31EvaluatedOnJan1() {
        Clock jan1Clock = Clock.fixed(Instant.parse("2028-01-01T01:00:00Z"), ZoneOffset.UTC);
        LeaveAccrualServiceImpl jan1Service =
                new LeaveAccrualServiceImpl(allocationRepo, policyRepo, employeeRepo, workedDaysService, jan1Clock);

        LeavePolicy policy = streakPolicy(20);
        when(policyRepo.findById(POLICY_ID)).thenReturn(Optional.of(policy));

        LeaveAllocation alloc2027 = allocation2027();
        alloc2027.setStreakDays(new BigDecimal("19"));
        LocalDate dec30 = LocalDate.of(2027, 12, 30);
        LocalDate dec31 = LocalDate.of(2027, 12, 31);
        alloc2027.setStreakEvaluatedUntil(dec30);

        LocalDate jan1 = LocalDate.of(2028, 1, 1);
        when(allocationRepo.findByTenantIdAndYearStartDateLessThanEqualAndYearEndDateGreaterThanEqual(
                        TENANT, jan1, jan1))
                .thenReturn(List.of());
        when(allocationRepo.findPendingYearEndStreakAllocations(TENANT, jan1, jan1.minusDays(7)))
                .thenReturn(List.of(alloc2027));
        when(workedDaysService.evaluate(TENANT, EMPLOYEE, null, policy, dec31, dec31))
                .thenReturn(new WorkedDaysEvaluation(Map.of(dec31, BigDecimal.ONE), Set.of()));

        int updatedCount = jan1Service.accrueAll(TENANT, jan1);

        assertThat(updatedCount).isEqualTo(1);
        assertThat(alloc2027.getAccruedDays()).isEqualByComparingTo("1");
        assertThat(alloc2027.getStreakDays()).isEqualByComparingTo("0");
        assertThat(alloc2027.getStreakEvaluatedUntil()).isEqualTo(dec31);
    }

    @Test
    @DisplayName("Fix #7: Pending SUBMITTED timesheet holds cursor before pending date until approved 10 days later")
    void pendingTimesheetHoldsCursorUntilApproved() {
        Clock day15Clock = Clock.fixed(Instant.parse("2027-01-15T01:00:00Z"), ZoneOffset.UTC);
        LeaveAccrualServiceImpl svc =
                new LeaveAccrualServiceImpl(allocationRepo, policyRepo, employeeRepo, workedDaysService, day15Clock);
        ApprovedTimesheetHours timesheetPort = mock(ApprovedTimesheetHours.class);
        svc.setApprovedTimesheetHours(timesheetPort);

        LeavePolicy policy = streakPolicy(20);
        policy.setWorkedDaysSource(WorkedDaysSource.TIMESHEET);
        when(policyRepo.findById(POLICY_ID)).thenReturn(Optional.of(policy));

        LeaveAllocation alloc = allocation2027();
        LocalDate start = LocalDate.of(2027, 1, 1);
        LocalDate day12 = LocalDate.of(2027, 1, 12);
        LocalDate day13 = LocalDate.of(2027, 1, 13);
        LocalDate day14 = LocalDate.of(2027, 1, 14);

        // Days 13-14 are SUBMITTED (not yet approved)
        when(timesheetPort.pendingDates(TENANT, EMPLOYEE, start, day14)).thenReturn(Set.of(day13, day14));
        Map<LocalDate, BigDecimal> approved12 = new HashMap<>();
        for (int i = 0; i < 12; i++) {
            approved12.put(start.plusDays(i), BigDecimal.ONE);
        }
        when(workedDaysService.evaluate(TENANT, EMPLOYEE, null, policy, start, day12))
                .thenReturn(new WorkedDaysEvaluation(approved12, Set.of()));

        svc.accrueAllocation(TENANT, alloc, day14);
        assertThat(alloc.getStreakDays()).isEqualByComparingTo("12");
        assertThat(alloc.getStreakEvaluatedUntil()).isEqualTo(day12);

        // 10 days later (Jan 25): manager approves Days 13-20
        Clock day25Clock = Clock.fixed(Instant.parse("2027-01-25T01:00:00Z"), ZoneOffset.UTC);
        LeaveAccrualServiceImpl svcLater =
                new LeaveAccrualServiceImpl(allocationRepo, policyRepo, employeeRepo, workedDaysService, day25Clock);
        svcLater.setApprovedTimesheetHours(timesheetPort);

        LocalDate day20 = LocalDate.of(2027, 1, 20);
        when(timesheetPort.pendingDates(TENANT, EMPLOYEE, day13, day20)).thenReturn(Set.of());
        Map<LocalDate, BigDecimal> approvedNext8 = new HashMap<>();
        for (int i = 12; i < 20; i++) {
            approvedNext8.put(start.plusDays(i), BigDecimal.ONE);
        }
        when(workedDaysService.evaluate(TENANT, EMPLOYEE, null, policy, day13, day20))
                .thenReturn(new WorkedDaysEvaluation(approvedNext8, Set.of()));

        svcLater.accrueAllocation(TENANT, alloc, day20);
        assertThat(alloc.getAccruedDays()).isEqualByComparingTo("1");
        assertThat(alloc.getStreakDays()).isEqualByComparingTo("0");
    }

    @Test
    @DisplayName("Fix #8: Open night-shift ClockSession holds evalEnd before open attendanceDate until clock-out")
    void openNightShiftSessionHoldsCursor() {
        Clock jan11Clock = Clock.fixed(Instant.parse("2027-01-11T01:00:00Z"), ZoneOffset.UTC);
        LeaveAccrualServiceImpl svc =
                new LeaveAccrualServiceImpl(allocationRepo, policyRepo, employeeRepo, workedDaysService, jan11Clock);
        OpenAttendanceSession openSessionPort = mock(OpenAttendanceSession.class);
        svc.setOpenAttendanceSession(openSessionPort);

        LeavePolicy policy = streakPolicy(20);
        policy.setWorkedDaysSource(WorkedDaysSource.ATTENDANCE);
        when(policyRepo.findById(POLICY_ID)).thenReturn(Optional.of(policy));

        LeaveAllocation alloc = allocation2027();
        LocalDate jan1 = LocalDate.of(2027, 1, 1);
        LocalDate jan9 = LocalDate.of(2027, 1, 9);
        LocalDate jan10 = LocalDate.of(2027, 1, 10);

        when(openSessionPort.openAttendanceDate(TENANT, EMPLOYEE)).thenReturn(Optional.of(jan10));
        Map<LocalDate, BigDecimal> worked9 = new HashMap<>();
        for (int i = 0; i < 9; i++) {
            worked9.put(jan1.plusDays(i), BigDecimal.ONE);
        }
        when(workedDaysService.evaluate(TENANT, EMPLOYEE, null, policy, jan1, jan9))
                .thenReturn(new WorkedDaysEvaluation(worked9, Set.of()));

        svc.accrueAllocation(TENANT, alloc, jan10);
        assertThat(alloc.getStreakDays()).isEqualByComparingTo("9");
        assertThat(alloc.getStreakEvaluatedUntil()).isEqualTo(jan9);
    }

    private static LeavePolicy streakPolicy(int minDays) {
        LeavePolicy policy = new LeavePolicy();
        policy.setId(POLICY_ID);
        policy.setAccrualEnabled(true);
        policy.setAccrualFrequency(AccrualFrequency.MONTHLY);
        policy.setAccrualUnits(BigDecimal.ONE);
        policy.setMinDaysWorkedForAccrual(minDays);
        policy.setWorkedDaysSource(WorkedDaysSource.ATTENDANCE);
        return policy;
    }

    private static LeaveAllocation allocation2027() {
        return new LeaveAllocation(
                TENANT,
                EMPLOYEE,
                UUID.randomUUID(),
                "2027",
                LocalDate.of(2027, 1, 1),
                LocalDate.of(2027, 12, 31),
                new BigDecimal("12"),
                BigDecimal.ZERO,
                BigDecimal.ZERO,
                null,
                BigDecimal.ONE,
                POLICY_ID);
    }
}
