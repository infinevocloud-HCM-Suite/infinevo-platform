package com.infinevo.core.leave;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.infinevo.core.employee.EmployeeRepository;
import com.infinevo.core.leave.AccrualWorkedDaysService.WorkedDaysEvaluation;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.HashSet;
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

    private final LeaveAccrualServiceImpl service =
            new LeaveAccrualServiceImpl(allocationRepo, policyRepo, employeeRepo, workedDaysService);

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
