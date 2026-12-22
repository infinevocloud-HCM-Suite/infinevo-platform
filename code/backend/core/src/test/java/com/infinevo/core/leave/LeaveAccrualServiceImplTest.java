package com.infinevo.core.leave;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.infinevo.core.employee.EmployeeRepository;
import com.infinevo.core.leave.AccrualWorkedDaysService.WorkedDaysEvaluation;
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
    @DisplayName("A day is judged only once it is 7 days old; today, the last 6 days and future dates wait")
    void judgesOnlyDaysAtLeastSevenDaysOld() {
        Clock jan10Clock = Clock.fixed(Instant.parse("2027-01-10T01:00:00Z"), ZoneOffset.UTC);
        LeaveAccrualServiceImpl jan10Service =
                new LeaveAccrualServiceImpl(allocationRepo, policyRepo, employeeRepo, workedDaysService, jan10Clock);

        LeavePolicy policy = streakPolicy(20);
        when(policyRepo.findById(POLICY_ID)).thenReturn(Optional.of(policy));
        LeaveAllocation alloc = allocation2027();
        LocalDate start = LocalDate.of(2027, 1, 1);
        LocalDate jan3 = LocalDate.of(2027, 1, 3);

        Map<LocalDate, BigDecimal> worked = new HashMap<>();
        for (int i = 0; i < 3; i++) {
            worked.put(start.plusDays(i), BigDecimal.ONE);
        }
        when(workedDaysService.evaluate(TENANT, EMPLOYEE, null, policy, start, jan3))
                .thenReturn(new WorkedDaysEvaluation(worked, Set.of()));

        boolean updated = jan10Service.accrueAllocation(TENANT, alloc, LocalDate.of(2027, 3, 31));

        assertThat(updated).isTrue();
        assertThat(alloc.getStreakDays()).isEqualByComparingTo("3");
        assertThat(alloc.getStreakEvaluatedUntil()).isEqualTo(jan3);
    }

    @Test
    @DisplayName("A timesheet approved inside the 7-day window still counts; nothing is judged before then")
    void lateApprovalInsideWindowCounts() {
        LeavePolicy policy = streakPolicy(20);
        policy.setWorkedDaysSource(WorkedDaysSource.TIMESHEET);
        when(policyRepo.findById(POLICY_ID)).thenReturn(Optional.of(policy));
        LeaveAllocation alloc = allocation2027();
        LocalDate start = LocalDate.of(2027, 1, 1);
        LocalDate jan8 = LocalDate.of(2027, 1, 8);

        // Jan 9 run (Fri): Jan 4-8 week still in draft, so nothing after Jan 2 is judged yet.
        Clock jan9Clock = Clock.fixed(Instant.parse("2027-01-09T01:00:00Z"), ZoneOffset.UTC);
        LeaveAccrualServiceImpl jan9 =
                new LeaveAccrualServiceImpl(allocationRepo, policyRepo, employeeRepo, workedDaysService, jan9Clock);
        LocalDate jan2 = LocalDate.of(2027, 1, 2);
        when(workedDaysService.evaluate(TENANT, EMPLOYEE, null, policy, start, jan2))
                .thenReturn(new WorkedDaysEvaluation(Map.of(start, BigDecimal.ONE), Set.of(jan2)));
        jan9.accrueAllocation(TENANT, alloc, jan8);
        assertThat(alloc.getStreakEvaluatedUntil()).isEqualTo(jan2);

        // Jan 15 run: the week was approved on Jan 12, so Jan 3-8 count.
        Clock jan15Clock = Clock.fixed(Instant.parse("2027-01-15T01:00:00Z"), ZoneOffset.UTC);
        LeaveAccrualServiceImpl jan15 =
                new LeaveAccrualServiceImpl(allocationRepo, policyRepo, employeeRepo, workedDaysService, jan15Clock);
        LocalDate jan3 = LocalDate.of(2027, 1, 3);
        Map<LocalDate, BigDecimal> week = new HashMap<>();
        for (int i = 4; i <= 8; i++) {
            week.put(LocalDate.of(2027, 1, i), BigDecimal.ONE);
        }
        when(workedDaysService.evaluate(TENANT, EMPLOYEE, null, policy, jan3, jan8))
                .thenReturn(new WorkedDaysEvaluation(week, Set.of(jan3)));
        jan15.accrueAllocation(TENANT, alloc, LocalDate.of(2027, 1, 14));

        assertThat(alloc.getStreakDays()).isEqualByComparingTo("6");
        assertThat(alloc.getStreakEvaluatedUntil()).isEqualTo(jan8);
    }

    @Test
    @DisplayName("Fix #2: Mid-year switch respects lastAccruedOn and policy effectiveFrom (no double credit)")
    void midYearSwitchNoDoubleCredit() {
        Clock mayClock = Clock.fixed(Instant.parse("2027-05-07T01:00:00Z"), ZoneOffset.UTC);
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
    @DisplayName("Switch from plain monthly mid-month starts the streak on the 1st of the next month")
    void midMonthSwitchStartsNextMonth() {
        Clock aprClock = Clock.fixed(Instant.parse("2027-04-11T01:00:00Z"), ZoneOffset.UTC);
        LeaveAccrualServiceImpl aprService =
                new LeaveAccrualServiceImpl(allocationRepo, policyRepo, employeeRepo, workedDaysService, aprClock);

        LeavePolicy policy = streakPolicy(20);
        when(policyRepo.findById(POLICY_ID)).thenReturn(Optional.of(policy));

        LeaveAllocation alloc = allocation2027();
        alloc.setAccruedDays(new BigDecimal("3"));
        alloc.setLastAccruedOn(LocalDate.of(2027, 3, 1)); // plain monthly credited all of March on Mar 1

        LocalDate apr1 = LocalDate.of(2027, 4, 1);
        LocalDate apr4 = LocalDate.of(2027, 4, 4);
        when(workedDaysService.evaluate(TENANT, EMPLOYEE, null, policy, apr1, apr4))
                .thenReturn(new WorkedDaysEvaluation(Map.of(apr1, BigDecimal.ONE), Set.of()));

        aprService.accrueAllocation(TENANT, alloc, LocalDate.of(2027, 4, 10));

        assertThat(alloc.getStreakEvaluatedUntil()).isEqualTo(apr4);
        assertThat(alloc.getAccruedDays()).isEqualByComparingTo("3");
    }

    @Test
    @DisplayName("Year close on Jan 1 judges Dec 25-31 at once (no window), before the reset carries forward")
    void closeEndedStreakYearsJudgesLastWeekAtOnce() {
        Clock jan1Clock = Clock.fixed(Instant.parse("2028-01-01T01:00:00Z"), ZoneOffset.UTC);
        LeaveAccrualServiceImpl jan1Service =
                new LeaveAccrualServiceImpl(allocationRepo, policyRepo, employeeRepo, workedDaysService, jan1Clock);

        LeavePolicy policy = streakPolicy(20);
        when(policyRepo.findById(POLICY_ID)).thenReturn(Optional.of(policy));

        LeaveAllocation alloc2027 = allocation2027();
        alloc2027.setStreakDays(new BigDecimal("15"));
        alloc2027.setStreakEvaluatedUntil(LocalDate.of(2027, 12, 24));

        LocalDate jan1 = LocalDate.of(2028, 1, 1);
        LocalDate dec25 = LocalDate.of(2027, 12, 25);
        LocalDate dec31 = LocalDate.of(2027, 12, 31);
        when(allocationRepo.findPendingYearEndStreakAllocations(TENANT, jan1, jan1.minusDays(7)))
                .thenReturn(List.of(alloc2027));
        Map<LocalDate, BigDecimal> worked = new HashMap<>();
        for (int i = 27; i <= 31; i++) {
            worked.put(LocalDate.of(2027, 12, i), BigDecimal.ONE);
        }
        when(workedDaysService.evaluate(TENANT, EMPLOYEE, null, policy, dec25, dec31))
                .thenReturn(new WorkedDaysEvaluation(worked, Set.of(dec25, LocalDate.of(2027, 12, 26))));

        int updated = jan1Service.closeEndedStreakYears(TENANT, jan1);

        assertThat(updated).isEqualTo(1);
        assertThat(alloc2027.getAccruedDays()).isEqualByComparingTo("1");
        assertThat(alloc2027.getStreakEvaluatedUntil()).isEqualTo(dec31);
    }

    @Test
    @DisplayName("Streak switched off mid-year: plain monthly pays only months the streak has not judged")
    void streakSwitchedOffDoesNotBackPayJudgedMonths() {
        Clock julClock = Clock.fixed(Instant.parse("2027-07-02T01:00:00Z"), ZoneOffset.UTC);
        LeaveAccrualServiceImpl julService =
                new LeaveAccrualServiceImpl(allocationRepo, policyRepo, employeeRepo, workedDaysService, julClock);

        LeavePolicy plain = streakPolicy(20);
        plain.setMinDaysWorkedForAccrual(null);
        plain.setWorkedDaysSource(null);
        when(policyRepo.findById(POLICY_ID)).thenReturn(Optional.of(plain));

        LeaveAllocation alloc = allocation2027();
        alloc.setStreakEvaluatedUntil(LocalDate.of(2027, 6, 23)); // no streak credit yet, lastAccruedOn null

        julService.accrueAllocation(TENANT, alloc, LocalDate.of(2027, 7, 2));

        // June was partly judged by the streak; plain monthly pays June and July only, not January to July.
        assertThat(alloc.getAccruedDays()).isEqualByComparingTo("2");
    }

    @Test
    @DisplayName("Streak switched back on after plain monthly: starts after the last paid month, streak from 0")
    void streakSwitchedBackOnStartsFresh() {
        Clock julClock = Clock.fixed(Instant.parse("2027-07-11T01:00:00Z"), ZoneOffset.UTC);
        LeaveAccrualServiceImpl julService =
                new LeaveAccrualServiceImpl(allocationRepo, policyRepo, employeeRepo, workedDaysService, julClock);

        LeavePolicy policy = streakPolicy(20);
        when(policyRepo.findById(POLICY_ID)).thenReturn(Optional.of(policy));

        LeaveAllocation alloc = allocation2027();
        alloc.setStreakEvaluatedUntil(LocalDate.of(2027, 4, 30));
        alloc.setStreakDays(new BigDecimal("12"));
        alloc.setAccruedDays(new BigDecimal("2"));
        alloc.setLastAccruedOn(LocalDate.of(2027, 6, 1)); // plain monthly paid May and June

        LocalDate jul1 = LocalDate.of(2027, 7, 1);
        LocalDate jul4 = LocalDate.of(2027, 7, 4);
        Map<LocalDate, BigDecimal> worked = new HashMap<>();
        worked.put(jul1, BigDecimal.ONE);
        worked.put(LocalDate.of(2027, 7, 2), BigDecimal.ONE);
        when(workedDaysService.evaluate(TENANT, EMPLOYEE, null, policy, jul1, jul4))
                .thenReturn(new WorkedDaysEvaluation(worked, Set.of(LocalDate.of(2027, 7, 3), jul4)));

        julService.accrueAllocation(TENANT, alloc, LocalDate.of(2027, 7, 10));

        assertThat(alloc.getStreakDays()).isEqualByComparingTo("2");
        assertThat(alloc.getStreakEvaluatedUntil()).isEqualTo(jul4);
        assertThat(alloc.getAccruedDays()).isEqualByComparingTo("2");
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
