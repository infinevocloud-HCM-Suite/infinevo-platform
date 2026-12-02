package com.infinevo.hrms.exit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.infinevo.core.employee.EmploymentStatus;
import com.infinevo.hrms.project.HrmsTestApp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * W-103.3: HR presses "Mark as left" from the day after the last working day, in the tenant's date. No nightly job
 * (founder 2026-12-02). The employee becomes {@code TERMINATED} on the last working day through
 * {@code EmployeeService.terminate}, once; an employee already terminated is not touched.
 */
class MarkAsLeftIT extends ExitItSupport {

    /** 11 December 2026, 10:00 in India: the day after the suggested last working day. */
    private static final Instant DAY_AFTER = Instant.parse("2026-12-11T04:30:00Z");

    @Test
    @DisplayName("Refused on and before the last working day; the list shows nobody due")
    void refusedTooEarly() throws Exception {
        UUID exitId = confirmedExit();

        mvc.perform(authed(post(EXITS + "/" + exitId + "/mark-left"), hrSub)).andExpect(status().isConflict());
        // On the last working day itself, late in the evening in India (still the 10th in UTC is irrelevant).
        at(Instant.parse("2026-12-10T17:00:00Z"));
        mvc.perform(authed(post(EXITS + "/" + exitId + "/mark-left"), hrSub)).andExpect(status().isConflict());
        mvc.perform(authed(get(EXITS).param("due", "true"), hrSub))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(0));
        assertThat(HrmsTestApp.TERMINATIONS).isEmpty();
        assertThat(exitStatus(exitId)).isEqualTo("CONFIRMED");
    }

    @Test
    @DisplayName("The tenant's date decides: 18:30 UTC on the last day is already the next day in India")
    void tenantDateDecides() throws Exception {
        UUID exitId = confirmedExit();
        at(Instant.parse("2026-12-10T18:31:00Z"));

        mvc.perform(authed(get(EXITS).param("due", "true"), hrSub))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].dueToBeMarkedAsLeft").value(true));
        mvc.perform(authed(post(EXITS + "/" + exitId + "/mark-left"), hrSub)).andExpect(status().isOk());
    }

    @Test
    @DisplayName("From the day after: LEFT, the employee TERMINATED on the last day with the reason and 'Exit process';"
            + " a second press is 409")
    void marksAsLeftOnce() throws Exception {
        UUID exitId = confirmedExit();
        at(DAY_AFTER);

        mvc.perform(authed(get(EXITS + "/" + exitId), hrSub))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.canMarkAsLeft").value(true));
        mvc.perform(authed(post(EXITS + "/" + exitId + "/mark-left"), hrSub))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("LEFT"))
                .andExpect(jsonPath("$.leftAt").exists())
                .andExpect(jsonPath("$.canMarkAsLeft").value(false));

        assertThat(HrmsTestApp.TERMINATIONS).hasSize(1);
        HrmsTestApp.Termination call = HrmsTestApp.TERMINATIONS.get(0);
        assertThat(call.employeeId()).isEqualTo(leaverId);
        assertThat(call.date()).isEqualTo(SUGGESTED);
        assertThat(call.reason()).isEqualTo("RESIGNATION");
        assertThat(call.remarks()).isEqualTo("Exit process");
        assertThat(call.actor()).isEqualTo(hrSub.toString());
        assertThat(text("SELECT status FROM core.employee WHERE id = ?", leaverId))
                .isEqualTo("TERMINATED");
        assertThat(text("SELECT termination_date FROM core.employee WHERE id = ?", leaverId))
                .isEqualTo(SUGGESTED.toString());

        mvc.perform(authed(post(EXITS + "/" + exitId + "/mark-left"), hrSub))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value("Already marked as left"));
        assertThat(HrmsTestApp.TERMINATIONS).hasSize(1);
        // A leaver's exit can no longer be cancelled or changed.
        mvc.perform(authed(post(EXITS + "/" + exitId + "/cancel"), hrSub).content("{\"reason\":\"x\"}"))
                .andExpect(status().isConflict());
    }

    @Test
    @DisplayName("An employee HR already terminated by hand is not touched; the exit just closes")
    void alreadyTerminatedIsUntouched() throws Exception {
        UUID exitId = confirmedExit();
        LocalDate earlier = LocalDate.of(2026, 11, 20);
        HrmsTestApp.EXTRA_EMPLOYEES.put(leaverId, employee(leaverId, "EXIT-E", EmploymentStatus.TERMINATED, earlier));
        at(DAY_AFTER);

        mvc.perform(authed(post(EXITS + "/" + exitId + "/mark-left"), hrSub))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("LEFT"));
        assertThat(HrmsTestApp.TERMINATIONS).isEmpty();
    }

    @Test
    @DisplayName("Only a confirmed exit can be marked as left, and only by HR")
    void onlyConfirmedAndOnlyHr() throws Exception {
        UUID exitId = UUID.fromString(resign(null).get("id").asText());
        at(DAY_AFTER);

        mvc.perform(authed(post(EXITS + "/" + exitId + "/mark-left"), hrSub)).andExpect(status().isConflict());
        confirm(exitId);
        actAs(managerId);
        mvc.perform(authed(post(EXITS + "/" + exitId + "/mark-left"), managerSub))
                .andExpect(status().isForbidden());
        actAs(leaverId);
        mvc.perform(authed(post(EXITS + "/" + exitId + "/mark-left"), leaverSub))
                .andExpect(status().isForbidden());
        assertThat(HrmsTestApp.TERMINATIONS).isEmpty();
    }
}
