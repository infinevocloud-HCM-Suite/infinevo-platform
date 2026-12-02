package com.infinevo.core.leave;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Unit test for {@link LeaveBalanceService} (W-16.2, spec section 7, D-138).
 * Covers:
 * - remaining = entitlement + accrued + carried_forward - consumed
 * - available = remaining - pending (D-138)
 * - half-days survive precision calculations without truncation
 * - carry-forward days stop counting after carry_forward_expires_on
 */
class LeaveBalanceServiceTest {

    private static final UUID TENANT_ID = UUID.randomUUID();
    private static final UUID EMPLOYEE_ID = UUID.randomUUID();
    private static final UUID LEAVE_TYPE_ID = UUID.randomUUID();

    private LeaveAllocationRepository allocationRepository;
    private LeaveTypeRepository leaveTypeRepository;
    private LeaveConsumptionRepository consumptionRepository;
    private LeaveRequestRepository leaveRequestRepository;
    private LeaveBalanceService balanceService;

    @BeforeEach
    void setUp() {
        allocationRepository = mock(LeaveAllocationRepository.class);
        leaveTypeRepository = mock(LeaveTypeRepository.class);
        consumptionRepository = mock(LeaveConsumptionRepository.class);
        leaveRequestRepository = mock(LeaveRequestRepository.class);
        balanceService = new LeaveBalanceServiceImpl(
                allocationRepository, leaveTypeRepository, consumptionRepository, leaveRequestRepository);

        LeaveType leaveType = new LeaveType(
                TENANT_ID, "AL", "Annual Leave", true, LeaveUnit.DAYS, true, LocalDate.of(2026, 1, 1), null, true);
        when(leaveTypeRepository.findByTenantIdAndId(TENANT_ID, LEAVE_TYPE_ID)).thenReturn(Optional.of(leaveType));
    }

    @Test
    @DisplayName("Remaining balance matches entitlement + accrued + carried_forward - consumed, half-days survive")
    void balanceCalculationFormulaAndHalfDayPrecision() {
        LocalDate evalDate = LocalDate.of(2026, 6, 15);

        // entitlement 12.50, accrued 2.50, carried 5.50
        LeaveAllocation allocation = new LeaveAllocation(
                TENANT_ID,
                EMPLOYEE_ID,
                LEAVE_TYPE_ID,
                "2026",
                LocalDate.of(2026, 1, 1),
                LocalDate.of(2026, 12, 31),
                new BigDecimal("12.50"),
                new BigDecimal("2.50"),
                new BigDecimal("5.50"),
                LocalDate.of(2026, 6, 30), // expires June 30 (not expired yet!)
                BigDecimal.ONE,
                UUID.randomUUID());

        when(allocationRepository
                        .findFirstByTenantIdAndEmployeeIdAndLeaveTypeIdAndYearStartDateLessThanEqualAndYearEndDateGreaterThanEqual(
                                TENANT_ID, EMPLOYEE_ID, LEAVE_TYPE_ID, evalDate, evalDate))
                .thenReturn(Optional.of(allocation));

        Optional<LeaveBalanceResponse> balanceOpt =
                balanceService.getBalance(TENANT_ID, EMPLOYEE_ID, LEAVE_TYPE_ID, evalDate);
        assertThat(balanceOpt).isPresent();
        LeaveBalanceResponse balance = balanceOpt.get();

        assertThat(balance.entitlementDays()).isEqualByComparingTo("12.50");
        assertThat(balance.accruedDays()).isEqualByComparingTo("2.50");
        assertThat(balance.carriedForwardDays()).isEqualByComparingTo("5.50");
        assertThat(balance.consumedDays()).isEqualByComparingTo("0.00");

        // 12.50 + 2.50 + 5.50 - 0 = 20.50
        assertThat(balance.remainingDays()).isEqualByComparingTo("20.50");
    }

    @Test
    @DisplayName("D-138: Pending leave requests deduct from available balance while remaining balance stays unconsumed")
    void pendingRequestsDeductFromAvailableBalance() {
        LocalDate evalDate = LocalDate.of(2026, 6, 15);

        LeaveAllocation allocation = new LeaveAllocation(
                TENANT_ID,
                EMPLOYEE_ID,
                LEAVE_TYPE_ID,
                "2026",
                LocalDate.of(2026, 1, 1),
                LocalDate.of(2026, 12, 31),
                new BigDecimal("12.00"),
                BigDecimal.ZERO,
                BigDecimal.ZERO,
                null,
                BigDecimal.ONE,
                UUID.randomUUID());

        when(allocationRepository
                        .findFirstByTenantIdAndEmployeeIdAndLeaveTypeIdAndYearStartDateLessThanEqualAndYearEndDateGreaterThanEqual(
                                TENANT_ID, EMPLOYEE_ID, LEAVE_TYPE_ID, evalDate, evalDate))
                .thenReturn(Optional.of(allocation));

        LeaveRequest pendingReq = mock(LeaveRequest.class);
        when(pendingReq.getWorkingDays()).thenReturn(new BigDecimal("3.00"));
        when(pendingReq.getFromDate()).thenReturn(LocalDate.of(2026, 6, 20));
        when(pendingReq.getToDate()).thenReturn(LocalDate.of(2026, 6, 22));

        when(leaveRequestRepository.findByTenantIdAndEmployeeIdAndLeaveTypeIdAndStatus(
                        TENANT_ID, EMPLOYEE_ID, LEAVE_TYPE_ID, LeaveRequestStatus.PENDING))
                .thenReturn(List.of(pendingReq));

        Optional<LeaveBalanceResponse> balanceOpt =
                balanceService.getBalance(TENANT_ID, EMPLOYEE_ID, LEAVE_TYPE_ID, evalDate);
        assertThat(balanceOpt).isPresent();
        LeaveBalanceResponse balance = balanceOpt.get();

        assertThat(balance.remainingDays()).isEqualByComparingTo("12.00");
        assertThat(balance.pendingDays()).isEqualByComparingTo("3.00");
        assertThat(balance.availableDays()).isEqualByComparingTo("9.00");
    }

    @Test
    @DisplayName(
            "D-138: When request is rejected or withdrawn, it is excluded from pending requests, restoring available balance")
    void rejectedOrWithdrawnRequestRestoresAvailableBalance() {
        LocalDate evalDate = LocalDate.of(2026, 6, 15);

        LeaveAllocation allocation = new LeaveAllocation(
                TENANT_ID,
                EMPLOYEE_ID,
                LEAVE_TYPE_ID,
                "2026",
                LocalDate.of(2026, 1, 1),
                LocalDate.of(2026, 12, 31),
                new BigDecimal("12.00"),
                BigDecimal.ZERO,
                BigDecimal.ZERO,
                null,
                BigDecimal.ONE,
                UUID.randomUUID());

        when(allocationRepository
                        .findFirstByTenantIdAndEmployeeIdAndLeaveTypeIdAndYearStartDateLessThanEqualAndYearEndDateGreaterThanEqual(
                                TENANT_ID, EMPLOYEE_ID, LEAVE_TYPE_ID, evalDate, evalDate))
                .thenReturn(Optional.of(allocation));

        // When rejected, repository returns no PENDING requests
        when(leaveRequestRepository.findByTenantIdAndEmployeeIdAndLeaveTypeIdAndStatus(
                        TENANT_ID, EMPLOYEE_ID, LEAVE_TYPE_ID, LeaveRequestStatus.PENDING))
                .thenReturn(List.of());

        Optional<LeaveBalanceResponse> balanceOpt =
                balanceService.getBalance(TENANT_ID, EMPLOYEE_ID, LEAVE_TYPE_ID, evalDate);
        assertThat(balanceOpt).isPresent();
        LeaveBalanceResponse balance = balanceOpt.get();

        assertThat(balance.pendingDays()).isEqualByComparingTo("0.00");
        assertThat(balance.availableDays()).isEqualByComparingTo("12.00");
    }

    @Test
    @DisplayName("Carried-forward days stop counting towards balance after carry_forward_expires_on")
    void carriedForwardExpiresOnEnforced() {
        LocalDate evalDateAfterExpiry = LocalDate.of(2026, 7, 1);

        LeaveAllocation allocation = new LeaveAllocation(
                TENANT_ID,
                EMPLOYEE_ID,
                LEAVE_TYPE_ID,
                "2026",
                LocalDate.of(2026, 1, 1),
                LocalDate.of(2026, 12, 31),
                new BigDecimal("15.00"),
                new BigDecimal("0.00"),
                new BigDecimal("5.00"),
                LocalDate.of(2026, 6, 30), // expired yesterday!
                BigDecimal.ONE,
                UUID.randomUUID());

        when(allocationRepository
                        .findFirstByTenantIdAndEmployeeIdAndLeaveTypeIdAndYearStartDateLessThanEqualAndYearEndDateGreaterThanEqual(
                                TENANT_ID, EMPLOYEE_ID, LEAVE_TYPE_ID, evalDateAfterExpiry, evalDateAfterExpiry))
                .thenReturn(Optional.of(allocation));

        Optional<LeaveBalanceResponse> balanceOpt =
                balanceService.getBalance(TENANT_ID, EMPLOYEE_ID, LEAVE_TYPE_ID, evalDateAfterExpiry);
        assertThat(balanceOpt).isPresent();
        LeaveBalanceResponse balance = balanceOpt.get();

        // Carried forward stops counting after expiry date
        assertThat(balance.carriedForwardDays()).isEqualByComparingTo("0.00");
        // 15.00 + 0 + 0 - 0 = 15.00
        assertThat(balance.remainingDays()).isEqualByComparingTo("15.00");
    }

    @Test
    @DisplayName("Leave consumed after carry_forward_expires_on does not revive lapsed days (W-16.2)")
    void expiredCarryForwardNotRevivedByLaterConsumption() {
        UUID allocId = UUID.randomUUID();
        LocalDate expiry = LocalDate.of(2026, 6, 30);
        LocalDate evalDate = LocalDate.of(2026, 8, 1);

        LeaveAllocation allocation = new LeaveAllocation(
                TENANT_ID,
                EMPLOYEE_ID,
                LEAVE_TYPE_ID,
                "2026",
                LocalDate.of(2026, 1, 1),
                LocalDate.of(2026, 12, 31),
                new BigDecimal("20.00"),
                new BigDecimal("0.00"),
                new BigDecimal("5.00"),
                expiry,
                BigDecimal.ONE,
                UUID.randomUUID());
        allocation.setId(allocId);

        when(allocationRepository
                        .findFirstByTenantIdAndEmployeeIdAndLeaveTypeIdAndYearStartDateLessThanEqualAndYearEndDateGreaterThanEqual(
                                TENANT_ID, EMPLOYEE_ID, LEAVE_TYPE_ID, evalDate, evalDate))
                .thenReturn(Optional.of(allocation));

        // 2 days consumed before expiry (on or before 2026-06-30)
        when(consumptionRepository.sumConsumedDaysByAllocationAndConsumedOnLessThanEqual(TENANT_ID, allocId, expiry))
                .thenReturn(new BigDecimal("2.00"));
        // Total 6 days consumed as of 2026-08-01 (4 days taken after expiry)
        when(consumptionRepository.sumConsumedDaysByAllocation(TENANT_ID, allocId))
                .thenReturn(new BigDecimal("6.00"));

        Optional<LeaveBalanceResponse> balanceOpt =
                balanceService.getBalance(TENANT_ID, EMPLOYEE_ID, LEAVE_TYPE_ID, evalDate);
        assertThat(balanceOpt).isPresent();
        LeaveBalanceResponse balance = balanceOpt.get();

        // Effective carried forward is only the 2 days taken before expiry; the other 3 lapsed
        assertThat(balance.carriedForwardDays()).isEqualByComparingTo("2.00");
        assertThat(balance.consumedDays()).isEqualByComparingTo("6.00");
        // Remaining: 20 entitlement + 2 effective carried - 6 consumed = 16.00 (NOT 19.00!)
        assertThat(balance.remainingDays()).isEqualByComparingTo("16.00");
    }

    @Test
    @DisplayName("A balance is expired when its leave type has ended or is switched off (W-77.1)")
    void expiredWhenLeaveTypeEndedOrSwitchedOff() {
        LocalDate evalDate = LocalDate.of(2026, 11, 2);
        LocalDate ended = LocalDate.of(2025, 12, 30);
        assertThat(balanceFor(
                        new LeaveType(
                                TENANT_ID,
                                "CO",
                                "Comp Off",
                                true,
                                LeaveUnit.DAYS,
                                true,
                                LocalDate.of(2025, 1, 1),
                                ended,
                                true),
                        evalDate))
                .satisfies(b -> {
                    assertThat(b.expired()).isTrue();
                    assertThat(b.leaveTypeValidTo()).isEqualTo(ended);
                    assertThat(b.remainingDays()).isEqualByComparingTo("13.00"); // days still shown, as history
                });
        assertThat(balanceFor(
                                new LeaveType(
                                        TENANT_ID,
                                        "OLD",
                                        "Old Leave",
                                        true,
                                        LeaveUnit.DAYS,
                                        true,
                                        LocalDate.of(2025, 1, 1),
                                        null,
                                        false),
                                evalDate)
                        .expired())
                .isTrue();
        assertThat(balanceFor(
                                new LeaveType(
                                        TENANT_ID,
                                        "CL",
                                        "Casual Leave",
                                        true,
                                        LeaveUnit.DAYS,
                                        true,
                                        LocalDate.of(2025, 1, 1),
                                        LocalDate.of(2026, 12, 30),
                                        true),
                                evalDate)
                        .expired())
                .isFalse();
    }

    @Test
    @DisplayName("A future asOf (Allocations asks as of 31 December) does not mark a still-running type expired")
    void futureAsOfJudgesExpiryOnToday() {
        LocalDate farYearEnd = LocalDate.of(2999, 12, 31);
        assertThat(balanceFor(
                                new LeaveType(
                                        TENANT_ID,
                                        "CL",
                                        "Casual Leave",
                                        true,
                                        LeaveUnit.DAYS,
                                        true,
                                        LocalDate.of(2025, 1, 1),
                                        LocalDate.of(2999, 12, 30),
                                        true),
                                farYearEnd)
                        .expired())
                .isFalse();
    }

    private LeaveBalanceResponse balanceFor(LeaveType type, LocalDate evalDate) {
        UUID typeId = UUID.randomUUID();
        when(leaveTypeRepository.findByTenantIdAndId(TENANT_ID, typeId)).thenReturn(Optional.of(type));
        LeaveAllocation allocation = new LeaveAllocation(
                TENANT_ID,
                EMPLOYEE_ID,
                typeId,
                "2026",
                LocalDate.of(2026, 1, 1),
                LocalDate.of(2026, 12, 31),
                new BigDecimal("13.00"),
                BigDecimal.ZERO,
                BigDecimal.ZERO,
                null,
                BigDecimal.ONE,
                UUID.randomUUID());
        when(allocationRepository
                        .findFirstByTenantIdAndEmployeeIdAndLeaveTypeIdAndYearStartDateLessThanEqualAndYearEndDateGreaterThanEqual(
                                TENANT_ID, EMPLOYEE_ID, typeId, evalDate, evalDate))
                .thenReturn(Optional.of(allocation));
        return balanceService
                .getBalance(TENANT_ID, EMPLOYEE_ID, typeId, evalDate)
                .orElseThrow();
    }

    @Test
    @DisplayName("W-90.1: the balance carries the encashable flag of its leave type")
    void balanceCarriesTheEncashableFlag() {
        LocalDate evalDate = LocalDate.of(2026, 6, 15);
        LeaveAllocation allocation = new LeaveAllocation(
                TENANT_ID,
                EMPLOYEE_ID,
                LEAVE_TYPE_ID,
                "2026",
                LocalDate.of(2026, 1, 1),
                LocalDate.of(2026, 12, 31),
                new BigDecimal("12.00"),
                BigDecimal.ZERO,
                BigDecimal.ZERO,
                null,
                BigDecimal.ONE,
                UUID.randomUUID());
        when(allocationRepository
                        .findFirstByTenantIdAndEmployeeIdAndLeaveTypeIdAndYearStartDateLessThanEqualAndYearEndDateGreaterThanEqual(
                                TENANT_ID, EMPLOYEE_ID, LEAVE_TYPE_ID, evalDate, evalDate))
                .thenReturn(Optional.of(allocation));

        // The type from setUp() has the flag off.
        assertThat(balanceService
                        .getBalance(TENANT_ID, EMPLOYEE_ID, LEAVE_TYPE_ID, evalDate)
                        .orElseThrow()
                        .encashable())
                .isFalse();

        LeaveType encashable = new LeaveType(
                TENANT_ID, "EL", "Earned Leave", true, LeaveUnit.DAYS, true, LocalDate.of(2026, 1, 1), null, true);
        encashable.setEncashable(true);
        when(leaveTypeRepository.findByTenantIdAndId(TENANT_ID, LEAVE_TYPE_ID)).thenReturn(Optional.of(encashable));

        assertThat(balanceService
                        .getBalance(TENANT_ID, EMPLOYEE_ID, LEAVE_TYPE_ID, evalDate)
                        .orElseThrow()
                        .encashable())
                .isTrue();
    }
}
