package com.infinevo.core.leave;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.infinevo.core.payinput.PayInputService;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

/** W-90 — {@link LeaveConsumptionServiceImpl#recordEncashment}, without a database. */
class LeaveEncashmentTest {

    private static final LocalDate AS_OF = LocalDate.of(2026, 11, 30);
    private static final String REF = "fnf:3f1c2a54-6f0e-4a55-9c0b-0d1f6a3b9e21";

    private final UUID tenantId = UUID.randomUUID();
    private final UUID employeeId = UUID.randomUUID();
    private final UUID leaveTypeId = UUID.randomUUID();
    private final UUID allocationId = UUID.randomUUID();

    private LeaveConsumptionRepository consumptions;
    private LeaveMonthlyLopRepository lops;
    private LeaveAllocationRepository allocations;
    private LeavePolicyRepository policies;
    private LeaveBalanceService balances;
    private LopDerivationService lopDerivation;
    private PayInputService payInputs;
    private LeaveConsumptionServiceImpl service;

    @BeforeEach
    void setUp() {
        consumptions = mock(LeaveConsumptionRepository.class);
        lops = mock(LeaveMonthlyLopRepository.class);
        allocations = mock(LeaveAllocationRepository.class);
        policies = mock(LeavePolicyRepository.class);
        balances = mock(LeaveBalanceService.class);
        lopDerivation = mock(LopDerivationService.class);
        payInputs = mock(PayInputService.class);
        service = new LeaveConsumptionServiceImpl(
                consumptions, lops, allocations, policies, balances, lopDerivation, payInputs);
    }

    private void allocationInForce() {
        LeaveAllocation allocation = new LeaveAllocation();
        allocation.setId(allocationId);
        allocation.setTenantId(tenantId);
        allocation.setEmployeeId(employeeId);
        allocation.setLeaveTypeId(leaveTypeId);
        when(allocations
                        .findFirstByTenantIdAndEmployeeIdAndLeaveTypeIdAndYearStartDateLessThanEqualAndYearEndDateGreaterThanEqual(
                                tenantId, employeeId, leaveTypeId, AS_OF, AS_OF))
                .thenReturn(Optional.of(allocation));
    }

    private void remaining(String days) {
        LeaveBalanceResponse balance = mock(LeaveBalanceResponse.class);
        when(balance.remainingDays()).thenReturn(new BigDecimal(days));
        when(balances.getBalance(tenantId, employeeId, leaveTypeId, AS_OF)).thenReturn(Optional.of(balance));
    }

    private LeaveConsumption saved() {
        ArgumentCaptor<LeaveConsumption> row = ArgumentCaptor.forClass(LeaveConsumption.class);
        verify(consumptions).save(row.capture());
        return row.getValue();
    }

    @Test
    @DisplayName("days within the balance: one row against the allocation in force, dated asOf, carrying the reference")
    void recordsOneRow() {
        allocationInForce();
        remaining("12.00");

        LeaveEncashmentResult result =
                service.recordEncashment(tenantId, employeeId, leaveTypeId, new BigDecimal("7.5"), AS_OF, REF);

        assertThat(result).isEqualTo(new LeaveEncashmentResult(new BigDecimal("7.50"), new BigDecimal("7.50"), false));
        LeaveConsumption row = saved();
        assertThat(row.getAllocationId()).isEqualTo(allocationId);
        assertThat(row.getEmployeeId()).isEqualTo(employeeId);
        assertThat(row.getLeaveRequestId()).isNull();
        assertThat(row.getSourceRef()).isEqualTo(REF);
        assertThat(row.getConsumedDays()).isEqualByComparingTo("7.50");
        assertThat(row.getConsumedOn()).isEqualTo(AS_OF);
        assertThat(row.getPeriod()).isEqualTo("2026-11");
        assertThat(row.getReversesId()).isNull();
    }

    @Test
    @DisplayName("never loss of pay, never a pay input, never a new allocation - even when the days exceed the balance")
    void neverLossOfPayOrPayInput() {
        allocationInForce();
        remaining("3.00");

        LeaveEncashmentResult result =
                service.recordEncashment(tenantId, employeeId, leaveTypeId, new BigDecimal("10"), AS_OF, REF);

        assertThat(result.requestedDays()).isEqualByComparingTo("10.00");
        assertThat(result.consumedDays()).isEqualByComparingTo("3.00");
        assertThat(saved().getConsumedDays()).isEqualByComparingTo("3.00");
        verifyNoInteractions(payInputs, lops, lopDerivation, policies);
        verify(allocations, never()).save(any());
    }

    @Test
    @DisplayName("a balance of zero or below, or no balance at all: nothing is written")
    void nothingLeftWritesNothing() {
        allocationInForce();
        remaining("-2.00");
        assertThat(service.recordEncashment(tenantId, employeeId, leaveTypeId, BigDecimal.ONE, AS_OF, REF)
                        .consumedDays())
                .isEqualByComparingTo("0.00");

        when(balances.getBalance(tenantId, employeeId, leaveTypeId, AS_OF)).thenReturn(Optional.empty());
        assertThat(service.recordEncashment(tenantId, employeeId, leaveTypeId, BigDecimal.ONE, AS_OF, REF)
                        .consumedDays())
                .isEqualByComparingTo("0.00");

        remaining("5.00");
        assertThat(service.recordEncashment(tenantId, employeeId, leaveTypeId, BigDecimal.ZERO, AS_OF, REF)
                        .consumedDays())
                .isEqualByComparingTo("0.00");
        verify(consumptions, never()).save(any());
    }

    @Test
    @DisplayName("no allocation in force on the day: nothing is written and none is created")
    void noAllocationWritesNothing() {
        when(allocations
                        .findFirstByTenantIdAndEmployeeIdAndLeaveTypeIdAndYearStartDateLessThanEqualAndYearEndDateGreaterThanEqual(
                                tenantId, employeeId, leaveTypeId, AS_OF, AS_OF))
                .thenReturn(Optional.empty());

        LeaveEncashmentResult result =
                service.recordEncashment(tenantId, employeeId, leaveTypeId, new BigDecimal("4"), AS_OF, REF);

        assertThat(result.consumedDays()).isEqualByComparingTo("0.00");
        assertThat(result.alreadyRecorded()).isFalse();
        verify(consumptions, never()).save(any());
        verify(allocations, never()).save(any());
        verifyNoInteractions(balances);
    }

    @Test
    @DisplayName("the same reference again: nothing is written, the answer carries the days the reference holds")
    void repeatIsANoOp() {
        allocationInForce();
        when(consumptions.existsByTenantIdAndSourceRefAndAllocationIdAndReversesIdIsNull(tenantId, REF, allocationId))
                .thenReturn(true);
        when(consumptions.sumConsumedDaysBySourceRefAndAllocation(tenantId, REF, allocationId))
                .thenReturn(new BigDecimal("7.5"));

        LeaveEncashmentResult result =
                service.recordEncashment(tenantId, employeeId, leaveTypeId, new BigDecimal("9"), AS_OF, REF);

        assertThat(result).isEqualTo(new LeaveEncashmentResult(new BigDecimal("9.00"), new BigDecimal("7.50"), true));
        verify(consumptions, never()).save(any());
        verifyNoInteractions(balances);
    }

    @Test
    @DisplayName("a missing argument, days below zero or a reference over 64 characters is refused before any read")
    void badArgumentsAreRefused() {
        assertThatThrownBy(() -> service.recordEncashment(null, employeeId, leaveTypeId, BigDecimal.ONE, AS_OF, REF))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() ->
                        service.recordEncashment(tenantId, employeeId, leaveTypeId, new BigDecimal("-1"), AS_OF, REF))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.recordEncashment(tenantId, employeeId, leaveTypeId, BigDecimal.ONE, null, REF))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.recordEncashment(
                        tenantId, employeeId, leaveTypeId, BigDecimal.ONE, AS_OF, "x".repeat(65)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(
                        () -> service.recordEncashment(tenantId, employeeId, leaveTypeId, BigDecimal.ONE, AS_OF, " "))
                .isInstanceOf(IllegalArgumentException.class);
        verifyNoInteractions(allocations, consumptions, balances);
    }
}
