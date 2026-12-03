package com.infinevo.app.portal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.infinevo.core.onboarding.EmployeeOnboardingTaskRepository;
import com.infinevo.core.portal.DocumentPanelProvider;
import com.infinevo.core.portal.LeavePanelProvider;
import com.infinevo.core.portal.OnboardingPanelProvider;
import com.infinevo.core.portal.PanelDescriptor;
import com.infinevo.core.portal.PortalPanelProvider;
import com.infinevo.core.portal.ProfilePanelProvider;
import com.infinevo.hrms.performance.PerformanceReviewRepository;
import com.infinevo.hrms.portal.ExitPanelProvider;
import com.infinevo.hrms.portal.ReviewsPanelProvider;
import com.infinevo.hrms.portal.TimesheetPanelProvider;
import com.infinevo.payroll.portal.ClaimsPanelProvider;
import com.infinevo.payroll.portal.FbpPanelProvider;
import com.infinevo.payroll.portal.PayslipPanelProvider;
import com.infinevo.payroll.portal.SettlementPanelProvider;
import com.infinevo.payroll.portal.TaxDeclarationPanelProvider;
import com.infinevo.payroll.settlement.FnfSettlementRepository;
import com.infinevo.shared.tenant.TenantContext;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * D-87, BUG-D5-025: every portal panel carries its own display order, so the /me tab order is defined. Only {@code app}
 * sees the providers of all three modules, so the check lives here.
 */
class PortalPanelOrderTest {

    private static final List<PortalPanelProvider> PROVIDERS = List.of(
            new ProfilePanelProvider(),
            new LeavePanelProvider(),
            new DocumentPanelProvider(),
            new PayslipPanelProvider(),
            new TimesheetPanelProvider(),
            new TaxDeclarationPanelProvider(),
            new ClaimsPanelProvider(),
            new FbpPanelProvider(),
            new OnboardingPanelProvider(withTasks()),
            new SettlementPanelProvider(withSettlement()),
            new ExitPanelProvider(),
            new ReviewsPanelProvider(withReviews()));

    /** W-102: the onboarding panel shows only for an employee with tasks, so this one has some. */
    private static EmployeeOnboardingTaskRepository withTasks() {
        EmployeeOnboardingTaskRepository repo = mock(EmployeeOnboardingTaskRepository.class);
        when(repo.countByTenantIdAndEmployeeId(any(), any())).thenReturn(1L);
        return repo;
    }

    /** W-90.4: the settlement panel shows only for a leaver with an approved or paid settlement, so this one has one. */
    private static FnfSettlementRepository withSettlement() {
        FnfSettlementRepository repo = mock(FnfSettlementRepository.class);
        when(repo.existsByTenantIdAndEmployeeIdAndStatusIn(any(), any(), any())).thenReturn(true);
        return repo;
    }

    /** W-106.1: the reviews panel shows only for an employee with a review, so this one has one. */
    private static PerformanceReviewRepository withReviews() {
        PerformanceReviewRepository repo = mock(PerformanceReviewRepository.class);
        when(repo.existsByTenantIdAndEmployeeId(any(), any())).thenReturn(true);
        return repo;
    }

    private static List<PanelDescriptor> descriptors() {
        UUID employeeId = UUID.randomUUID();
        TenantContext.set(UUID.randomUUID());
        try {
            return PROVIDERS.stream().map(p -> p.panel(employeeId)).toList();
        } finally {
            TenantContext.clear();
        }
    }

    @Test
    @DisplayName("no two portal panels share a display order")
    void displayOrdersAreDistinct() {
        List<Integer> orders =
                descriptors().stream().map(PanelDescriptor::displayOrder).toList();
        assertThat(orders).doesNotHaveDuplicates();
    }

    @Test
    @DisplayName("tabs run profile, leave, documents, payslips, timesheet, tax declaration, claims, fbp, onboarding,"
            + " settlement, exit, reviews")
    void tabOrderIsTheAgreedOne() {
        List<String> codes = descriptors().stream()
                .sorted(Comparator.comparingInt(PanelDescriptor::displayOrder))
                .map(PanelDescriptor::code)
                .toList();
        assertThat(codes)
                .containsExactly(
                        "profile",
                        "leave",
                        "documents",
                        "payslips",
                        "timesheet",
                        "taxDeclaration",
                        "claims",
                        "fbp",
                        "onboarding",
                        "settlement",
                        "exit",
                        "reviews");
    }
}
