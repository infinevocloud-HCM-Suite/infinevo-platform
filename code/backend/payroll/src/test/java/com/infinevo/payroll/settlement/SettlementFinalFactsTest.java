package com.infinevo.payroll.settlement;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.infinevo.core.exit.FinalSettlementFacts;
import com.infinevo.shared.entitlement.EntitlementService;
import com.infinevo.shared.entitlement.PlatformModule;
import com.infinevo.shared.tenant.TenantContext;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.support.StaticListableBeanFactory;

/**
 * W-103.4: payroll's answer to core's {@link FinalSettlementFacts} port - the live settlement's state, the last
 * working day it uses and the day it was paid; empty for a tenant without Payroll.
 */
class SettlementFinalFactsTest {

    private static final UUID TENANT = UUID.randomUUID();
    private static final UUID EMPLOYEE = UUID.randomUUID();
    private static final LocalDate LAST_DAY = LocalDate.of(2026, 11, 30);

    private FnfSettlementRepository repository;
    private EntitlementService entitlements;
    private SettlementFinalFacts facts;

    @BeforeEach
    void setUp() {
        TenantContext.set(TENANT);
        repository = mock(FnfSettlementRepository.class);
        entitlements = mock(EntitlementService.class);
        when(entitlements.holds(PlatformModule.PAYROLL)).thenReturn(true);
        StaticListableBeanFactory beans = new StaticListableBeanFactory();
        beans.addBean("entitlements", entitlements);
        ObjectProvider<EntitlementService> provider = beans.getBeanProvider(EntitlementService.class);
        ObjectProvider<com.infinevo.core.tenant.TenantClock> noClock =
                new StaticListableBeanFactory().getBeanProvider(com.infinevo.core.tenant.TenantClock.class);
        facts = new SettlementFinalFacts(repository, provider, noClock);
    }

    @AfterEach
    void tearDown() {
        TenantContext.clear();
    }

    private void live(SettlementStatus status, Instant paidAt) {
        FnfSettlement settlement = new FnfSettlement(TENANT, EMPLOYEE, "tester");
        settlement.setLastWorkingDay(LAST_DAY);
        settlement.setStatus(status);
        settlement.setPaidAt(paidAt);
        when(repository.findFirstByTenantIdAndEmployeeIdAndStatusNot(TENANT, EMPLOYEE, SettlementStatus.CANCELLED))
                .thenReturn(Optional.of(settlement));
    }

    @Test
    @DisplayName("draft, approved and paid are told with the last working day; paid carries the day in India")
    void liveStates() {
        live(SettlementStatus.DRAFT, null);
        assertThat(facts.settlementOf(TENANT, EMPLOYEE))
                .contains(new FinalSettlementFacts.FinalSettlement(FinalSettlementFacts.Status.DRAFT, LAST_DAY, null));

        live(SettlementStatus.APPROVED, null);
        assertThat(facts.settlementOf(TENANT, EMPLOYEE).orElseThrow().status())
                .isEqualTo(FinalSettlementFacts.Status.APPROVED);

        // 20:00 UTC on 5 December is 6 December in India.
        live(SettlementStatus.PAID, Instant.parse("2026-12-05T20:00:00Z"));
        assertThat(facts.settlementOf(TENANT, EMPLOYEE))
                .contains(new FinalSettlementFacts.FinalSettlement(
                        FinalSettlementFacts.Status.PAID, LAST_DAY, LocalDate.of(2026, 12, 6)));
    }

    @Test
    @DisplayName("none started, a tenant without Payroll, or a missing id: empty")
    void empty() {
        when(repository.findFirstByTenantIdAndEmployeeIdAndStatusNot(TENANT, EMPLOYEE, SettlementStatus.CANCELLED))
                .thenReturn(Optional.empty());
        assertThat(facts.settlementOf(TENANT, EMPLOYEE)).isEmpty();

        live(SettlementStatus.PAID, Instant.now());
        when(entitlements.holds(PlatformModule.PAYROLL)).thenReturn(false);
        assertThat(facts.settlementOf(TENANT, EMPLOYEE)).isEmpty();

        assertThat(facts.settlementOf(null, EMPLOYEE)).isEmpty();
        assertThat(facts.settlementOf(TENANT, null)).isEmpty();
    }

    @Test
    @DisplayName("statusesOf: one query for a list of leavers; none, or no Payroll, is absent")
    void statusesInOneQuery() {
        UUID other = UUID.randomUUID();
        UUID none = UUID.randomUUID();
        FnfSettlement draft = new FnfSettlement(TENANT, EMPLOYEE, "tester");
        draft.setStatus(SettlementStatus.DRAFT);
        FnfSettlement paid = new FnfSettlement(TENANT, other, "tester");
        paid.setStatus(SettlementStatus.PAID);
        when(repository.findByTenantIdAndEmployeeIdInAndStatusNot(
                        TENANT, java.util.List.of(EMPLOYEE, other, none), SettlementStatus.CANCELLED))
                .thenReturn(java.util.List.of(draft, paid));

        assertThat(facts.statusesOf(TENANT, java.util.List.of(EMPLOYEE, other, none)))
                .containsExactlyInAnyOrderEntriesOf(java.util.Map.of(
                        EMPLOYEE, FinalSettlementFacts.Status.DRAFT, other, FinalSettlementFacts.Status.PAID));
        org.mockito.Mockito.verify(repository, org.mockito.Mockito.never())
                .findFirstByTenantIdAndEmployeeIdAndStatusNot(
                        org.mockito.ArgumentMatchers.any(),
                        org.mockito.ArgumentMatchers.any(),
                        org.mockito.ArgumentMatchers.any());

        when(entitlements.holds(PlatformModule.PAYROLL)).thenReturn(false);
        assertThat(facts.statusesOf(TENANT, java.util.List.of(EMPLOYEE))).isEmpty();
        assertThat(facts.statusesOf(TENANT, java.util.List.of())).isEmpty();
    }

    @Test
    @DisplayName("a cancelled settlement has no live status")
    void cancelledIsNotLive() {
        org.assertj.core.api.Assertions.assertThatThrownBy(
                        () -> SettlementFinalFacts.toStatus(SettlementStatus.CANCELLED))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
