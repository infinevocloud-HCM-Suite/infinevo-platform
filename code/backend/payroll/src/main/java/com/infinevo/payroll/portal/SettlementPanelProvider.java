package com.infinevo.payroll.portal;

import com.infinevo.core.portal.PanelDescriptor;
import com.infinevo.core.portal.PortalPanelProvider;
import com.infinevo.payroll.settlement.FnfSettlementRepository;
import com.infinevo.payroll.settlement.SettlementStatus;
import com.infinevo.shared.entitlement.PlatformModule;
import com.infinevo.shared.tenant.TenantContext;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * The "Final settlement" tab on /me (W-90.4 §10), shown only to an employee whose settlement is approved
 * or paid: everyone else gets no empty tab. Display order 10, after onboarding (9).
 */
@Component
public class SettlementPanelProvider implements PortalPanelProvider {

    static final int DISPLAY_ORDER = 10;

    private static final List<SettlementStatus> VISIBLE = List.of(SettlementStatus.APPROVED, SettlementStatus.PAID);

    private final FnfSettlementRepository settlements;

    public SettlementPanelProvider(FnfSettlementRepository settlements) {
        this.settlements = Objects.requireNonNull(settlements, "settlements must not be null");
    }

    @Override
    public String code() {
        return "settlement";
    }

    @Override
    public PlatformModule module() {
        return PlatformModule.PAYROLL;
    }

    /** Reads the database, so it needs the transaction the tenant binding lives in. */
    @Override
    @Transactional(readOnly = true)
    public PanelDescriptor panel(UUID employeeId) {
        if (employeeId == null) {
            return null;
        }
        UUID tenantId = TenantContext.current().orElse(null);
        if (tenantId == null || !settlements.existsByTenantIdAndEmployeeIdAndStatusIn(tenantId, employeeId, VISIBLE)) {
            return null;
        }
        return new PanelDescriptor(
                "settlement",
                "Final settlement",
                DISPLAY_ORDER,
                "/api/v1/me/settlement",
                "payroll.settlement.read_own");
    }
}
