package com.infinevo.hrms.portal;

import com.infinevo.core.portal.PanelDescriptor;
import com.infinevo.core.portal.PortalPanelProvider;
import com.infinevo.hrms.performance.PerformanceReviewRepository;
import com.infinevo.shared.entitlement.PlatformModule;
import com.infinevo.shared.tenant.TenantContext;
import java.util.Objects;
import java.util.UUID;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * The "Reviews" tab on {@code /me} (W-106.1 §4): the employee's performance reviews, behind
 * {@code hrms.performance.read_own}. Without it the tab never shows: the portal draws only the panels the server
 * returns. It shows once the employee has a review, so a tenant that runs no review cycle shows no empty tab.
 */
@Component
public class ReviewsPanelProvider implements PortalPanelProvider {

    /** After the Resignation tab (11); 10 is the Final settlement tab. */
    static final int DISPLAY_ORDER = 12;

    private final PerformanceReviewRepository reviews;

    public ReviewsPanelProvider(PerformanceReviewRepository reviews) {
        this.reviews = Objects.requireNonNull(reviews, "reviews must not be null");
    }

    @Override
    public String code() {
        return "reviews";
    }

    @Override
    public PlatformModule module() {
        return PlatformModule.HRMS;
    }

    /** Reads the database, so it needs the transaction the tenant binding lives in. */
    @Override
    @Transactional(readOnly = true)
    public PanelDescriptor panel(UUID employeeId) {
        if (employeeId == null) {
            return null;
        }
        UUID tenantId = TenantContext.current().orElse(null);
        if (tenantId == null || !reviews.existsByTenantIdAndEmployeeId(tenantId, employeeId)) {
            return null;
        }
        return new PanelDescriptor(
                "reviews", "Reviews", DISPLAY_ORDER, "/api/v1/performance/reviews/my", "hrms.performance.read_own");
    }
}
