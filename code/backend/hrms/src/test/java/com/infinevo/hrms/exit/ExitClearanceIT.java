package com.infinevo.hrms.exit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.infinevo.core.notification.NotificationEvent;
import com.infinevo.hrms.attendance.HrmsAttendanceTestSchema;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * W-103.2 against the real database: the six default items seeded for a new tenant, the snapshot taken at
 * confirmation, who may tick what, waivers, reopening, {@code EXIT_CLEARED} once, and the exit settings.
 */
class ExitClearanceIT extends ExitItSupport {

    private static final String SETTINGS = "/api/v1/hrms/exit-settings";

    @Test
    @DisplayName("A new tenant gets the six default items and the signatory row, with the title HR")
    void defaultsSeeded() throws Exception {
        assertThat(count("SELECT count(*) FROM hrms.exit_checklist_item WHERE tenant_id = ?", tenant))
                .isEqualTo(6);
        assertThat(count(
                        "SELECT count(*) FROM hrms.exit_checklist_item WHERE tenant_id = ? AND is_manager_tickable",
                        tenant))
                .isEqualTo(1);
        assertThat(text(
                        "SELECT code FROM hrms.exit_checklist_item WHERE tenant_id = ? AND is_manager_tickable",
                        tenant))
                .isEqualTo("HANDOVER_DONE");
        mvc.perform(authed(get(SETTINGS), hrSub))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.signatoryTitle").value("HR"))
                .andExpect(jsonPath("$.signatoryName").doesNotExist());
        mvc.perform(authed(get(SETTINGS + "/items"), hrSub))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(6))
                .andExpect(jsonPath("$[0].code").value("ASSETS_RETURNED"));
    }

    @Test
    @DisplayName("Ticking, waiving and reopening; the manager ticks only the handover; EXIT_CLEARED goes once")
    void tickWaiveReopen() throws Exception {
        UUID exitId = confirmedExit();
        JsonNode exit = read(mvc.perform(authed(get(EXITS + "/" + exitId), hrSub))
                .andExpect(status().isOk())
                .andReturn());
        assertThat(exit.get("clearancePending").asInt()).isEqualTo(6);
        Map<String, String> items = new HashMap<>();
        exit.get("clearance")
                .forEach(
                        row -> items.put(row.get("code").asText(), row.get("id").asText()));

        // The manager may tick the handover, but not the assets.
        actAs(managerId);
        mvc.perform(authed(put(EXITS + "/" + exitId + "/clearance/" + items.get("HANDOVER_DONE")), managerSub)
                        .content("{\"status\":\"DONE\",\"note\":\"Docs shared\"}"))
                .andExpect(status().isOk());
        mvc.perform(authed(put(EXITS + "/" + exitId + "/clearance/" + items.get("ASSETS_RETURNED")), managerSub)
                        .content("{\"status\":\"DONE\"}"))
                .andExpect(status().isForbidden());

        // A waiver needs a reason; a missing status is 400.
        mvc.perform(authed(put(EXITS + "/" + exitId + "/clearance/" + items.get("EXIT_INTERVIEW")), hrSub)
                        .content("{\"status\":\"WAIVED\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.fieldErrors.note").exists());
        mvc.perform(authed(put(EXITS + "/" + exitId + "/clearance/" + items.get("EXIT_INTERVIEW")), hrSub)
                        .content("{}"))
                .andExpect(status().isBadRequest());
        mvc.perform(authed(put(EXITS + "/" + exitId + "/clearance/" + UUID.randomUUID()), hrSub)
                        .content("{\"status\":\"DONE\"}"))
                .andExpect(status().isNotFound());

        mvc.perform(authed(put(EXITS + "/" + exitId + "/clearance/" + items.get("EXIT_INTERVIEW")), hrSub)
                        .content("{\"status\":\"WAIVED\",\"note\":\"Employee declined\"}"))
                .andExpect(status().isOk());
        for (String code : new String[] {"ASSETS_RETURNED", "ID_CARD_RETURNED", "ADVANCES_CLEARED"}) {
            mvc.perform(authed(put(EXITS + "/" + exitId + "/clearance/" + items.get(code)), hrSub)
                            .content("{\"status\":\"DONE\"}"))
                    .andExpect(status().isOk());
        }
        verify(notificationService, never()).compose(eq(NotificationEvent.EXIT_CLEARED), eq(hrEmployeeId), anyMap());

        mvc.perform(authed(put(EXITS + "/" + exitId + "/clearance/" + items.get("ACCESS_REMOVED")), hrSub)
                        .content("{\"status\":\"DONE\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.clearancePending").value(0))
                .andExpect(jsonPath("$.clearanceCompletedAt").exists());
        verify(notificationService, times(1)).compose(eq(NotificationEvent.EXIT_CLEARED), eq(hrEmployeeId), anyMap());

        // Reopen clears the completion; done again, no second notice.
        mvc.perform(authed(put(EXITS + "/" + exitId + "/clearance/" + items.get("ACCESS_REMOVED")), hrSub)
                        .content("{\"status\":\"PENDING\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.clearancePending").value(1))
                .andExpect(jsonPath("$.clearanceCompletedAt").doesNotExist());
        mvc.perform(authed(put(EXITS + "/" + exitId + "/clearance/" + items.get("ACCESS_REMOVED")), hrSub)
                        .content("{\"status\":\"DONE\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.clearanceCompletedAt").exists());
        verify(notificationService, times(1)).compose(eq(NotificationEvent.EXIT_CLEARED), eq(hrEmployeeId), anyMap());

        // The list shows "6 of 6".
        mvc.perform(authed(get(EXITS), hrSub))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].clearanceDone").value(6))
                .andExpect(jsonPath("$[0].clearanceTotal").value(6));
        // Someone else's report: a manager who does not manage the leaver gets 404.
        UUID otherSub = UUID.randomUUID();
        UUID otherId = HrmsAttendanceTestSchema.insertEmployee(tenant, "EXIT-O-" + UUID.randomUUID());
        HrmsAttendanceTestSchema.insertMemberWithActions(tenant, otherSub, "hrms.exit.approve");
        actAs(otherId);
        mvc.perform(authed(put(EXITS + "/" + exitId + "/clearance/" + items.get("HANDOVER_DONE")), otherSub)
                        .content("{\"status\":\"PENDING\"}"))
                .andExpect(status().isNotFound());
    }

    @Test
    @DisplayName("No clearance before confirmation; the rows are a snapshot a later change to the list leaves alone")
    void snapshotAtConfirmation() throws Exception {
        UUID exitId = UUID.fromString(resign(null).get("id").asText());
        assertThat(count("SELECT count(*) FROM hrms.exit_clearance WHERE exit_id = ?", exitId))
                .isZero();

        // Switch one item off and add one before confirming.
        String idCard = text(
                "SELECT id FROM hrms.exit_checklist_item WHERE tenant_id = ? AND code = 'ID_CARD_RETURNED'", tenant);
        mvc.perform(authed(put(SETTINGS + "/items/" + idCard), hrSub).content("{\"active\":false}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.active").value(false))
                .andExpect(jsonPath("$.title").value("ID card returned"));
        mvc.perform(authed(post(SETTINGS + "/items"), hrSub)
                        .content("{\"title\":\"Laptop wiped\",\"managerMayTick\":true,\"sortOrder\":70}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.code").doesNotExist())
                .andExpect(jsonPath("$.managerMayTick").value(true));
        mvc.perform(authed(post(SETTINGS + "/items"), hrSub).content("{\"description\":\"no title\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.fieldErrors.title").exists());

        confirm(exitId);
        assertThat(count("SELECT count(*) FROM hrms.exit_clearance WHERE exit_id = ?", exitId))
                .isEqualTo(6);
        assertThat(count(
                        "SELECT count(*) FROM hrms.exit_clearance WHERE exit_id = ? AND code = 'ID_CARD_RETURNED'",
                        exitId))
                .isZero();

        // A later rename does not touch the snapshot.
        String laptop =
                text("SELECT id FROM hrms.exit_checklist_item WHERE tenant_id = ? AND title = 'Laptop wiped'", tenant);
        mvc.perform(authed(put(SETTINGS + "/items/" + laptop), hrSub).content("{\"title\":\"Laptop returned\"}"))
                .andExpect(status().isOk());
        assertThat(count(
                        "SELECT count(*) FROM hrms.exit_clearance WHERE exit_id = ? AND title = 'Laptop wiped'",
                        exitId))
                .isEqualTo(1);
    }

    @Test
    @DisplayName("The signatory: name and title saved, a blank title is HR, over 100 characters is 400;"
            + " only manage may change it")
    void signatory() throws Exception {
        mvc.perform(authed(put(SETTINGS), hrSub)
                        .content("{\"signatoryName\":\"Asha Rao\",\"signatoryTitle\":\"Head of People\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.signatoryName").value("Asha Rao"))
                .andExpect(jsonPath("$.signatoryTitle").value("Head of People"));
        mvc.perform(authed(put(SETTINGS), hrSub).content("{\"signatoryName\":\" \",\"signatoryTitle\":\"\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.signatoryName").doesNotExist())
                .andExpect(jsonPath("$.signatoryTitle").value("HR"));
        mvc.perform(authed(put(SETTINGS), hrSub).content("{\"signatoryTitle\":\"" + "t".repeat(101) + "\"}"))
                .andExpect(status().isBadRequest());
        actAs(leaverId);
        mvc.perform(authed(get(SETTINGS), leaverSub)).andExpect(status().isForbidden());
        actAs(managerId);
        mvc.perform(authed(put(SETTINGS), managerSub).content("{}")).andExpect(status().isForbidden());
    }

    @Test
    @DisplayName("The clearance of a cancelled exit is a read-only record")
    void cancelledIsReadOnly() throws Exception {
        UUID exitId = confirmedExit();
        String item = text("SELECT id FROM hrms.exit_clearance WHERE exit_id = ? LIMIT 1", exitId);
        mvc.perform(authed(post(EXITS + "/" + exitId + "/cancel"), hrSub).content("{\"reason\":\"Stays\"}"))
                .andExpect(status().isOk());

        mvc.perform(authed(put(EXITS + "/" + exitId + "/clearance/" + item), hrSub)
                        .content("{\"status\":\"DONE\"}"))
                .andExpect(status().isConflict());
        assertThat(count("SELECT count(*) FROM hrms.exit_clearance WHERE exit_id = ?", exitId))
                .isEqualTo(6);
    }
}
