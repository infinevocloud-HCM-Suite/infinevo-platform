package com.infinevo.hrms.exit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.infinevo.core.exit.ExitFacts;
import com.infinevo.core.exit.ExitSummary;
import com.infinevo.core.exit.FinalSettlementFacts;
import com.infinevo.hrms.project.HrmsTestApp;
import com.infinevo.shared.entitlement.PlatformModule;
import com.infinevo.shared.tenant.TenantContext;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * W-103.4 and .5 against the real database: the exit port payroll reads, and the two letters - each opens only when
 * its rule allows, carries the date it was first opened, and the leaver opens their own from {@code /me}.
 */
class ExitLetterIT extends ExitItSupport {

    /** The last working day of {@link #confirmedExit()}: today plus the 30-day notice period. */
    private static final LocalDate LAST_DAY = SUGGESTED;

    private static final Instant ON_LAST_DAY = Instant.parse("2026-12-10T06:00:00Z");
    private static final Instant DAY_AFTER = Instant.parse("2026-12-11T06:00:00Z");
    private static final Instant WEEK_AFTER = Instant.parse("2026-12-17T06:00:00Z");

    @Autowired
    private ExitFacts exitFacts;

    private String letter(UUID exitId, String kind) {
        return EXITS + "/" + exitId + "/letters/" + kind;
    }

    @Test
    @DisplayName("Experience letter: 409 before the last working day; from it, it opens with that day printed, a"
            + " reprint keeps the date, and the leaver opens the same letter from /me")
    void experienceLetter() throws Exception {
        UUID exitId = confirmedExit();

        mvc.perform(authed(get(letter(exitId, "experience")), hrSub))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message")
                        .value("The experience letter is ready from the last working day, "
                                + ExitLetterBuilder.DATE.format(LAST_DAY) + "."));
        mvc.perform(authed(get(EXITS + "/" + exitId), hrSub))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.letters[0].kind").value("EXPERIENCE"))
                .andExpect(jsonPath("$.letters[0].available").value(false))
                .andExpect(jsonPath("$.letters[1].available").value(false));

        at(ON_LAST_DAY);
        JsonNode first = read(mvc.perform(authed(get(letter(exitId, "experience")), hrSub))
                .andExpect(status().isOk())
                .andReturn());
        assertThat(first.get("issuedOn").asText()).isEqualTo(LAST_DAY.toString());
        assertThat(first.get("title").asText()).isEqualTo("EXPERIENCE CERTIFICATE");
        assertThat(first.get("paragraphs").get(0).asText())
                .startsWith("This is to certify that ")
                .contains("was employed with Exit Tenant ")
                .endsWith("from 1 April 2022 to 10 December 2026.");
        assertThat(first.get("paragraphs").toString()).contains("sincere and hard-working");
        assertThat(first.get("signatoryTitle").asText()).isEqualTo("HR");
        assertThat(text("SELECT experience_letter_issued_on FROM hrms.employee_exit WHERE id = ?", exitId))
                .isEqualTo(LAST_DAY.toString());

        at(WEEK_AFTER);
        mvc.perform(authed(get(letter(exitId, "experience")), hrSub))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.issuedOn").value(LAST_DAY.toString()));
        actAs(leaverId);
        mvc.perform(authed(get(ME + "/letters/experience"), leaverSub))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.issuedOn").value(LAST_DAY.toString()));

        mvc.perform(authed(get(letter(exitId, "reference")), hrSub)).andExpect(status().isBadRequest());
        mvc.perform(authed(get(letter(UUID.randomUUID(), "experience")), hrSub)).andExpect(status().isNotFound());
        // The leaver cannot open the HR endpoint.
        mvc.perform(authed(get(letter(exitId, "experience")), leaverSub)).andExpect(status().isForbidden());
    }

    @Test
    @DisplayName("Relieving letter with Payroll: 409 until marked as left, then until the settlement is PAID; then it"
            + " opens and says the settlement is complete")
    void relievingLetterWithPayroll() throws Exception {
        HrmsTestApp.ENTITLED.put(tenant, Set.of(PlatformModule.HRMS, PlatformModule.PAYROLL));
        UUID exitId = confirmedExit();
        at(DAY_AFTER);

        mvc.perform(authed(get(letter(exitId, "relieving")), hrSub))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value(ExitLetterBuilder.RELIEVING_NOT_LEFT));
        mvc.perform(authed(post(EXITS + "/" + exitId + "/mark-left"), hrSub)).andExpect(status().isOk());

        HrmsTestApp.SETTLEMENTS.put(
                leaverId,
                new FinalSettlementFacts.FinalSettlement(FinalSettlementFacts.Status.APPROVED, LAST_DAY, null));
        mvc.perform(authed(get(letter(exitId, "relieving")), hrSub))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value(ExitLetterBuilder.RELIEVING_NOT_PAID));
        mvc.perform(authed(get(EXITS + "/" + exitId), hrSub))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.settlement.status").value("APPROVED"))
                .andExpect(jsonPath("$.payrollModule").value(true));

        HrmsTestApp.SETTLEMENTS.put(
                leaverId,
                new FinalSettlementFacts.FinalSettlement(
                        FinalSettlementFacts.Status.PAID, LAST_DAY, LocalDate.of(2026, 12, 11)));
        JsonNode relieving = read(mvc.perform(authed(get(letter(exitId, "relieving")), hrSub))
                .andExpect(status().isOk())
                .andReturn());
        assertThat(relieving.get("subject").asText()).isEqualTo("Relieving letter");
        assertThat(relieving.get("salutation").asText()).isEqualTo("Dear Test,");
        assertThat(relieving.get("paragraphs").get(0).asText())
                .startsWith("This is with reference to your resignation dated 10 November 2026.")
                .endsWith("at the close of working hours on 10 December 2026.");
        assertThat(relieving.get("paragraphs").get(1).asText())
                .isEqualTo("Your full and final settlement has been completed.");
        assertThat(relieving.get("issuedOn").asText()).isEqualTo("2026-12-11");
    }

    @Test
    @DisplayName("Relieving letter without Payroll: once left and every clearance item is done or waived")
    void relievingLetterWithoutPayroll() throws Exception {
        UUID exitId = confirmedExit();
        at(DAY_AFTER);
        mvc.perform(authed(post(EXITS + "/" + exitId + "/mark-left"), hrSub)).andExpect(status().isOk());
        mvc.perform(authed(get(letter(exitId, "relieving")), hrSub))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value(ExitLetterBuilder.RELIEVING_NOT_CLEARED));

        JsonNode exit = read(mvc.perform(authed(get(EXITS + "/" + exitId), hrSub))
                .andExpect(status().isOk())
                .andReturn());
        for (JsonNode item : exit.get("clearance")) {
            mvc.perform(authed(
                                    put(EXITS + "/" + exitId + "/clearance/"
                                            + item.get("id").asText()),
                                    hrSub)
                            .content("{\"status\":\"DONE\"}"))
                    .andExpect(status().isOk());
        }
        JsonNode relieving = read(mvc.perform(authed(get(letter(exitId, "relieving")), hrSub))
                .andExpect(status().isOk())
                .andReturn());
        assertThat(relieving.get("paragraphs").toString()).doesNotContain("full and final settlement");
        actAs(leaverId);
        mvc.perform(authed(get(ME + "/letters/relieving"), leaverSub)).andExpect(status().isOk());
    }

    @Test
    @DisplayName("Death: the experience letter opens from the last day; no relieving letter is ever issued (P7)")
    void deathHasNoRelievingLetter() throws Exception {
        LocalDate yesterday = TODAY.minusDays(1);
        JsonNode recorded = read(mvc.perform(authed(post(EXITS), hrSub)
                        .content("{\"employeeId\":\"" + leaverId + "\",\"reason\":\"DEATH\",\"lastWorkingDay\":\""
                                + yesterday + "\"}"))
                .andExpect(status().isCreated())
                .andReturn());
        UUID exitId = UUID.fromString(recorded.get("id").asText());

        mvc.perform(authed(get(letter(exitId, "experience")), hrSub)).andExpect(status().isOk());
        mvc.perform(authed(get(letter(exitId, "relieving")), hrSub))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value(ExitLetterBuilder.RELIEVING_DEATH));
    }

    @Test
    @DisplayName("W-103.4: the exit port tells payroll a confirmed exit, and nothing while it waits for the manager")
    void exitPortForPayroll() throws Exception {
        UUID exitId = UUID.fromString(resign(null).get("id").asText());
        assertThat(port()).isEmpty();

        agree(exitId);
        confirm(exitId);
        ExitSummary summary = port().orElseThrow();
        assertThat(summary.exitId()).isEqualTo(exitId);
        assertThat(summary.reason()).isEqualTo(com.infinevo.core.exit.ExitReason.RESIGNATION);
        assertThat(summary.noticeDate()).isEqualTo(TODAY);
        assertThat(summary.lastWorkingDay()).isEqualTo(LAST_DAY);
        assertThat(summary.requiredNoticeDays()).isEqualTo(NOTICE_DAYS);
        assertThat(summary.clearancePending()).isEqualTo(6);
        // Confirmation stamps the real time, not the test clock: only that it is there.
        assertThat(summary.confirmedOn()).isNotNull();
    }

    private Optional<ExitSummary> port() {
        TenantContext.set(tenant);
        try {
            return exitFacts.confirmedExit(tenant, leaverId);
        } finally {
            TenantContext.clear();
        }
    }
}
