package com.infinevo.hrms.portal;

import com.infinevo.core.portal.PanelDescriptor;
import com.infinevo.core.portal.PortalPanelProvider;
import com.infinevo.shared.entitlement.PlatformModule;
import java.util.UUID;
import org.springframework.stereotype.Component;

/**
 * The "Resignation" tab on /me (W-103.6 §11): resign, see the exit's stage, withdraw while allowed, and open the
 * letters once ready. Shown to every employee who may read their own exit, so there is a place to resign from.
 * Display order 11, after the final settlement (10).
 */
@Component
public class ExitPanelProvider implements PortalPanelProvider {

    static final int DISPLAY_ORDER = 11;

    @Override
    public String code() {
        return "exit";
    }

    @Override
    public PlatformModule module() {
        return PlatformModule.HRMS;
    }

    @Override
    public PanelDescriptor panel(UUID employeeId) {
        return new PanelDescriptor("exit", "Resignation", DISPLAY_ORDER, "/api/v1/me/exit", "hrms.exit.read_own");
    }
}
