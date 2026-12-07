package com.infinevo.core.approval;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.infinevo.core.employee.EmployeeResponse;
import com.infinevo.core.employee.EmployeeService;
import com.infinevo.shared.tenant.TenantContext;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;

/**
 * The inbox titles a request from the module that owns it: a timesheet row showed its project's id, and now shows the
 * title the timesheet module gives. Without a title, the old one stays.
 */
class ApprovalInboxSummaryTest {

    private final UUID tenantId = UUID.randomUUID();
    private final UUID approver = UUID.randomUUID();
    private final UUID projectId = UUID.randomUUID();
    private final UUID entryId = UUID.randomUUID();
    private final UUID instanceId = UUID.randomUUID();

    private ApprovalService service;
    private ApprovalInstanceRepository instanceRepository;
    private ApprovalStepRepository stepRepository;
    private ApprovalInstance instance;
    private ApprovalStep step;

    @BeforeEach
    void setUp() {
        TenantContext.set(tenantId);
        instanceRepository = mock(ApprovalInstanceRepository.class);
        stepRepository = mock(ApprovalStepRepository.class);
        EmployeeService employeeService = mock(EmployeeService.class);
        service = new ApprovalService(
                mock(ApprovalDefinitionRepository.class),
                instanceRepository,
                stepRepository,
                mock(CoreApproverResolver.class),
                employeeService,
                mock(OutcomeDispatcher.class));

        instance = new ApprovalInstance(
                tenantId,
                ApprovalFlowType.TIMESHEET,
                UUID.randomUUID(),
                new SubjectRef("hrms.timesheet_project_entry", entryId),
                UUID.randomUUID());
        instance.setId(instanceId);
        step = new ApprovalStep(tenantId, instanceId, 0, projectId.toString(), ApproverKind.PROJECT_MANAGER, approver);
        step.setId(UUID.randomUUID());

        EmployeeResponse me = mock(EmployeeResponse.class);
        when(me.id()).thenReturn(approver);
        when(employeeService.currentEmployee()).thenReturn(Optional.of(me));
        when(employeeService.displayNames(anyCollection())).thenReturn(Map.of());
        when(stepRepository.findByTenantIdAndAssigneeEmployeeIdAndDecisionIsNullOrderByCreatedAtAsc(
                        eq(tenantId), eq(approver), any()))
                .thenReturn(new PageImpl<>(List.of(step)));
        when(instanceRepository.findAllById(anyCollection())).thenReturn(List.of(instance));
    }

    @AfterEach
    void tearDown() {
        TenantContext.clear();
    }

    private static ApprovalSummaryProvider provider(Map<UUID, String> titles) {
        return new ApprovalSummaryProvider() {
            @Override
            public ApprovalFlowType flowType() {
                return ApprovalFlowType.TIMESHEET;
            }

            @Override
            public Map<UUID, String> summaries(UUID tenant, Collection<UUID> subjectIds) {
                return titles;
            }
        };
    }

    @Test
    @DisplayName("a timesheet row is titled by the timesheet module, not by its project id")
    void titledByProvider() {
        service.setSummaryProviders(List.of(provider(Map.of(entryId, "Project Alpha · week of 30 Nov 2026"))));

        ApprovalStepResponse row =
                service.getPendingSteps(PageRequest.of(0, 15)).getContent().get(0);

        assertThat(row.summary()).isEqualTo("Project Alpha · week of 30 Nov 2026");
        assertThat(row.itemRef()).isEqualTo(projectId.toString());
    }

    @Test
    @DisplayName("with no title given, or a provider that fails, the row keeps its old title")
    void fallsBack() {
        service.setSummaryProviders(List.of(provider(Map.of())));
        assertThat(service.getPendingSteps(PageRequest.of(0, 15))
                        .getContent()
                        .get(0)
                        .summary())
                .isEqualTo(projectId.toString());

        service.setSummaryProviders(List.of(new ApprovalSummaryProvider() {
            @Override
            public ApprovalFlowType flowType() {
                return ApprovalFlowType.TIMESHEET;
            }

            @Override
            public Map<UUID, String> summaries(UUID tenant, Collection<UUID> subjectIds) {
                throw new IllegalStateException("boom");
            }
        }));
        assertThat(service.getPendingSteps(PageRequest.of(0, 15))
                        .getContent()
                        .get(0)
                        .summary())
                .isEqualTo(projectId.toString());
    }

    @Test
    @DisplayName("the detail page and its steps carry the same title")
    void detailTitled() {
        service.setSummaryProviders(List.of(provider(Map.of(entryId, "Project Alpha · week of 30 Nov 2026"))));
        when(instanceRepository.findByTenantIdAndId(tenantId, instanceId)).thenReturn(Optional.of(instance));
        when(stepRepository.findByTenantIdAndInstanceIdOrderByStepIndexAsc(tenantId, instanceId))
                .thenReturn(List.of(step));

        ApprovalInstanceDetailResponse detail = service.getInstance(instanceId);

        assertThat(detail.summary()).isEqualTo("Project Alpha · week of 30 Nov 2026");
        assertThat(detail.steps().get(0).summary()).isEqualTo("Project Alpha · week of 30 Nov 2026");
    }
}
