package com.infinevo.hrms.exit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.infinevo.core.approval.ApprovalDecision;
import com.infinevo.core.approval.ApprovalStep;
import com.infinevo.core.employee.EmploymentStatus;
import com.infinevo.core.exit.FinalSettlementFacts;
import com.infinevo.core.notification.NotificationEvent;
import com.infinevo.hrms.attendance.HrmsAttendanceTestSchema;
import com.infinevo.hrms.project.HrmsTestApp;
import com.infinevo.shared.entitlement.PlatformModule;
import java.time.LocalDate;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * W-103.1 against the real database and the real approval engine: resign, agree, confirm, withdraw and cancel, every
 * refused move, who may see what, and tenant isolation through the API.
 */
class ExitProcessIT extends ExitItSupport {

    @Test
    @DisplayName("Resign with the suggested day: SUBMITTED, one EXIT step to the manager, and the manager is told")
    void resignGoesToTheManager() throws Exception {
        actAs(leaverId);
        mvc.perform(authed(get(ME), leaverSub))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.exit").doesNotExist())
                .andExpect(jsonPath("$.suggestedLastWorkingDay").value(SUGGESTED.toString()))
                .andExpect(jsonPath("$.noticePeriodDays").value(NOTICE_DAYS))
                .andExpect(jsonPath("$.canResign").value(true));

        JsonNode exit = resign(null);

        assertThat(exit.get("status").asText()).isEqualTo("SUBMITTED");
        assertThat(exit.get("reason").asText()).isEqualTo("RESIGNATION");
        assertThat(exit.get("source").asText()).isEqualTo("EMPLOYEE");
        assertThat(exit.get("noticeDate").asText()).isEqualTo(TODAY.toString());
        assertThat(exit.get("lastWorkingDay").asText()).isEqualTo(SUGGESTED.toString());
        assertThat(exit.get("noticeShortfallDays").asInt()).isZero();
        assertThat(exit.get("canWithdraw").asBoolean()).isTrue();
        // The leaver's own view carries no approval id; read it from the row.
        UUID exitId = UUID.fromString(exit.get("id").asText());
        UUID instanceId =
                UUID.fromString(text("SELECT approval_instance_id FROM hrms.employee_exit WHERE id = ?", exitId));
        List<ApprovalStep> found = stepsOf(instanceId);
        assertThat(found).hasSize(1);
        assertThat(found.get(0).getAssigneeEmployeeId()).isEqualTo(managerId);
        assertThat(text("SELECT flow_type FROM core.approval_instance WHERE id = ?", instanceId))
                .isEqualTo("EXIT");
        verify(notificationService)
                .compose(eq(NotificationEvent.APPROVAL_PENDING), eq(managerId), argThat(data -> String.valueOf(
                                data.get("request_title"))
                        .startsWith("Resignation of ")));
    }

    @Test
    @DisplayName("Agree on the exit page with a new day, then HR confirms: CONFIRMED, step APPROVED, employee told")
    void agreeThenConfirm() throws Exception {
        UUID exitId = UUID.fromString(resign(null).get("id").asText());
        LocalDate agreed = SUGGESTED.plusDays(5);

        actAs(managerId);
        mvc.perform(authed(post(EXITS + "/" + exitId + "/agree"), managerSub)
                        .content("{\"lastWorkingDay\":\"" + agreed + "\",\"note\":\"Finish the release first\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("WAITING_HR"))
                .andExpect(jsonPath("$.managerDecision").value("AGREED"))
                .andExpect(jsonPath("$.lastWorkingDay").value(agreed.toString()))
                .andExpect(jsonPath("$.requestedLastWorkingDay").value(SUGGESTED.toString()));
        UUID instanceId =
                UUID.fromString(text("SELECT approval_instance_id FROM hrms.employee_exit WHERE id = ?", exitId));
        assertThat(stepsOf(instanceId).get(0).getDecision()).isEqualTo(ApprovalDecision.APPROVED);
        assertThat(instanceStatus(instanceId)).isEqualTo("APPROVED");
        verify(notificationService)
                .compose(eq(NotificationEvent.APPROVAL_PENDING), eq(hrEmployeeId), argThat(data -> String.valueOf(
                                data.get("request_title"))
                        .startsWith("Confirm the exit of ")));

        mvc.perform(authed(post(EXITS + "/" + exitId + "/confirm"), hrSub).content("{\"note\":\"Ok\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CONFIRMED"))
                .andExpect(jsonPath("$.lastWorkingDay").value(agreed.toString()))
                .andExpect(jsonPath("$.clearanceTotal").value(6))
                .andExpect(jsonPath("$.canMarkAsLeft").value(false))
                .andExpect(jsonPath("$.markAsLeftFrom").value(agreed.plusDays(1).toString()));
        verify(notificationService).compose(eq(NotificationEvent.APPROVAL_DECIDED), eq(leaverId), anyMap());

        // The leaver can no longer withdraw (P1), and HR cannot confirm twice.
        actAs(leaverId);
        mvc.perform(authed(post(ME + "/withdraw"), leaverSub)).andExpect(status().isConflict());
        mvc.perform(authed(post(EXITS + "/" + exitId + "/confirm"), hrSub).content("{}"))
                .andExpect(status().isConflict());
    }

    @Test
    @DisplayName("Reject in the inbox records 'does not agree' and the exit still goes to HR (P3)")
    void inboxRejectMovesToHr() throws Exception {
        UUID exitId = UUID.fromString(resign(null).get("id").asText());
        UUID instanceId =
                UUID.fromString(text("SELECT approval_instance_id FROM hrms.employee_exit WHERE id = ?", exitId));
        UUID stepId = stepsOf(instanceId).get(0).getId();

        actAs(managerId);
        mvc.perform(authed(post("/api/v1/approvals/steps/" + stepId + "/decide"), managerSub)
                        .content("{\"decision\":\"REJECTED\",\"comment\":\"Too short a handover\"}"))
                .andExpect(status().isOk());

        assertThat(exitStatus(exitId)).isEqualTo("WAITING_HR");
        assertThat(text("SELECT manager_decision FROM hrms.employee_exit WHERE id = ?", exitId))
                .isEqualTo("DISAGREED");
        assertThat(text("SELECT manager_note FROM hrms.employee_exit WHERE id = ?", exitId))
                .isEqualTo("Too short a handover");
        verify(notificationService).compose(eq(NotificationEvent.APPROVAL_PENDING), eq(hrEmployeeId), anyMap());
    }

    @Test
    @DisplayName("Approve in the inbox agrees with the day as it stands")
    void inboxApproveAgrees() throws Exception {
        UUID exitId = UUID.fromString(resign(null).get("id").asText());
        UUID instanceId =
                UUID.fromString(text("SELECT approval_instance_id FROM hrms.employee_exit WHERE id = ?", exitId));
        UUID stepId = stepsOf(instanceId).get(0).getId();

        actAs(managerId);
        mvc.perform(authed(post("/api/v1/approvals/steps/" + stepId + "/decide"), managerSub)
                        .content("{\"decision\":\"APPROVED\"}"))
                .andExpect(status().isOk());

        assertThat(exitStatus(exitId)).isEqualTo("WAITING_HR");
        assertThat(text("SELECT manager_decision FROM hrms.employee_exit WHERE id = ?", exitId))
                .isEqualTo("AGREED");
        assertThat(text("SELECT last_working_day FROM hrms.employee_exit WHERE id = ?", exitId))
                .isEqualTo(SUGGESTED.toString());
    }

    @Test
    @DisplayName("With no manager on the day the resignation goes straight to HR, with no approval started")
    void noManagerGoesToHr() throws Exception {
        org.mockito.Mockito.reset(reportingLineService);

        JsonNode exit = resign(SUGGESTED);

        assertThat(exit.get("status").asText()).isEqualTo("WAITING_HR");
        UUID exitId = UUID.fromString(exit.get("id").asText());
        assertThat(text("SELECT approval_instance_id FROM hrms.employee_exit WHERE id = ?", exitId))
                .isNull();
        verify(notificationService).compose(eq(NotificationEvent.APPROVAL_PENDING), eq(hrEmployeeId), anyMap());
    }

    @Test
    @DisplayName("HR confirms over a manager who has not answered: the step closes 'Confirmed by HR' (P2)")
    void hrConfirmsOverPendingManager() throws Exception {
        UUID exitId = UUID.fromString(resign(null).get("id").asText());
        UUID instanceId =
                UUID.fromString(text("SELECT approval_instance_id FROM hrms.employee_exit WHERE id = ?", exitId));

        JsonNode confirmed = confirm(exitId);

        assertThat(confirmed.get("status").asText()).isEqualTo("CONFIRMED");
        assertThat(confirmed.get("managerDecision").isNull()).isTrue();
        ApprovalStep step = stepsOf(instanceId).get(0);
        assertThat(step.getComment()).isEqualTo("Confirmed by HR");
        assertThat(instanceStatus(instanceId)).isEqualTo("REJECTED");
        // The manager can no longer agree.
        actAs(managerId);
        mvc.perform(authed(post(EXITS + "/" + exitId + "/agree"), managerSub).content("{}"))
                .andExpect(status().isConflict());
    }

    @Test
    @DisplayName("Withdraw cancels the approval, so it leaves the manager's inbox; then the employee may resign again")
    void withdrawCancelsTheApproval() throws Exception {
        UUID exitId = UUID.fromString(resign(null).get("id").asText());
        UUID instanceId =
                UUID.fromString(text("SELECT approval_instance_id FROM hrms.employee_exit WHERE id = ?", exitId));

        actAs(leaverId);
        mvc.perform(authed(post(ME + "/withdraw"), leaverSub))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("WITHDRAWN"));

        assertThat(instanceStatus(instanceId)).isEqualTo("REJECTED");
        assertThat(stepsOf(instanceId).get(0).getComment()).isEqualTo("Withdrawn by the employee");
        mvc.perform(authed(get(ME), leaverSub))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.exit").doesNotExist())
                .andExpect(jsonPath("$.canResign").value(true));
        resign(SUGGESTED);
    }

    @Test
    @DisplayName("A second live exit is refused with 409, for the employee and for HR")
    void secondLiveExitRefused() throws Exception {
        resign(null);

        actAs(leaverId);
        mvc.perform(authed(post(ME), leaverSub).content("{}")).andExpect(status().isConflict());
        mvc.perform(authed(post(EXITS), hrSub)
                        .content("{\"employeeId\":\"" + leaverId + "\",\"reason\":\"TERMINATION\",\"noticeDate\":\""
                                + TODAY + "\",\"lastWorkingDay\":\"" + SUGGESTED + "\"}"))
                .andExpect(status().isConflict());
    }

    @Test
    @DisplayName("Bad input is 400: a last day before today, a note over 2,000 characters, a malformed date")
    void badInputIs400() throws Exception {
        actAs(leaverId);
        mvc.perform(authed(post(ME), leaverSub).content("{\"lastWorkingDay\":\"" + TODAY.minusDays(1) + "\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.fieldErrors.lastWorkingDay").exists());
        mvc.perform(authed(post(ME), leaverSub)
                        .content("{\"lastWorkingDay\":\"" + SUGGESTED + "\",\"note\":\"" + "x".repeat(2001) + "\"}"))
                .andExpect(status().isBadRequest());
        mvc.perform(authed(post(ME), leaverSub).content("{\"lastWorkingDay\":\"not-a-date\"}"))
                .andExpect(status().isBadRequest());
        mvc.perform(authed(post(EXITS), hrSub).content("{\"reason\":\"RESIGNATION\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.fieldErrors.employeeId").exists());
        mvc.perform(authed(post(EXITS), hrSub)
                        .content("{\"employeeId\":\"" + leaverId + "\",\"reason\":\"TERMINATION\",\"lastWorkingDay\":\""
                                + SUGGESTED + "\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.fieldErrors.noticeDate").exists());
        mvc.perform(authed(post(EXITS), hrSub)
                        .content("{\"employeeId\":\"" + leaverId + "\",\"reason\":\"RESIGNATION\",\"noticeDate\":\""
                                + TODAY.plusDays(1) + "\",\"lastWorkingDay\":\"" + SUGGESTED + "\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.fieldErrors.noticeDate").exists());
        mvc.perform(authed(post(EXITS), hrSub)
                        .content("{\"employeeId\":\"" + leaverId + "\",\"reason\":\"RESIGNATION\",\"noticeDate\":\""
                                + TODAY + "\",\"lastWorkingDay\":\"" + JOINED.minusDays(1) + "\"}"))
                .andExpect(status().isBadRequest());
        assertThat(count("SELECT count(*) FROM hrms.employee_exit WHERE tenant_id = ?", tenant))
                .isZero();
    }

    @Test
    @DisplayName("HR records a death: CONFIRMED at once with no manager step and no notice date kept (P4)")
    void hrRecordsConfirmedAtOnce() throws Exception {
        JsonNode exit = read(mvc.perform(authed(post(EXITS), hrSub)
                        .content("{\"employeeId\":\"" + leaverId + "\",\"reason\":\"DEATH\",\"noticeDate\":\"" + TODAY
                                + "\",\"lastWorkingDay\":\"" + TODAY.minusDays(3) + "\",\"note\":\"Sad news\"}"))
                .andExpect(status().isCreated())
                .andReturn());

        assertThat(exit.get("status").asText()).isEqualTo("CONFIRMED");
        assertThat(exit.get("source").asText()).isEqualTo("HR");
        assertThat(exit.get("noticeDate").isNull()).isTrue();
        assertThat(exit.get("approvalInstanceId").isNull()).isTrue();
        assertThat(exit.get("hrNote").asText()).isEqualTo("Sad news");
        // A past last day: "Mark as left" is open at once.
        assertThat(exit.get("canMarkAsLeft").asBoolean()).isTrue();
        assertThat(HrmsTestApp.TERMINATIONS).isEmpty();
    }

    @Test
    @DisplayName("HR records an exit for someone already TERMINATED: it is LEFT at once and the record is untouched")
    void recordForAlreadyTerminated() throws Exception {
        LocalDate terminated = LocalDate.of(2026, 10, 31);
        HrmsTestApp.EXTRA_EMPLOYEES.put(
                leaverId, employee(leaverId, "EXIT-E", EmploymentStatus.TERMINATED, terminated));

        mvc.perform(authed(post(EXITS), hrSub)
                        .content("{\"employeeId\":\"" + leaverId + "\",\"reason\":\"RETIREMENT\",\"lastWorkingDay\":\""
                                + terminated.minusDays(1) + "\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.fieldErrors.lastWorkingDay").exists());
        mvc.perform(authed(post(EXITS), hrSub)
                        .content("{\"employeeId\":\"" + leaverId + "\",\"reason\":\"RETIREMENT\",\"lastWorkingDay\":\""
                                + terminated + "\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("LEFT"));
        assertThat(HrmsTestApp.TERMINATIONS).isEmpty();
    }

    @Test
    @DisplayName("HR changes the last day of a confirmed exit; cancel needs a reason and is refused while a settlement"
            + " is live")
    void updateAndCancel() throws Exception {
        UUID exitId = confirmedExit();
        LocalDate moved = SUGGESTED.plusDays(10);

        mvc.perform(authed(put(EXITS + "/" + exitId), hrSub).content("{\"lastWorkingDay\":\"" + moved + "\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.lastWorkingDay").value(moved.toString()))
                .andExpect(jsonPath("$.status").value("CONFIRMED"));

        mvc.perform(authed(post(EXITS + "/" + exitId + "/cancel"), hrSub).content("{}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.fieldErrors.reason").exists());

        HrmsTestApp.SETTLEMENTS.put(
                leaverId, new FinalSettlementFacts.FinalSettlement(FinalSettlementFacts.Status.DRAFT, SUGGESTED, null));
        mvc.perform(authed(get(EXITS + "/" + exitId), hrSub))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.settlementWarning")
                        .value("The final settlement uses " + ExitNotifier.DATE.format(SUGGESTED)));
        mvc.perform(authed(post(EXITS + "/" + exitId + "/cancel"), hrSub).content("{\"reason\":\"Stays on\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value("Cancel the final settlement first."));

        HrmsTestApp.SETTLEMENTS.remove(leaverId);
        mvc.perform(authed(post(EXITS + "/" + exitId + "/cancel"), hrSub).content("{\"reason\":\"Stays on\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CANCELLED"))
                .andExpect(jsonPath("$.cancelReason").value("Stays on"));
        // Cancelled is final.
        mvc.perform(authed(put(EXITS + "/" + exitId), hrSub).content("{\"lastWorkingDay\":\"" + moved + "\"}"))
                .andExpect(status().isConflict());
    }

    @Test
    @DisplayName("Who sees what: HR every exit, the manager their report only, another manager 404, the employee 403")
    void whoSeesWhat() throws Exception {
        UUID exitId = UUID.fromString(resign(null).get("id").asText());
        UUID otherManagerSub = UUID.randomUUID();
        UUID otherManagerId = HrmsAttendanceTestSchema.insertEmployee(tenant, "EXIT-O-" + UUID.randomUUID());
        HrmsAttendanceTestSchema.insertMemberWithActions(tenant, otherManagerSub, "hrms.exit.approve");

        mvc.perform(authed(get(EXITS), hrSub))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].status").value("SUBMITTED"));
        mvc.perform(authed(get(EXITS + "/" + exitId), hrSub))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.managerEmployeeId").value(managerId.toString()));

        actAs(managerId);
        mvc.perform(authed(get(EXITS), managerSub))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1));
        mvc.perform(authed(get(EXITS + "/" + exitId), managerSub)).andExpect(status().isOk());

        actAs(otherManagerId);
        mvc.perform(authed(get(EXITS), otherManagerSub))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(0));
        mvc.perform(authed(get(EXITS + "/" + exitId), otherManagerSub)).andExpect(status().isNotFound());
        mvc.perform(authed(post(EXITS + "/" + exitId + "/agree"), otherManagerSub)
                        .content("{}"))
                .andExpect(status().isNotFound());

        actAs(leaverId);
        mvc.perform(authed(get(EXITS), leaverSub)).andExpect(status().isForbidden());
        mvc.perform(authed(post(EXITS + "/" + exitId + "/confirm"), leaverSub).content("{}"))
                .andExpect(status().isForbidden());
        // A manager cannot confirm.
        actAs(managerId);
        mvc.perform(authed(post(EXITS + "/" + exitId + "/confirm"), managerSub).content("{}"))
                .andExpect(status().isForbidden());
    }

    @Test
    @DisplayName("After the EXIT step escalates, the new approver reads the exit, sees it listed, gets canAgree and"
            + " agrees; the step is decided by them")
    void escalatedApproverReadsAndAgrees(
            @org.springframework.beans.factory.annotation.Autowired
                    com.infinevo.core.approval.EscalationService escalation)
            throws Exception {
        UUID exitId = UUID.fromString(resign(null).get("id").asText());
        UUID instanceId =
                UUID.fromString(text("SELECT approval_instance_id FROM hrms.employee_exit WHERE id = ?", exitId));
        UUID bossId = HrmsAttendanceTestSchema.insertEmployee(tenant, "EXIT-B-" + UUID.randomUUID());
        UUID bossSub = UUID.randomUUID();
        HrmsAttendanceTestSchema.insertMemberWithActions(
                tenant, bossSub, "hrms.exit.approve", "core.approval.decide", "core.approval.read");
        reportsTo(managerId, bossId);

        // Before the escalation the manager's manager is nobody's approver here.
        actAs(bossId);
        mvc.perform(authed(get(EXITS + "/" + exitId), bossSub)).andExpect(status().isNotFound());
        mvc.perform(authed(get(EXITS), bossSub))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(0));

        // The manager does not answer: three working days later the engine hands the step one level up.
        com.infinevo.shared.tenant.TenantContext.set(tenant);
        try {
            assertThat(escalation.escalateOverdueSteps(
                            tenant, LocalDate.now(java.time.ZoneOffset.UTC).plusDays(14)))
                    .isEqualTo(1);
        } finally {
            com.infinevo.shared.tenant.TenantContext.clear();
        }
        ApprovalStep step = stepsOf(instanceId).get(0);
        assertThat(step.getAssigneeEmployeeId()).isEqualTo(bossId);
        assertThat(step.getEscalatedFromEmployeeId()).isEqualTo(managerId);

        actAs(bossId);
        mvc.perform(authed(get(EXITS + "/" + exitId), bossSub))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.canAgree").value(true))
                .andExpect(jsonPath("$.canConfirm").value(false))
                .andExpect(jsonPath("$.canCancel").value(false));
        mvc.perform(authed(get(EXITS), bossSub))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].id").value(exitId.toString()));
        // HR reads every exit but is not its approver: no Agree, but Confirm and Cancel.
        actAs(hrEmployeeId);
        mvc.perform(authed(get(EXITS + "/" + exitId), hrSub))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.canAgree").value(false))
                .andExpect(jsonPath("$.canConfirm").value(true))
                .andExpect(jsonPath("$.canChange").value(false))
                .andExpect(jsonPath("$.canCancel").value(true));

        actAs(bossId);
        mvc.perform(authed(post(EXITS + "/" + exitId + "/agree"), bossSub).content("{\"note\":\"Agreed for Ravi\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("WAITING_HR"))
                .andExpect(jsonPath("$.managerDecision").value("AGREED"))
                .andExpect(jsonPath("$.canAgree").value(false));
        ApprovalStep decided = stepsOf(instanceId).get(0);
        assertThat(decided.getDecision()).isEqualTo(ApprovalDecision.APPROVED);
        assertThat(decided.getComment()).isEqualTo("Agreed for Ravi");
        assertThat(instanceStatus(instanceId)).isEqualTo("APPROVED");

        // Once the step is decided the escalated approver has nothing open on it, and is no longer let in.
        mvc.perform(authed(get(EXITS + "/" + exitId), bossSub)).andExpect(status().isNotFound());
    }

    @Test
    @DisplayName("Another tenant's exit id is 404; a status in the request is ignored")
    void tenantIsolationAndNoClientStatus() throws Exception {
        UUID exitId = UUID.fromString(resign(null).get("id").asText());
        UUID tenantB = HrmsAttendanceTestSchema.insertTenant("Exit Tenant B " + UUID.randomUUID());
        HrmsTestApp.ENTITLED.put(tenantB, Set.of(PlatformModule.HRMS));
        UUID hrB = UUID.randomUUID();
        HrmsAttendanceTestSchema.insertMember(tenantB, hrB, "hr");
        try {
            UUID tenantA = tenant;
            tenant = tenantB;
            mvc.perform(authed(get(EXITS + "/" + exitId), hrB)).andExpect(status().isNotFound());
            mvc.perform(authed(post(EXITS + "/" + exitId + "/confirm"), hrB).content("{}"))
                    .andExpect(status().isNotFound());
            mvc.perform(authed(get(EXITS), hrB))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.length()").value(0));
            tenant = tenantA;
        } finally {
            HrmsTestApp.ENTITLED.remove(tenantB);
        }

        // An update carrying a status changes nothing about the status.
        mvc.perform(authed(put(EXITS + "/" + exitId), hrSub).content("{\"status\":\"LEFT\",\"note\":\"x\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("SUBMITTED"));
    }

    @Test
    @DisplayName("A tenant without HRMS is refused")
    void moduleRequired() throws Exception {
        HrmsTestApp.ENTITLED.put(tenant, Set.of());
        actAs(leaverId);
        mvc.perform(authed(get(ME), leaverSub)).andExpect(status().isForbidden());
    }

    @Test
    @DisplayName("The AI path records WAITING_HR for HR to confirm (P4)")
    void aiRecordWaitsForHr(@org.springframework.beans.factory.annotation.Autowired ExitService service)
            throws Exception {
        com.infinevo.shared.tenant.TenantContext.set(tenant);
        try {
            ExitResponse exit = service.recordForConfirmation(new ExitRecordRequest(
                    leaverId, com.infinevo.core.exit.ExitReason.RETIREMENT, null, SUGGESTED, null, "From the helper"));
            assertThat(exit.status()).isEqualTo(ExitStatus.WAITING_HR);
            assertThat(exit.source()).isEqualTo(ExitSource.AI);
            assertThat(exit.requiredNoticeDays()).isEqualTo(NOTICE_DAYS);
        } finally {
            com.infinevo.shared.tenant.TenantContext.clear();
        }
        String exitId = text("SELECT id FROM hrms.employee_exit WHERE tenant_id = ?", tenant);
        mvc.perform(authed(post(EXITS + "/" + exitId + "/confirm"), hrSub).content("{}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CONFIRMED"));
    }
}
