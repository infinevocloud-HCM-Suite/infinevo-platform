package com.infinevo.core.approval;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.infinevo.core.authz.AuthzTestSchema;
import com.infinevo.core.authz.RoleCreateRequest;
import com.infinevo.core.authz.RoleService;
import com.infinevo.core.employee.EmployeeService;
import com.infinevo.core.guard.PermissionGuardTestApp;
import com.infinevo.shared.tenant.TenantContext;
import com.infinevo.shared.test.AbstractIntegrationTest;
import com.infinevo.shared.test.PostgresTestContainerInitializer;
import com.infinevo.shared.test.RedisTestContainerInitializer;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * W-126.5 — Role approval steps go to every holder of the role.
 */
@SpringBootTest(classes = PermissionGuardTestApp.class)
@AutoConfigureMockMvc
@ContextConfiguration(
        initializers = {
            PostgresTestContainerInitializer.class,
            AuthzTestSchema.Initializer.class,
            RedisTestContainerInitializer.class
        })
class ApprovalServiceRoleQueueIT extends AbstractIntegrationTest {

    @Autowired
    private MockMvc mvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private ApprovalDefinitionService definitionService;

    @Autowired
    private ApprovalService approvalService;

    @Autowired
    private ApprovalStepRepository stepRepository;

    @Autowired
    private RoleService roleService;

    @Autowired
    private EmployeeService employeeService;

    @Autowired
    private PlatformTransactionManager txManager;

    private TransactionTemplate tx;

    private UUID tenantId;
    private UUID seniorHrRoleId;
    private UUID holderASub;
    private UUID holderBSub;
    private UUID holderCSub;
    private UUID holderAEmployeeId;
    private UUID holderBEmployeeId;
    private UUID holderCEmployeeId;

    @BeforeEach
    void setUp() throws Exception {
        tx = new TransactionTemplate(txManager);
        tenantId = AuthzTestSchema.insertTenant("RoleQueue " + UUID.randomUUID());
        TenantContext.set(tenantId);

        seniorHrRoleId = roleService
                .create(new RoleCreateRequest("senior-hr", "Senior HR", List.of()))
                .id();

        UUID hrRoleId = AuthzTestSchema.roleId(tenantId, "hr");

        holderASub = UUID.randomUUID();
        UUID acctA = AuthzTestSchema.insertMember(tenantId, holderASub, "holdera@rolequeue.test");
        AuthzTestSchema.grant(tenantId, acctA, seniorHrRoleId);
        AuthzTestSchema.grant(tenantId, acctA, hrRoleId);
        holderAEmployeeId = AuthzTestSchema.insertEmployee(tenantId, "RQ-101", "Holder A");
        employeeService.linkLogin(holderAEmployeeId, acctA);

        holderBSub = UUID.randomUUID();
        UUID acctB = AuthzTestSchema.insertMember(tenantId, holderBSub, "holderb@rolequeue.test");
        AuthzTestSchema.grant(tenantId, acctB, seniorHrRoleId);
        AuthzTestSchema.grant(tenantId, acctB, hrRoleId);
        holderBEmployeeId = AuthzTestSchema.insertEmployee(tenantId, "RQ-102", "Holder B");
        employeeService.linkLogin(holderBEmployeeId, acctB);

        holderCSub = UUID.randomUUID();
        UUID acctC = AuthzTestSchema.insertMember(tenantId, holderCSub, "holderc@rolequeue.test");
        AuthzTestSchema.grant(tenantId, acctC, seniorHrRoleId);
        AuthzTestSchema.grant(tenantId, acctC, hrRoleId);
        holderCEmployeeId = AuthzTestSchema.insertEmployee(tenantId, "RQ-103", "Holder C");
        employeeService.linkLogin(holderCEmployeeId, acctC);

        definitionService.saveDefinition(
                tenantId,
                ApprovalFlowType.REGULARIZATION,
                new ApprovalDefinitionRequest(
                        StepOrdering.SEQUENTIAL,
                        CommentScope.PER_STEP,
                        LocalDate.of(2024, 1, 1),
                        List.of(new ApprovalStepDefinition(ApproverKind.ROLE, "senior-hr", 3, false))));
    }

    @AfterEach
    void tearDown() throws Exception {
        TenantContext.clear();
        ApprovalTestSchema.clearDefinitions();
    }

    @Test
    @DisplayName("ROLE step appears in all holders' inboxes, first decide claims it, second gets 409 ALREADY_DECIDED")
    void roleStepGoesToEveryHolderAndFirstDecideWins() throws Exception {
        UUID requesterEmployeeId = AuthzTestSchema.insertEmployee(tenantId, "RQ-100", "Requester");
        UUID instanceId = approvalService.start(
                ApprovalFlowType.REGULARIZATION,
                new SubjectRef("core.attendance_regularization", UUID.randomUUID()),
                requesterEmployeeId);

        List<ApprovalStep> steps = tx.execute(
                status -> stepRepository.findByTenantIdAndInstanceIdOrderByStepIndexAsc(tenantId, instanceId));
        assertThat(steps).hasSize(1);
        ApprovalStep step = steps.get(0);
        assertThat(step.getAssigneeEmployeeId()).isNull();
        assertThat(step.getAssigneeRoleId()).isEqualTo(seniorHrRoleId);

        // Appears in all 3 holders' inboxes with assigneeRoleName = Senior HR
        for (UUID sub : List.of(holderASub, holderBSub, holderCSub)) {
            mvc.perform(get("/api/v1/approvals/pending")
                            .with(jwt().jwt(b -> b.subject(sub.toString()).claim("tenant_id", tenantId.toString()))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.content[?(@.id == '" + step.getId() + "')].assigneeRoleName")
                            .value("Senior HR"));
        }

        // Holder A approves -> claimed and decided
        ApprovalDecideRequest approve = new ApprovalDecideRequest(ApprovalDecision.APPROVED, "Looks good");
        mvc.perform(post("/api/v1/approvals/steps/" + step.getId() + "/decide")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(approve))
                        .with(jwt().jwt(b -> b.subject(holderASub.toString()).claim("tenant_id", tenantId.toString()))))
                .andExpect(status().isOk());

        // B and C no longer see it in their inbox
        for (UUID sub : List.of(holderBSub, holderCSub)) {
            mvc.perform(get("/api/v1/approvals/pending")
                            .with(jwt().jwt(b -> b.subject(sub.toString()).claim("tenant_id", tenantId.toString()))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.content[?(@.id == '" + step.getId() + "')]")
                            .isEmpty());
        }

        // B's decide returns 409 ALREADY_DECIDED
        mvc.perform(post("/api/v1/approvals/steps/" + step.getId() + "/decide")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(approve))
                        .with(jwt().jwt(b -> b.subject(holderBSub.toString()).claim("tenant_id", tenantId.toString()))))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ALREADY_DECIDED"));

        // History shows decided by Holder A on behalf of role Senior HR
        mvc.perform(get("/api/v1/approvals/" + instanceId + "/history")
                        .with(jwt().jwt(b -> b.subject(holderASub.toString()).claim("tenant_id", tenantId.toString()))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.steps[0].assigneeEmployeeId").value(holderAEmployeeId.toString()))
                .andExpect(jsonPath("$.steps[0].assigneeRoleName").value("Senior HR"))
                .andExpect(jsonPath("$.steps[0].decidedOnBehalfOfRole").value(true));
    }

    @Test
    @DisplayName("Self-approval guard: requester holding the role does not see their own request and gets 403")
    void requesterHoldingRoleCannotSeeOrDecideOwnRequest() throws Exception {
        UUID instanceId = approvalService.start(
                ApprovalFlowType.REGULARIZATION,
                new SubjectRef("core.attendance_regularization", UUID.randomUUID()),
                holderAEmployeeId);

        List<ApprovalStep> steps = tx.execute(
                status -> stepRepository.findByTenantIdAndInstanceIdOrderByStepIndexAsc(tenantId, instanceId));
        UUID stepId = steps.get(0).getId();

        // Holder A (who is the requester) does NOT see it in inbox
        mvc.perform(get("/api/v1/approvals/pending")
                        .with(jwt().jwt(b -> b.subject(holderASub.toString()).claim("tenant_id", tenantId.toString()))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content[?(@.id == '" + stepId + "')]").isEmpty());

        // Holder A gets 403 if trying to decide it directly
        ApprovalDecideRequest approve = new ApprovalDecideRequest(ApprovalDecision.APPROVED, "Self");
        mvc.perform(post("/api/v1/approvals/steps/" + stepId + "/decide")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(approve))
                        .with(jwt().jwt(b -> b.subject(holderASub.toString()).claim("tenant_id", tenantId.toString()))))
                .andExpect(status().isForbidden());

        // Holder B DOES see it in inbox
        mvc.perform(get("/api/v1/approvals/pending")
                        .with(jwt().jwt(b -> b.subject(holderBSub.toString()).claim("tenant_id", tenantId.toString()))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content[?(@.id == '" + stepId + "')].assigneeRoleName")
                        .value("Senior HR"));
    }

    @Test
    @DisplayName("Pre-V315 style step with assigneeEmployeeId set and assigneeRoleId null behaves as before")
    void legacyEmployeeAssignedRoleStepBehavesAsBefore() throws Exception {
        UUID requesterEmployeeId = AuthzTestSchema.insertEmployee(tenantId, "RQ-104", "Legacy Requester");
        UUID instanceId = approvalService.start(
                ApprovalFlowType.REGULARIZATION,
                new SubjectRef("core.attendance_regularization", UUID.randomUUID()),
                requesterEmployeeId);

        UUID stepId = tx.execute(status -> {
            ApprovalStep step = stepRepository
                    .findByTenantIdAndInstanceIdOrderByStepIndexAsc(tenantId, instanceId)
                    .get(0);
            step.setAssigneeRoleId(null);
            step.setAssigneeEmployeeId(holderCEmployeeId);
            return stepRepository.save(step).getId();
        });

        // Holder B does NOT see it, Holder C DOES see it
        mvc.perform(get("/api/v1/approvals/pending")
                        .with(jwt().jwt(b -> b.subject(holderBSub.toString()).claim("tenant_id", tenantId.toString()))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content[?(@.id == '" + stepId + "')]").isEmpty());

        mvc.perform(get("/api/v1/approvals/pending")
                        .with(jwt().jwt(b -> b.subject(holderCSub.toString()).claim("tenant_id", tenantId.toString()))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content[?(@.id == '" + stepId + "')]").isNotEmpty());
    }
}
