package com.infinevo.hrms.portal;

import static org.assertj.core.api.Assertions.assertThat;

import com.infinevo.core.portal.PanelDescriptor;
import com.infinevo.shared.entitlement.PlatformModule;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** W-103.6: the Resignation tab on /me, after the final settlement, behind the employee's own read action. */
class ExitPanelProviderTest {

    @Test
    @DisplayName("code exit, label Resignation, order 11, the /me/exit endpoint and hrms.exit.read_own, under HRMS")
    void descriptor() {
        ExitPanelProvider provider = new ExitPanelProvider();
        assertThat(provider.code()).isEqualTo("exit");
        assertThat(provider.module()).isEqualTo(PlatformModule.HRMS);
        assertThat(provider.panel(UUID.randomUUID()))
                .isEqualTo(new PanelDescriptor("exit", "Resignation", 11, "/api/v1/me/exit", "hrms.exit.read_own"));
    }
}
