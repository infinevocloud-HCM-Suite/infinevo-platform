package com.infinevo.hrms.portal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.infinevo.core.portal.PanelDescriptor;
import com.infinevo.hrms.performance.PerformanceReviewRepository;
import com.infinevo.shared.entitlement.PlatformModule;
import com.infinevo.shared.tenant.TenantContext;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** W-106.1 §4 and §7: the Reviews tab's code, order, endpoint and action, and when it shows. */
class ReviewsPanelProviderTest {

    private final UUID tenant = UUID.randomUUID();
    private final UUID employee = UUID.randomUUID();
    private final PerformanceReviewRepository reviews = mock(PerformanceReviewRepository.class);
    private final ReviewsPanelProvider provider = new ReviewsPanelProvider(reviews);

    @AfterEach
    void clear() {
        TenantContext.clear();
    }

    @Test
    @DisplayName("An employee with a review gets the Reviews tab: code, title, order, endpoint and action")
    void panelForAnEmployeeWithAReview() {
        TenantContext.set(tenant);
        when(reviews.existsByTenantIdAndEmployeeId(tenant, employee)).thenReturn(true);

        PanelDescriptor panel = provider.panel(employee);

        assertThat(provider.code()).isEqualTo("reviews");
        assertThat(provider.module()).isEqualTo(PlatformModule.HRMS);
        assertThat(panel.code()).isEqualTo("reviews");
        assertThat(panel.title()).isEqualTo("Reviews");
        assertThat(panel.displayOrder()).isEqualTo(12);
        assertThat(panel.endpoint()).isEqualTo("/api/v1/performance/reviews/my");
        assertThat(panel.requiredAction()).isEqualTo("hrms.performance.read_own");
    }

    @Test
    @DisplayName("No review, no tenant or no employee: no tab")
    void noPanelWithoutAReview() {
        TenantContext.set(tenant);
        assertThat(provider.panel(employee)).isNull();
        assertThat(provider.panel(null)).isNull();
        TenantContext.clear();
        assertThat(provider.panel(employee)).isNull();
    }
}
