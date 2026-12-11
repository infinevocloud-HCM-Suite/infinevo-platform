package com.infinevo.core.approval;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.infinevo.core.employee.EmployeeService;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class ApprovalEmailActionServiceTest {

    private static final String TEST_SECRET = "test-secret-key-at-least-24-characters-long";
    private static final String BASE_URL = "https://app.example.com/approvals/email-action";

    private ApprovalEmailActionTokenRepository tokenRepository;
    private ApprovalStepRepository stepRepository;
    private ApprovalInstanceRepository instanceRepository;
    private ApprovalDefinitionRepository definitionRepository;
    private ApprovalService approvalService;
    private EmployeeService employeeService;
    private ApprovalSubjectDetailsProvider leaveDetailsProvider;
    private Clock clock;
    private ApprovalEmailActionService service;

    private final UUID tenantId = UUID.randomUUID();
    private final UUID instanceId = UUID.randomUUID();
    private final UUID stepId = UUID.randomUUID();
    private final UUID approverId = UUID.randomUUID();
    private final UUID leaveId = UUID.randomUUID();
    private final Instant now = Instant.parse("2026-12-11T06:00:00Z");

    @BeforeEach
    void setUp() {
        tokenRepository = mock(ApprovalEmailActionTokenRepository.class);
        stepRepository = mock(ApprovalStepRepository.class);
        instanceRepository = mock(ApprovalInstanceRepository.class);
        definitionRepository = mock(ApprovalDefinitionRepository.class);
        approvalService = mock(ApprovalService.class);
        employeeService = mock(EmployeeService.class);
        leaveDetailsProvider = mock(ApprovalSubjectDetailsProvider.class);
        when(leaveDetailsProvider.flowType()).thenReturn(ApprovalFlowType.LEAVE);
        clock = Clock.fixed(now, ZoneOffset.UTC);

        service = new ApprovalEmailActionService(
                tokenRepository,
                stepRepository,
                instanceRepository,
                definitionRepository,
                approvalService,
                employeeService,
                null,
                List.of(leaveDetailsProvider),
                TEST_SECRET,
                BASE_URL,
                clock);
    }

    @Test
    @DisplayName("issues signed approve & reject links, previews leave details, and confirms approval")
    void issuePreviewAndConfirmApprove() {
        ApprovalStep step = new ApprovalStep(tenantId, instanceId, 0, null, ApproverKind.REPORTING_MANAGER, approverId);
        step.setId(stepId);

        ApprovalInstance instance = new ApprovalInstance(
                tenantId,
                ApprovalFlowType.LEAVE,
                UUID.randomUUID(),
                new SubjectRef("leave_request", leaveId),
                UUID.randomUUID());
        instance.setStatus(InstanceStatus.PENDING);

        when(leaveDetailsProvider.details(tenantId, leaveId))
                .thenReturn(Optional.of(new ApprovalSubjectDetails(
                        "Rahul Sharma",
                        "Casual Leave",
                        "15 Dec 2026",
                        "17 Dec 2026",
                        "3 working days",
                        "Family event")));

        AtomicReference<ApprovalEmailActionToken> approveEntityRef = new AtomicReference<>();
        when(tokenRepository.save(any())).thenAnswer(inv -> {
            ApprovalEmailActionToken t = inv.getArgument(0);
            if (t.getAction() == ApprovalEmailActionType.APPROVE) {
                approveEntityRef.set(t);
            }
            return t;
        });

        ApprovalEmailActionService.EmailActionLinks links =
                service.issueLinksForStep(tenantId, step, Duration.ofHours(48));

        assertThat(links.approveUrl()).startsWith(BASE_URL + "?token=");
        assertThat(links.rejectUrl()).startsWith(BASE_URL + "?token=");

        String rawApproveToken = links.approveUrl().substring((BASE_URL + "?token=").length());
        ApprovalEmailActionToken storedApprove = approveEntityRef.get();
        assertThat(storedApprove.getTokenHash()).hasSize(64).doesNotContain(rawApproveToken);

        when(tokenRepository.findByTenantIdAndTokenHash(eq(tenantId), eq(storedApprove.getTokenHash())))
                .thenReturn(Optional.of(storedApprove));
        when(stepRepository.findByTenantIdAndId(tenantId, stepId)).thenReturn(Optional.of(step));
        when(stepRepository.findAllForUpdate(tenantId, List.of(stepId))).thenReturn(List.of(step));
        when(instanceRepository.findByTenantIdAndId(tenantId, instanceId)).thenReturn(Optional.of(instance));

        ApprovalEmailActionService.EmailActionPreviewResponse preview = service.preview(rawApproveToken);
        assertThat(preview.status()).isEqualTo("READY");
        assertThat(preview.action()).isEqualTo("APPROVE");
        assertThat(preview.requesterName()).isEqualTo("Rahul Sharma");
        assertThat(preview.subjectTypeLabel()).isEqualTo("Casual Leave");

        when(approvalService.decideViaEmailToken(
                        eq(tenantId), eq(stepId), eq(approverId), eq(ApprovalDecision.APPROVED), any()))
                .thenReturn(InstanceStatus.PENDING);

        ApprovalEmailActionService.EmailActionConfirmResponse confirmed =
                service.confirm(rawApproveToken, "Looks good");

        assertThat(confirmed.status()).isEqualTo("COMPLETED");
        assertThat(confirmed.decision()).isEqualTo("APPROVED");
        assertThat(confirmed.message()).contains("Moved to the next approver");
        verify(tokenRepository).invalidateOpenTokensForStep(tenantId, stepId, now);
    }

    @Test
    @DisplayName("reject via email requires a non-blank reason")
    void rejectRequiresReason() {
        ApprovalStep step = new ApprovalStep(tenantId, instanceId, 0, null, ApproverKind.REPORTING_MANAGER, approverId);
        step.setId(stepId);

        when(tokenRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));
        ApprovalEmailActionService.EmailActionLinks links =
                service.issueLinksForStep(tenantId, step, Duration.ofHours(48));
        String rawRejectToken = links.rejectUrl().substring((BASE_URL + "?token=").length());

        assertThatThrownBy(() -> service.confirm(rawRejectToken, "   "))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("reason");

        verify(approvalService, never()).decideViaEmailToken(any(), any(), any(), any(), any());
    }

    @Test
    @DisplayName("preview marks escalated step as ESCALATED and refuses confirmation")
    void escalatedStepRefusesEmailAction() {
        ApprovalStep step = new ApprovalStep(tenantId, instanceId, 0, null, ApproverKind.REPORTING_MANAGER, approverId);
        step.setId(stepId);

        ApprovalInstance instance = new ApprovalInstance(
                tenantId,
                ApprovalFlowType.LEAVE,
                UUID.randomUUID(),
                new SubjectRef("leave_request", leaveId),
                UUID.randomUUID());
        instance.setStatus(InstanceStatus.PENDING);

        AtomicReference<ApprovalEmailActionToken> approveEntityRef = new AtomicReference<>();
        when(tokenRepository.save(any())).thenAnswer(inv -> {
            ApprovalEmailActionToken t = inv.getArgument(0);
            if (t.getAction() == ApprovalEmailActionType.APPROVE) {
                approveEntityRef.set(t);
            }
            return t;
        });

        ApprovalEmailActionService.EmailActionLinks links =
                service.issueLinksForStep(tenantId, step, Duration.ofHours(48));
        String rawApproveToken = links.approveUrl().substring((BASE_URL + "?token=").length());

        // Step was escalated to another assignee
        step.setEscalatedFromEmployeeId(approverId);
        step.setDecision(ApprovalDecision.APPROVED);
        step.setComment("Escalated to next approver");

        when(tokenRepository.findByTenantIdAndTokenHash(
                        eq(tenantId), eq(approveEntityRef.get().getTokenHash())))
                .thenReturn(Optional.of(approveEntityRef.get()));
        when(stepRepository.findByTenantIdAndId(tenantId, stepId)).thenReturn(Optional.of(step));
        when(stepRepository.findAllForUpdate(tenantId, List.of(stepId))).thenReturn(List.of(step));
        when(instanceRepository.findByTenantIdAndId(tenantId, instanceId)).thenReturn(Optional.of(instance));

        ApprovalEmailActionService.EmailActionPreviewResponse preview = service.preview(rawApproveToken);
        assertThat(preview.status()).isEqualTo("ESCALATED");

        assertThatThrownBy(() -> service.confirm(rawApproveToken, ""))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("escalated");
    }

    @Test
    @DisplayName("tampered or expired tokens are rejected")
    void tamperedTokenRejected() {
        ApprovalStep step = new ApprovalStep(tenantId, instanceId, 0, null, ApproverKind.REPORTING_MANAGER, approverId);
        step.setId(stepId);

        when(tokenRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));
        ApprovalEmailActionService.EmailActionLinks links =
                service.issueLinksForStep(tenantId, step, Duration.ofHours(48));
        String rawApproveToken = links.approveUrl().substring((BASE_URL + "?token=").length());
        String tampered = rawApproveToken.substring(0, rawApproveToken.length() - 2) + "XX";

        assertThatThrownBy(() -> service.preview(tampered))
                .isInstanceOf(ApprovalEmailActionService.InvalidEmailActionTokenException.class);
        assertThatThrownBy(() -> service.preview("not.a.valid.token"))
                .isInstanceOf(ApprovalEmailActionService.InvalidEmailActionTokenException.class);
    }
}
