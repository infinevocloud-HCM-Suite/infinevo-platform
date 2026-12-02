package com.infinevo.payroll.portal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.infinevo.core.portal.PanelDescriptor;
import com.infinevo.payroll.settlement.FnfSettlementRepository;
import com.infinevo.payroll.settlement.SettlementStatus;
import com.infinevo.shared.entitlement.PlatformModule;
import com.infinevo.shared.tenant.TenantContext;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** W-90.4 §10 — the leaver's settlement tab shows only once a settlement is approved or paid. */
class SettlementPanelProviderTest {

    private final FnfSettlementRepository settlements = mock(FnfSettlementRepository.class);
    private final SettlementPanelProvider provider = new SettlementPanelProvider(settlements);

    @AfterEach
    void clearTenant() {
        TenantContext.clear();
    }

    @Test
    @DisplayName("an approved or paid settlement: the panel, behind payroll.settlement.read_own")
    void shownForAnApprovedOrPaidSettlement() {
        UUID tenantId = UUID.randomUUID();
        UUID employeeId = UUID.randomUUID();
        TenantContext.set(tenantId);
        when(settlements.existsByTenantIdAndEmployeeIdAndStatusIn(
                        tenantId, employeeId, List.of(SettlementStatus.APPROVED, SettlementStatus.PAID)))
                .thenReturn(true);

        assertThat(provider.code()).isEqualTo("settlement");
        assertThat(provider.module()).isEqualTo(PlatformModule.PAYROLL);
        PanelDescriptor desc = provider.panel(employeeId);
        assertThat(desc.code()).isEqualTo("settlement");
        assertThat(desc.title()).isEqualTo("Final settlement");
        assertThat(desc.displayOrder()).isEqualTo(10);
        assertThat(desc.endpoint()).isEqualTo("/api/v1/me/settlement");
        assertThat(desc.requiredAction()).isEqualTo("payroll.settlement.read_own");
    }

    @Test
    @DisplayName("no settlement, or one still in draft or cancelled: no panel")
    void hiddenWithoutAnApprovedOrPaidSettlement() {
        TenantContext.set(UUID.randomUUID());
        when(settlements.existsByTenantIdAndEmployeeIdAndStatusIn(any(), any(), any()))
                .thenReturn(false);

        assertThat(provider.panel(UUID.randomUUID())).isNull();
    }

    @Test
    @DisplayName("no employee or no tenant bound: no panel, and the database is not read")
    void hiddenWithoutEmployeeOrTenant() {
        assertThat(provider.panel(UUID.randomUUID())).isNull();
        TenantContext.set(UUID.randomUUID());
        assertThat(provider.panel(null)).isNull();
        verifyNoInteractions(settlements);
    }
}
